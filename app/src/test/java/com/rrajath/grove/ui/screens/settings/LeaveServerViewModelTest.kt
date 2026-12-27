package com.rrajath.grove.ui.screens.settings

import com.rrajath.grove.sync.remote.FakeRemoteBackend.Op
import com.rrajath.grove.sync.remote.MemoryStore
import com.rrajath.grove.sync.remote.MoverRig
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.vault.VaultBackend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** Disconnecting and switching to a folder, with each choice, over real files and a server in memory. */
class LeaveServerViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()

    @get:Rule
    val main = MainDispatcherRule(dispatcher)

    @get:Rule
    val tmp = TemporaryFolder()

    private val scope = CoroutineScope(dispatcher + SupervisorJob())
    private val rig by lazy { MoverRig(tmp.root, scope, dispatcher) }

    @After
    fun tearDown() = scope.cancel()

    private fun isOnServer() = rig.config?.backend is VaultBackend.Remote && rig.tree.isDirectory
    private val LeaveServerViewModel.now get() = prompt.state.value

    /** On the server, with an edit, a new file and a delete the server doesn't have. */
    private suspend fun startWithChanges() {
        rig.startOnServer("a.org" to "a", "b.org" to "b", "c.org" to "c")
        rig.write(rig.tree, "a.org", "edited")
        rig.write(rig.tree, "new.org", "new")
        File(rig.tree, "b.org").delete()
    }

    private fun goOffline() {
        rig.server.before = { _, _ -> throw IOException("offline") }
    }

    // --- Disconnect

    @Test
    fun `disconnecting offline offers export and discard but not sync, and asks twice`() = runBlocking {
        startWithChanges()
        goOffline()
        val before = rig.contents(rig.tree)
        val vm = LeaveServerViewModel(rig.mover)
        vm.disconnect()
        assertEquals(
            PendingPromptState(ServerChange.DISCONNECT, changes = 3, canExport = true, canSync = false), vm.now,
        )
        vm.prompt.goAhead()
        assertTrue(vm.now!!.confirmDiscard)
        assertEquals(before, rig.contents(rig.tree))
        vm.prompt.cancel()
        assertNull(vm.now)
        assertTrue(isOnServer())
        assertEquals(before, rig.contents(rig.tree))

        vm.disconnect()
        vm.prompt.goAhead()
        vm.prompt.goAhead()
        assertNull(vm.now)
        assertNull(rig.config)
        assertFalse(rig.vaultData.exists())
    }

    @Test
    fun `syncing first uploads the changes and leaves only the confirmation`() = runBlocking {
        startWithChanges()
        val vm = LeaveServerViewModel(rig.mover)
        vm.disconnect()
        assertTrue(vm.now!!.canSync)
        vm.prompt.syncNow()
        assertEquals(PendingPromptState(ServerChange.DISCONNECT, changes = 0, canExport = false), vm.now)
        assertEquals(mapOf("a.org" to "edited", "c.org" to "c", "new.org" to "new"), rig.server.contents())
        assertTrue(isOnServer())
        vm.prompt.goAhead()
        assertNull(rig.config)
    }

    @Test
    fun `a sync that fails says so and loses nothing`() = runBlocking {
        startWithChanges()
        val vm = LeaveServerViewModel(rig.mover)
        vm.disconnect()
        goOffline()
        vm.prompt.syncNow()
        assertEquals(PendingPromptState.Failure.SYNC, vm.now!!.failure)
        assertEquals(3, vm.now!!.changes)
        assertFalse(vm.now!!.isBusy)
        assertTrue(isOnServer())
    }

    @Test
    fun `exporting writes the changed files, never over others, and then disconnects without a second question`() =
        runBlocking {
            startWithChanges()
            rig.write(rig.otherFolder, "a.org", "someone else's")
            val vm = LeaveServerViewModel(rig.mover)
            vm.disconnect()
            vm.prompt.export(rig.otherFolder.path)
            assertEquals(2, vm.now!!.exported)
            assertTrue("exporting is not disconnecting", isOnServer())
            assertEquals(
                mapOf("a.org" to "someone else's", "a (1).org" to "edited", "new.org" to "new"),
                rig.contents(rig.otherFolder),
            )
            vm.prompt.goAhead()
            assertNull(rig.config)
        }

    @Test
    fun `an export that fails says so and stays`() = runBlocking {
        startWithChanges()
        rig.openFolder = { MemoryStore(true).apply { beforeWrite = { throw IOException("full") } } }
        val vm = LeaveServerViewModel(rig.mover)
        vm.disconnect()
        vm.prompt.export("x")
        assertEquals(PendingPromptState.Failure.EXPORT, vm.now!!.failure)
        assertNull(vm.now!!.exported)
        vm.prompt.goAhead()
        assertTrue("still asks twice", vm.now!!.confirmDiscard)
    }

    @Test
    fun `an edit after the question brings the question back`() = runBlocking {
        rig.startOnServer("a.org" to "a", "b.org" to "b")
        val vm = LeaveServerViewModel(rig.mover)
        vm.disconnect()
        assertEquals(0, vm.now!!.changes)
        rig.write(rig.tree, "b.org", "edited since")
        vm.prompt.goAhead()
        assertEquals(1, vm.now!!.changes)
        assertFalse(vm.now!!.isBusy)
        assertTrue(isOnServer())
        assertEquals("edited since", rig.contents(rig.tree)["b.org"])
    }

    // --- Switch to a local folder

    @Test
    fun `without changes the folder is asked for at once and opened as it is`() = runBlocking {
        rig.startOnServer("a.org" to "a")
        rig.write(rig.otherFolder, "mine.org", "mine")
        val vm = LeaveServerViewModel(rig.mover)
        vm.switchToFolder()
        assertNull(vm.now)
        assertTrue(vm.isChoosingFolder.value)
        vm.folderPickerOpened()
        vm.pick(rig.otherFolder.path)
        assertEquals(VaultBackend.Local(rig.otherFolder.path), rig.config!!.backend)
        assertEquals(mapOf("mine.org" to "mine"), rig.contents(rig.otherFolder))
    }

    @Test
    fun `a folder picked while the process was dead asks about the changes first`() = runBlocking {
        startWithChanges()
        val before = rig.contents(rig.tree)
        val vm = LeaveServerViewModel(rig.mover) // Nothing was asked in this process.
        vm.pick(rig.otherFolder.path)
        assertEquals(ServerChange.LOCAL_FOLDER, vm.now!!.reason)
        assertEquals(3, vm.now!!.changes)
        assertEquals(before, rig.contents(rig.tree))
        assertTrue(isOnServer())
    }
}
