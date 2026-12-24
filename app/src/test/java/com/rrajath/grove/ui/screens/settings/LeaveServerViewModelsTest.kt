package com.rrajath.grove.ui.screens.settings

import com.rrajath.grove.sync.remote.CopyQuestions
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

/** Disconnecting and moving off, with each choice, over real files and a server in memory. */
class LeaveServerViewModelsTest {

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
    private val DisconnectViewModel.now get() = prompt.state.value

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
        val vm = DisconnectViewModel(rig.mover)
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
        val vm = DisconnectViewModel(rig.mover)
        vm.disconnect()
        assertTrue(vm.now!!.canSync)
        vm.prompt.syncNow()
        assertEquals(PendingPromptState(ServerChange.DISCONNECT, changes = 0), vm.now)
        assertEquals(mapOf("a.org" to "edited", "c.org" to "c", "new.org" to "new"), rig.server.contents())
        assertTrue(isOnServer())
        vm.prompt.goAhead()
        assertNull(rig.config)
    }

    @Test
    fun `a sync that fails says so and loses nothing`() = runBlocking {
        startWithChanges()
        val vm = DisconnectViewModel(rig.mover)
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
            val vm = DisconnectViewModel(rig.mover)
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
        val vm = DisconnectViewModel(rig.mover)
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
        val vm = DisconnectViewModel(rig.mover)
        vm.disconnect()
        assertEquals(0, vm.now!!.changes)
        rig.write(rig.tree, "b.org", "edited since")
        vm.prompt.goAhead()
        assertEquals(1, vm.now!!.changes)
        assertFalse(vm.now!!.isBusy)
        assertTrue(isOnServer())
        assertEquals("edited since", rig.contents(rig.tree)["b.org"])
    }

    // --- Move off

    private fun moveOff() = MoveOffViewModel(rig.mover).apply { refresh() }
    private val MoveOffViewModel.now get() = state.value

    @Test
    fun `the count is shown and an empty folder needs no questions`() = runBlocking {
        startWithChanges()
        val all = rig.contents(rig.tree)
        val vm = moveOff()
        assertEquals(3, vm.now.pending)
        assertTrue(vm.now.canSync)
        vm.pick(rig.otherFolder.path)
        assertTrue(vm.now.isDone)
        assertEquals(all, rig.contents(rig.otherFolder))
    }

    @Test
    fun `sync now empties the count`() = runBlocking {
        startWithChanges()
        val vm = moveOff()
        vm.syncNow()
        assertEquals(0, vm.now.pending)
        assertFalse(vm.now.isBusy)
        assertTrue(Op.DELETE to "b.org" in rig.server.writes)
    }

    @Test
    fun `a conflict blocks picking until it is resolved`() = runBlocking {
        rig.startOnServer("inbox.org" to "* Base\n")
        rig.write(rig.tree, "inbox.org", "* Device\n")
        rig.server.put("inbox.org", "* Server\n")
        rig.sync()
        val vm = moveOff()
        assertEquals(listOf("inbox.org"), vm.now.conflicts)
        assertFalse(vm.now.canPick)
        vm.pick(rig.otherFolder.path)
        assertEquals(emptyMap<String, String>(), rig.contents(rig.otherFolder))

        rig.tree.listFiles()!!.single { "bloom-conflict" in it.name }.delete()
        vm.refresh()
        assertTrue(vm.now.canPick)
    }

    @Test
    fun `nothing is written before the choice, and keeping both is preselected`() = runBlocking {
        rig.startOnServer("inbox.org" to "new", "z.org" to "z")
        rig.write(rig.otherFolder, "inbox.org", "old")
        run {
            val vm = moveOff()
            vm.pick(rig.otherFolder.path)
            assertEquals(CopyQuestions(differing = listOf("inbox.org")), vm.now.questions)
            assertFalse(vm.now.overwrite)
            assertEquals(mapOf("inbox.org" to "old"), rig.contents(rig.otherFolder))
            vm.back()
            assertNull(vm.now.questions)
            assertTrue(isOnServer())

            vm.pick(rig.otherFolder.path)
            vm.move()
            assertTrue(vm.now.isDone)
            assertEquals(
                mapOf("inbox.org" to "new", "inbox (1).org" to "old", "z.org" to "z"), rig.contents(rig.otherFolder),
            )
        }
    }

    @Test
    fun `overwriting replaces the folder's file`() = runBlocking {
        rig.startOnServer("inbox.org" to "new")
        rig.write(rig.otherFolder, "inbox.org", "old")
        val vm = moveOff()
        vm.pick(rig.otherFolder.path)
        vm.setOverwrite(true)
        vm.move()
        assertEquals(mapOf("inbox.org" to "new"), rig.contents(rig.otherFolder))
    }

    @Test
    fun `a file the folder refuses is named and the vault stays`() = runBlocking {
        rig.startOnServer("a.org" to "a", "b.org" to "b")
        rig.openFolder = { MemoryStore(true).apply { beforeWrite = { if (it == "b.org") throw IOException("full") } } }
        val vm = moveOff()
        vm.pick("x")
        assertEquals(MoveOffFailure("b.org"), vm.now.failure)
        assertFalse(vm.now.isBusy)
        assertFalse(vm.now.isDone)
        assertTrue(vm.now.canPick)
        assertTrue(isOnServer())
    }

    @Test
    fun `a folder picked while the process was dead is used by the new one`() = runBlocking {
        rig.startOnServer("a.org" to "a")
        val vm = MoveOffViewModel(rig.mover) // The picker's answer arrives before the screen's first refresh.
        assertEquals(MoveOffState(), vm.now)
        vm.pick(rig.otherFolder.path)
        assertTrue(vm.now.isDone)
        assertEquals(mapOf("a.org" to "a"), rig.contents(rig.otherFolder))
    }
}
