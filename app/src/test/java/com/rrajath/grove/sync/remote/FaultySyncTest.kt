package com.rrajath.grove.sync.remote

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.data.rawQuery
import com.rrajath.grove.settings.SyncMode
import com.rrajath.grove.sync.SyncManager
import com.rrajath.grove.sync.SyncProblem
import com.rrajath.grove.sync.SyncState
import com.rrajath.grove.sync.remote.FakeRemoteBackend.Op
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.vault.JvmFileStore
import com.rrajath.grove.vault.RemoteVaultStore
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.vault.VaultConfig
import com.rrajath.grove.vault.vaultWorkingCopy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The remote-vault-sync scenarios about the app around the passes, on a connection that is gone,
 * keeps failing or is very slow. What a rejected sign-in, a captive portal and the other answers
 * are called is in [SyncProblemTest]; when a failed pass runs again, in [RemoteRetryTest].
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class FaultySyncTest {

    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val config = VaultConfig.webDav()
    private val scope = CoroutineScope(main.dispatcher + SupervisorJob())
    private val db = InMemoryGroveDatabase.create(queryCoroutineContext = main.dispatcher)
    private val server = FakeRemoteBackend()
    private val connection = FaultyBackend(server)
    private val manager = SyncManager(
        context = ApplicationProvider.getApplicationContext(),
        scope = scope,
        database = db,
        syncMode = { SyncMode.CONTINUOUS },
    )
    private val tree by lazy { vaultWorkingCopy(tmp.root, config.id).apply { mkdirs() } }
    private val store by lazy { RemoteVaultStore(config.id, JvmFileStore(tree), onChange = manager::onLocalChange) }
    private val vault by lazy { Vault(store, parseDispatcher = main.dispatcher) }
    private val remote by lazy {
        RemoteSync(
            config.id, scope, Reconciler(config.id, tmp.root, connection, { vault }, main.dispatcher),
            manager::onServerPassDone, onPartlyDone = { manager.requestSync("partly done") },
        )
    }

    private fun TestScope.wait(time: Duration) {
        advanceTimeBy(time)
        runCurrent()
    }

    /** Attached, with both sides holding [files]. */
    private fun TestScope.start(vararg files: Pair<String, String>) {
        files.forEach { (path, text) -> server.put(path, text) }
        manager.attach(store)
        manager.attachRemote(remote)
        wait(10.seconds)
        assertEquals(server.contents(), here())
        connection.requests.clear()
    }

    private fun here() = tree.walkTopDown().filter { it.isFile }
        .associate { it.relativeTo(tree).invariantSeparatorsPath to it.readText() }

    private suspend fun indexed() = db.indexDao().notebooks().map { it.fileName }.toSet()

    private suspend fun keywords() =
        db.indexDao().notesMatching(rawQuery("SELECT * FROM notes WHERE keyword IS NOT NULL")).map { it.keyword }

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
    }

    @Test
    fun `edits in airplane mode are done at once, counted, and go up when the server is back`() = runTest {
        start("inbox.org" to "* Inbox\n", "old.org" to "* Old\n")
        val syncedAt = remote.status.value?.lastSyncedAt
        assertNotNull(syncedAt)
        connection.faultFor = { _, _ -> Fault.UNREACHABLE }

        val before = currentTime
        vault.save("inbox.org", "* Edited\n")
        assertTrue(vault.createNotebook("ideas"))
        assertTrue(vault.deleteNotebook("old.org"))
        assertEquals("no action waited for the server", before, currentTime)
        manager.requestSync("changed")
        wait(20.seconds)

        assertEquals(setOf("inbox.org", "ideas.org"), indexed())
        assertTrue(connection.happened.isNotEmpty())
        assertEquals(SyncState.Problem(SyncProblem.UNREACHABLE), remote.state.value)
        val status = remote.status.value!!
        assertEquals(
            mapOf("ideas.org" to PendingChange.NEW, "inbox.org" to PendingChange.EDITED, "old.org" to PendingChange.DELETED),
            status.pending,
        )
        assertEquals(syncedAt, status.lastSyncedAt)
        assertEquals(mapOf("inbox.org" to "* Inbox\n", "old.org" to "* Old\n"), server.contents())

        connection.faultFor = { _, _ -> null }
        remote.syncNow("retry job")
        assertEquals(here(), server.contents())
        assertEquals("* Edited\n", server.text("inbox.org"))
        assertEquals(emptyMap<String, PendingChange>(), remote.status.value?.pending)
        assertEquals(SyncState.Idle, remote.state.value)
    }

    @Test
    fun `a save starts going up within five seconds after passes that failed`() = runTest {
        start("inbox.org" to "* Inbox\n")
        for (fault in Fault.entries) {
            connection.faultFor = { _, op -> fault.takeIf { op in it.ops } }
            vault.save("inbox.org", "* During $fault\n")
            wait(20.seconds)
            connection.faultFor = { _, _ -> null }
            while (remote.syncNow("the rest of the burst")) Unit

            connection.requests.clear()
            vault.save("inbox.org", "* After $fault\n")
            wait(5.seconds)
            assertTrue(connection.requests.isNotEmpty())
            assertEquals("* After $fault\n", server.text("inbox.org"))
            assertEquals("* After $fault\n", here().getValue("inbox.org"))
        }
    }

    @Test
    fun `a server that takes 30 seconds per request holds up neither a save nor the index`() = runTest {
        start("inbox.org" to "* TODO Task\n")
        connection.latency = 30.seconds
        manager.requestServerSync("manual")
        wait(5.seconds)
        assertEquals(SyncState.Checking, remote.state.value)

        val before = currentTime
        vault.save("inbox.org", "* DONE Task\n")
        manager.requestReindex("inbox.org", "* DONE Task\n", "marked done")
        runCurrent()

        assertEquals(before, currentTime)
        assertEquals(SyncState.Checking, remote.state.value)
        assertEquals("DONE", keywords().single())
        wait(600.seconds)
        assertEquals("* DONE Task\n", server.text("inbox.org"))
    }

    @Test
    fun `a first sync that keeps breaking goes on where it stopped`() = runTest {
        val notes = (1..120).associate { "n%03d.org".format(it) to "* Note $it\n" }
        notes.forEach { (path, text) -> server.put(path, text) }
        connection.latency = 1.seconds
        connection.faultFor = { number, _ -> Fault.CUT_OFF.takeIf { number % 50 == 49 } }
        manager.attach(store)
        manager.attachRemote(remote)

        // The passes a retry job would run.
        val totals = mutableListOf<Int>()
        scope.launch { remote.state.collect { if (it is SyncState.Pulling) totals += it.total } }
        var passes = 0
        while (remote.syncNow("retry job")) assertTrue("no progress", ++passes < 10)

        assertEquals(notes, here())
        assertEquals(notes.keys, server.gets.toSet())
        val again = server.gets.size - notes.size
        val breaks = connection.happened.size
        // The one cut off, and up to three that were on their way beside it.
        assertTrue("$again downloaded again after $breaks breaks", again in breaks..4 * breaks)
        assertEquals(notes.size, totals.first())
        assertTrue("later passes only count what is left: $totals", totals.last() < notes.size)
    }
}
