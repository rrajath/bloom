package com.rrajath.grove.sync.remote

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.settings.SyncMode
import com.rrajath.grove.sync.SyncManager
import com.rrajath.grove.sync.SyncState
import com.rrajath.grove.sync.remote.FakeRemoteBackend.Op
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.vault.JvmFileStore
import com.rrajath.grove.vault.RemoteVaultStore
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.vault.VaultConfig
import com.rrajath.grove.vault.vaultSyncState
import com.rrajath.grove.vault.vaultWorkingCopy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import javax.crypto.spec.SecretKeySpec

/** [RemoteSync] and [SyncManager] together, as the app wires them, over a server in memory. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class RemoteSyncTest {

    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val config = VaultConfig.webDav()
    private val scope = CoroutineScope(main.dispatcher + SupervisorJob())
    private val db = InMemoryGroveDatabase.create(queryCoroutineContext = main.dispatcher)
    private val server = FakeRemoteBackend()
    private var mode = SyncMode.CONTINUOUS
    private var lists = 0

    private val manager: SyncManager = SyncManager(
        context = ApplicationProvider.getApplicationContext(),
        scope = scope,
        database = db,
        syncMode = { mode },
    )
    private val tree by lazy { vaultWorkingCopy(tmp.root, config.id).apply { mkdirs() } }
    private val store by lazy { RemoteVaultStore(config.id, JvmFileStore(tree), onChange = manager::onLocalChange) }
    private val vault by lazy { Vault(store, parseDispatcher = main.dispatcher) }

    private fun remote(backend: RemoteBackend = server, id: String = config.id) = RemoteSync(
        id, scope, Reconciler(id, tmp.root, backend, { vault }, main.dispatcher), manager::onServerPassDone,
        onPartlyDone = { manager.requestSync("partly done") },
    )

    /** Attached and through its first passes, with [lists] counting server passes from here on. */
    private fun TestScope.start(remote: RemoteSync = remote()): RemoteSync {
        manager.attach(store)
        manager.attachRemote(remote)
        advanceTimeBy(10_000)
        runCurrent()
        server.before = { op, path -> if (op == Op.LIST && path.isEmpty()) lists++ }
        server.writes.clear()
        return remote
    }

    private suspend fun indexed() = db.indexDao().notebooks().map { it.fileName }.toSet()

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
    }

    @Test
    fun `a slow server doesn't hold up indexing a save`() = runTest {
        start()
        val answer = CompletableDeferred<Unit>()
        server.before = { _, _ -> answer.await() }
        manager.requestServerSync("manual")
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(SyncState.Checking, manager.state.value)

        File(tree, "n.org").writeText("* Saved\n")
        manager.requestReindex("n.org", "* Saved\n", "saved")
        runCurrent()

        assertFalse(answer.isCompleted)
        assertEquals(setOf("n.org"), indexed())
        answer.complete(Unit)
        advanceTimeBy(5_000)
        assertNotEquals(SyncState.Checking, manager.state.value)
    }

    @Test
    fun `pulled files and deletes reach the index`() = runTest {
        start()
        server.put("a.org", "* A\n")
        server.put("dir/b.org", "* B\n")
        manager.syncNow("worker")
        runCurrent()
        assertEquals("* A\n", File(tree, "a.org").readText())
        assertEquals(setOf("a.org", "dir/b.org"), indexed())

        server.remove("a.org")
        // Requested, not awaited: the index pass that request itself starts comes before the download.
        manager.requestServerSync("manual")
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(setOf("dir/b.org"), indexed())
    }

    @Test
    fun `notes already downloaded are indexed before a long first sync ends`() = runTest {
        repeat(3) { server.put("n$it.org", "* N$it\n") }
        val gate = CompletableDeferred<Unit>()
        server.before = { op, path -> if (op == Op.GET && path == "n2.org") gate.await() }
        manager.attach(store)
        manager.attachRemote(remote())
        advanceTimeBy(8_000)
        runCurrent()

        assertFalse(gate.isCompleted)
        assertEquals(setOf("n0.org", "n1.org"), indexed())
        assertEquals(SyncState.Pulling("n2.org", 2, 3), manager.state.value)
        gate.complete(Unit)
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(setOf("n0.org", "n1.org", "n2.org"), indexed())
    }

    @Test
    fun `a retry job that started the process waits for the vault and its server`() = runTest {
        server.put("a.org", "* A\n")
        var again: Boolean? = null
        launch(main.dispatcher) { again = manager.retryServerPass(config.id) }
        runCurrent()
        assertNull(again)
        manager.attachRemote(remote())
        manager.attach(store)
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(false, again)
        assertEquals("* A\n", File(tree, "a.org").readText())
    }

    @Test
    fun `a retry job runs no pass in manual mode or for a vault that is gone`() = runTest {
        start()
        assertFalse(manager.retryServerPass("another vault"))
        mode = SyncMode.MANUAL
        assertFalse(manager.retryServerPass(config.id))
        assertEquals(0, lists)
    }

    @Test
    fun `a burst of saves goes up in one pass within five seconds`() = runTest {
        start()
        repeat(4) {
            vault.save("n.org", "* Saved $it\n")
            advanceTimeBy(300)
        }
        advanceTimeBy(5_000 - 4 * 300)
        runCurrent()
        assertEquals("* Saved 3\n", server.text("n.org"))
        assertEquals(listOf(Op.PUT to "n.org"), server.writes)
        assertEquals(1, lists)
    }

    @Test
    fun `a save after the first sync goes up without a listing`() = runTest {
        server.put("n.org", "* Old\n")
        start()
        vault.save("n.org", "* Saved\n")
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals("* Saved\n", server.text("n.org"))
        assertEquals(0, lists)
    }

    @Test
    fun `a request for a whole pass isn't lost in a burst of saves`() = runTest {
        server.put("n.org", "* Old\n")
        val remote = start()
        server.put("there.org", "* There\n")
        // Both wait in the same queue, and the save's request is the later one.
        val gate = CompletableDeferred<Unit>()
        server.before = { op, path ->
            if (op == Op.LIST && path.isEmpty()) lists++
            if (op == Op.PUT) gate.await()
        }
        vault.save("n.org", "* One\n")
        advanceTimeBy(3_000) // The upload is out on the network.
        remote.request("manual")
        vault.save("n.org", "* Two\n")
        advanceTimeBy(3_000)
        gate.complete(Unit)
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(1, lists)
        assertEquals("* There\n", File(tree, "there.org").readText())
        assertEquals("* Two\n", server.text("n.org"))
    }

    @Test
    fun `a save after a failed pass runs a whole one, so the failure isn't hidden`() = runTest {
        server.put("n.org", "* Old\n")
        val remote = start()
        server.before = { op, _ -> if (op == Op.LIST) throw java.io.IOException("bad listing") }
        remote.syncNow("test")
        assertEquals(SyncState.Error("bad listing"), remote.status.value?.failure)
        vault.save("n.org", "* Saved\n")
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(SyncState.Error("bad listing"), remote.status.value?.failure)
    }

    @Test
    fun `a pulled file doesn't start another pass`() = runTest {
        start()
        server.put("a.org", "* A\n")
        manager.requestServerSync("manual")
        advanceTimeBy(30_000)
        runCurrent()
        assertEquals(1, lists)
    }

    @Test
    fun `manual mode talks to the server only when asked`() = runTest {
        mode = SyncMode.MANUAL
        start()
        vault.save("n.org", "* Saved\n")
        manager.onAppForeground(mode)
        manager.onAppBackground(mode)
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(0, lists)
        assertNull(server.text("n.org"))

        manager.requestServerSync("manual")
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals("* Saved\n", server.text("n.org"))
    }

    @Test
    fun `an unreachable server shows as an error until a pass gets through`() = runTest {
        val remote = start()
        server.before = { _, _ -> throw java.io.IOException("offline") }
        manager.syncNow("worker")
        runCurrent()
        assertEquals(SyncState.Error("offline"), manager.state.value)
        assertEquals(SyncState.Error("offline"), remote.state.value)

        server.before = { _, _ -> }
        manager.syncNow("worker")
        runCurrent()
        assertEquals(SyncState.Idle, remote.state.value)
        assertFalse(manager.state.value is SyncState.Error)
    }

    @Test
    fun `a bug in a pass ends it as an error and the next pass still runs`() = runTest {
        val remote = start()
        server.before = { _, _ -> error("bug") }
        remote.syncNow("test")
        assertTrue(remote.state.value is SyncState.Error)
        server.before = { _, _ -> }
        remote.syncNow("test")
        assertEquals(SyncState.Idle, remote.state.value)
    }

    @Test
    fun `two vaults keep their own state, work and notification`() = runTest {
        val a = remote(id = "a")
        val b = remote(FakeRemoteBackend().apply { before = { _, _ -> throw java.io.IOException("offline") } }, id = "b")
        b.syncNow("test")
        assertEquals(SyncState.Idle, a.state.value)
        assertEquals(SyncState.Error("offline"), b.state.value)
        assertNotEquals(a.retryWorkName, b.retryWorkName)
        assertNotEquals(a.problemNotificationTag, b.problemNotificationTag)
    }

    // --- Changing the server ---

    private val accounts by lazy { RemoteAccounts(tmp.root) { SecretKeySpec(ByteArray(16), "AES") } }

    @Test
    fun `connecting to another server stops the running pass first and deletes nothing`() = runTest {
        val servers = mapOf("https://one" to server, "https://two" to FakeRemoteBackend())
        val syncs = RemoteSyncs(accounts, main.dispatcher) { _, account -> remote(servers.getValue(account.address)) }
        accounts.connect(config.id, RemoteAccount("https://one", "u", "p"))
        server.put("a.org", "* A\n")
        server.put("b.org", "* B\n")
        syncs.open(config)
        syncs.current.value!!.syncNow("first")
        assertEquals("* A\n", File(tree, "a.org").readText())

        // A pass is out on the network when the user connects to the other server.
        server.put("c.org", "* C\n")
        var stoppedBeforeClearing: Boolean? = null
        server.before = { op, _ ->
            if (op == Op.GET) try {
                awaitCancellation()
            } finally {
                stoppedBeforeClearing = vaultSyncState(tmp.root, config.id).exists()
            }
        }
        launch(main.dispatcher) { syncs.current.value!!.syncNow("second") }
        advanceUntilIdle()
        syncs.connect(config.id, RemoteAccount("https://two", "u", "p"))
        assertEquals(true, stoppedBeforeClearing)
        syncs.current.value!!.syncNow("third")
        advanceUntilIdle()

        assertEquals(emptyList<String>(), tree.listFiles().orEmpty().map { it.name })
        assertEquals(mapOf("a.org" to "* A\n", "b.org" to "* B\n", "c.org" to "* C\n"), server.contents())
        assertEquals(emptyMap<String, String>(), servers.getValue("https://two").contents())
    }

    @Test
    fun `only a remote vault with a login syncs`() = runTest {
        val syncs = RemoteSyncs(accounts, main.dispatcher) { _, _ -> remote() }
        syncs.open(config)
        assertNull("no login yet", syncs.current.value)
        syncs.connect(config.id, RemoteAccount("https://one", "u", "p"))
        val first = syncs.current.value
        assertNotNull(first)
        syncs.connect(config.id, RemoteAccount("https://one", "u", "changed"))
        assertTrue("a new password needs a new client", syncs.current.value !== first)
        syncs.open(VaultConfig.local("content://tree/x", config))
        assertNull(syncs.current.value)
    }

    @Test
    fun `connecting syncs once even in manual mode, and reopening the app doesn't`() = runTest {
        mode = SyncMode.MANUAL
        manager.attach(store)
        server.put("a.org", "* A\n")
        val syncs = RemoteSyncs(accounts, main.dispatcher) { _, _ -> remote() }
        // The setup screen's order: the login first, then the vault setting.
        syncs.connect(config.id, RemoteAccount("https://one", "u", "p"))
        syncs.open(config)
        manager.attachRemote(syncs.current.value)
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals("* A\n", File(tree, "a.org").readText())
        assertEquals(setOf("a.org"), indexed())

        server.put("b.org", "* B\n")
        val restarted = RemoteSyncs(accounts, main.dispatcher) { _, _ -> remote() }
        restarted.open(config)
        manager.attachRemote(restarted.current.value)
        advanceTimeBy(5_000)
        runCurrent()
        assertFalse(File(tree, "b.org").exists())
    }
}
