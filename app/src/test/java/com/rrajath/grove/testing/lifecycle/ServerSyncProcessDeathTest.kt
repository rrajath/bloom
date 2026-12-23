package com.rrajath.grove.testing.lifecycle

import androidx.lifecycle.viewModelScope
import com.rrajath.grove.settings.SyncMode
import com.rrajath.grove.sync.SyncProblem
import com.rrajath.grove.sync.SyncState
import com.rrajath.grove.sync.remote.FakeRemoteBackend
import com.rrajath.grove.sync.remote.FakeRemoteBackend.Op
import com.rrajath.grove.sync.remote.HeldDeletesAnswer.Choice
import com.rrajath.grove.sync.remote.NameCollision
import com.rrajath.grove.sync.remote.PendingChange
import com.rrajath.grove.sync.remote.Reconciler
import com.rrajath.grove.sync.remote.RemoteAccount
import com.rrajath.grove.sync.remote.RemoteAccounts
import com.rrajath.grove.sync.remote.RemoteProblemException
import com.rrajath.grove.sync.remote.RemoteSync
import com.rrajath.grove.sync.remote.RemoteSyncs
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.ui.vault.PendingFile
import com.rrajath.grove.ui.vault.ServerSyncState
import com.rrajath.grove.ui.vault.ServerSyncViewModel
import com.rrajath.grove.ui.vault.SignInResult
import com.rrajath.grove.ui.vault.SyncProgress
import com.rrajath.grove.vault.JvmFileStore
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.vault.VaultConfig
import com.rrajath.grove.vault.vaultWorkingCopy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.spec.SecretKeySpec

/** The status of a server vault as the screens see it, and after the process that knew it died. */
@OptIn(ExperimentalCoroutinesApi::class)
class ServerSyncProcessDeathTest {

    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val config = VaultConfig.webDav()
    private val server = FakeRemoteBackend()
    private val accounts by lazy { RemoteAccounts(tmp.root) { SecretKeySpec(ByteArray(16), "AES") } }
    private val tree by lazy { vaultWorkingCopy(tmp.root, config.id).apply { mkdirs() } }
    private val login = RemoteAccount("http://nas.local/notes", "alex", "old")
    private var clock = 1_000L

    /** Everything one run of the app holds in memory. */
    private inner class Process(disk: CoroutineDispatcher) {
        val scope = CoroutineScope(main.dispatcher + SupervisorJob())
        val shown = MutableStateFlow<SyncState>(SyncState.Idle)
        val mode = MutableStateFlow(SyncMode.CONTINUOUS)
        val logins = mutableListOf<RemoteAccount>()
        val syncs = RemoteSyncs(accounts, main.dispatcher) { vault, account ->
            logins += account
            RemoteSync(
                vault.id, scope,
                Reconciler(vault.id, tmp.root, server, { Vault(JvmFileStore(tree)) }, disk, now = { clock }),
                onPassDone = { _, _ -> }, server = account.server(),
            )
        }
        val vm = ServerSyncViewModel(syncs, shown, mode, requestSync = { syncs.current.value?.request("manual") })
        val states = mutableListOf<ServerSyncState?>()

        init {
            scope.launch { vm.state.collect { states += it } }
        }

        fun die() {
            vm.viewModelScope.cancel()
            scope.cancel()
        }
    }

    private var process: Process? = null

    private suspend fun TestScope.launchApp(): Process {
        process?.die()
        // Reads from disk take a turn of their own, so a state shown before them is caught.
        return Process(StandardTestDispatcher(testScheduler)).also {
            process = it
            it.syncs.open(config)
            advanceUntilIdle()
        }
    }

    @After
    fun tearDown() {
        process?.die()
    }

    private fun write(path: String, text: String) = File(tree, path).writeText(text)
    private fun name(i: Int) = "n%02d.org".format(i)

    private class Down : RemoteProblemException(SyncProblem.UNREACHABLE, "down")

    /** 12 synced notes, then deleted on the server and noticed by a pass. */
    private suspend fun TestScope.massDelete(): Process {
        accounts.connect(config.id, login)
        repeat(12) { write(name(it), "note $it") }
        val app = launchApp()
        app.syncs.current.value!!.syncNow("first")
        repeat(12) { server.remove(name(it)) }
        server.put("other.org", "still here") // An empty server is refused as suspect.
        app.syncs.current.value!!.syncNow("second")
        advanceUntilIdle()
        return app
    }

    @Test
    fun `the same changes are pending after a restart, and nothing else is shown first`() = runTest {
        accounts.connect(config.id, login)
        write("edited.org", "one")
        write("deleted.org", "one")
        launchApp().syncs.current.value!!.syncNow("first")
        write("edited.org", "two, longer")
        write("new.org", "one")
        assertTrue(File(tree, "deleted.org").delete())
        server.before = { _, _ -> throw Down() }
        process!!.syncs.current.value!!.syncNow("second")
        advanceUntilIdle()

        val expected = listOf(
            PendingFile("deleted.org", PendingChange.DELETED),
            PendingFile("edited.org", PendingChange.EDITED),
            PendingFile("new.org", PendingChange.NEW),
        )
        val before = process!!.vm.state.value!!
        assertEquals(expected, before.pending)
        assertEquals(1_000L, before.lastSyncedAt)
        assertEquals(SyncProblem.UNREACHABLE, before.problem)
        assertEquals("nas.local", before.host)
        assertFalse(before.isEncrypted)

        val restarted = launchApp()
        // Never a state that says all is synced before the real count is known.
        assertEquals(listOf(expected), restarted.states.filterNotNull().map { it.pending }.distinct())
        assertEquals(1_000L, restarted.vm.state.value!!.lastSyncedAt)

        clock = 2_000
        server.before = { _, _ -> }
        restarted.syncs.current.value!!.syncNow("third")
        advanceUntilIdle()
        assertEquals(emptyList<PendingFile>(), restarted.vm.state.value!!.pending)
        assertEquals(2_000L, restarted.vm.state.value!!.lastSyncedAt)
        assertNull(restarted.vm.state.value!!.problem)
    }

    @Test
    fun `a pass that broke off is no successful sync`() = runTest {
        accounts.connect(config.id, login)
        val app = launchApp()
        app.syncs.current.value!!.syncNow("first")
        clock = 5_000
        server.before = { _, _ -> error("bug") }
        app.syncs.current.value!!.syncNow("second")
        advanceUntilIdle()
        assertEquals(1_000L, app.vm.state.value!!.lastSyncedAt)
        assertTrue(app.vm.state.value!!.hasFailed)
    }

    @Test
    fun `an edit counts as pending before any pass`() = runTest {
        accounts.connect(config.id, login)
        val app = launchApp()
        write("a.org", "one")
        app.syncs.current.value!!.recountPending()
        advanceUntilIdle()
        assertEquals(listOf(PendingFile("a.org", PendingChange.NEW)), app.vm.state.value!!.pending)
        assertNull(server.text("a.org"))
    }

    @Test
    fun `the first sync reports files done of all files`() = runTest {
        accounts.connect(config.id, login)
        repeat(3) { server.put(name(it), "note $it") }
        val app = launchApp()
        val gate = CompletableDeferred<Unit>()
        server.before = { op, path -> if (op == Op.GET && path == name(2)) gate.await() }
        app.syncs.current.value!!.request("first")
        runCurrent()
        advanceUntilIdle()

        val during = app.vm.state.value!!
        assertEquals(SyncProgress(done = 2, total = 3, path = name(2)), during.progress)
        assertNull(during.lastSyncedAt)
        assertTrue(File(tree, name(0)).exists())

        gate.complete(Unit)
        advanceUntilIdle()
        assertNull(app.vm.state.value!!.progress)
        assertEquals(1_000L, app.vm.state.value!!.lastSyncedAt)
    }

    @Test
    fun `a problem stays shown while the next pass runs`() = runTest {
        accounts.connect(config.id, login)
        val app = launchApp()
        server.before = { _, _ -> throw Down() }
        app.syncs.current.value!!.syncNow("first")
        val gate = CompletableDeferred<Unit>()
        server.before = { _, _ -> gate.await() }
        app.syncs.current.value!!.request("second")
        advanceUntilIdle()
        assertTrue(app.vm.state.value!!.isBusy)
        assertEquals(SyncProblem.UNREACHABLE, app.vm.state.value!!.problem)
        gate.complete(Unit)
        advanceUntilIdle()
        assertNull(app.vm.state.value!!.problem)
    }

    @Test
    fun `signing in again changes only the password and keeps what sync remembers`() = runTest {
        accounts.connect(config.id, login)
        write("a.org", "one")
        val app = launchApp()
        app.syncs.current.value!!.syncNow("first")
        app.vm.signIn("new")
        advanceUntilIdle()
        assertEquals(SignInResult.DONE, app.vm.signInResult.value)
        assertEquals(login.copy(password = "new"), app.logins.last())
        assertEquals(1_000L, app.vm.state.value!!.lastSyncedAt)
    }

    @Test
    fun `a missing login asks for the whole setup`() = runTest {
        val app = launchApp()
        val state = app.vm.state.first { it != null }!!
        assertTrue(state.isLoginMissing)
        app.syncs.connect(config.id, login)
        advanceUntilIdle()
        assertFalse(app.vm.state.value!!.isLoginMissing)
    }

    // --- Many deletes on the server ---

    @Test
    fun `the question about a mass delete is back after a restart`() = runTest {
        massDelete()
        val names = List(12, ::name)
        assertEquals(names, process!!.vm.state.value!!.heldDeletes)
        val restarted = launchApp()
        assertEquals(listOf(names), restarted.states.filterNotNull().map { it.heldDeletes }.distinct())
        assertEquals(12, names.count { File(tree, it).exists() })
    }

    @Test
    fun `restoring puts the files back on the server`() = runTest {
        val app = massDelete()
        app.vm.answerDeletes(app.vm.state.value!!.heldDeletes, Choice.RESTORE_TO_SERVER)
        advanceUntilIdle()
        repeat(12) {
            assertEquals("note $it", server.text(name(it)))
            assertEquals("note $it", File(tree, name(it)).readText())
        }
        assertEquals(emptyList<String>(), app.vm.state.value!!.heldDeletes)
    }

    @Test
    fun `deleting removes exactly the files that were shown`() = runTest {
        val app = massDelete()
        val shown = app.vm.state.value!!.heldDeletes
        // One more goes missing after the question was drawn: nobody was asked about it.
        server.remove("other.org")
        server.put("else.org", "x")
        app.vm.answerDeletes(shown.drop(1), Choice.DELETE_HERE)
        advanceUntilIdle()
        assertTrue(File(tree, shown.first()).exists())
        assertEquals(emptyList<String>(), shown.drop(1).filter { File(tree, it).exists() })
        assertTrue(shown.first() in app.vm.state.value!!.heldDeletes)
    }

    @Test
    fun `deciding later changes nothing and keeps the question`() = runTest {
        val app = massDelete()
        app.syncs.current.value!!.syncNow("later")
        advanceUntilIdle()
        assertEquals(12, app.vm.state.value!!.heldDeletes.size)
        assertEquals(12, (0 until 12).count { File(tree, name(it)).exists() })
        assertNull(server.text(name(0)))
    }

    @Test
    fun `an answer that can't be carried out brings the question back`() = runTest {
        val app = massDelete()
        server.before = { _, _ -> throw Down() }
        app.vm.answerDeletes(app.vm.state.value!!.heldDeletes, Choice.DELETE_HERE)
        advanceUntilIdle()
        assertEquals(12, app.vm.state.value!!.heldDeletes.size)
        assertEquals(12, (0 until 12).count { File(tree, name(it)).exists() })
    }

    @Test
    fun `skipped files are still named after a restart, from the first state on`() = runTest {
        accounts.connect(config.id, login)
        server.put("caf\u00e9.org", "one")
        server.put("cafe\u0301.org", "two")
        launchApp().syncs.current.value!!.syncNow("first")
        advanceUntilIdle()
        val expected = listOf(NameCollision(listOf("cafe\u0301.org", "caf\u00e9.org"), onServer = true))
        assertEquals(expected, process!!.vm.state.value!!.collisions)

        server.before = { _, _ -> throw Down() }
        val restarted = launchApp()
        assertEquals(listOf(expected), restarted.states.filterNotNull().map { it.collisions }.distinct())
    }
}
