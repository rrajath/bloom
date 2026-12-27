package com.rrajath.grove.testing.lifecycle

import androidx.lifecycle.viewModelScope
import com.rrajath.grove.settings.SyncMode
import com.rrajath.grove.sync.SyncState
import com.rrajath.grove.sync.remote.MoverRig
import com.rrajath.grove.sync.remote.PendingChange
import com.rrajath.grove.sync.remote.StoredStatus
import com.rrajath.grove.sync.remote.storedStatus
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.ui.screens.settings.LeaveServerViewModel
import com.rrajath.grove.ui.vault.PendingFile
import com.rrajath.grove.ui.vault.ServerSyncState
import com.rrajath.grove.ui.vault.ServerSyncViewModel
import com.rrajath.grove.vault.VaultBackend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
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

/** An update to a build without remote vaults, on a device whose vault is on a server. */
class PausedVaultTest {

    private val dispatcher = UnconfinedTestDispatcher()

    @get:Rule
    val main = MainDispatcherRule(dispatcher)

    @get:Rule
    val tmp = TemporaryFolder()

    private val scope = CoroutineScope(dispatcher + SupervisorJob())
    private val before by lazy { MoverRig(tmp.root, scope, dispatcher) }
    private val viewModels = mutableListOf<ServerSyncViewModel>()

    @After
    fun tearDown() {
        viewModels.forEach { it.viewModelScope.cancel() }
        scope.cancel()
    }

    /** Two files whose changes never uploaded, then the app starts as the build without remote vaults. */
    private suspend fun updateWithChanges(): MoverRig {
        before.startOnServer("a.org" to "a", "b.org" to "b", "img/p.png" to "png")
        before.write(before.tree, "a.org", "edited")
        before.write(before.tree, "new.org", "new")
        before.syncs.open(null) // The old process is gone.
        return MoverRig(tmp.root, scope, dispatcher, remoteVaults = false).also {
            it.config = before.config
            it.settle()
        }
    }

    private fun MoverRig.statusOf(
        read: suspend (String) -> StoredStatus = { storedStatus(filesDir, it) },
    ): Pair<ServerSyncViewModel, List<ServerSyncState?>> {
        val vm = ServerSyncViewModel(
            syncs, MutableStateFlow(SyncState.Idle), MutableStateFlow(SyncMode.CONTINUOUS), localChanges, read,
        ) {}
        viewModels += vm
        val states = mutableListOf<ServerSyncState?>()
        scope.launch { vm.state.collect { states += it } }
        return vm to states
    }

    @Test
    fun `notes open and save, nothing is deleted, and nothing talks to the server`() = runBlocking {
        val now = updateWithChanges()
        assertNull(now.syncs.current.value)
        assertFalse("not a missing login", now.syncs.loginMissing.value)

        val store = now.vaultOf(now.config!!).fileStore()
        assertEquals("edited", store.read("a.org"))
        store.write("b.org", "saved while paused")

        assertEquals(
            mapOf("a.org" to "edited", "b.org" to "saved while paused", "new.org" to "new", "img/p.png" to "png"),
            now.contents(now.tree),
        )
        assertEquals(mapOf("a.org" to "a", "b.org" to "b", "img/p.png" to "png"), before.server.contents())
        assertEquals(emptyMap<String, String>(), now.server.contents())
    }

    @Test
    fun `the first state says sync is off and names the pending files, and a save adds to them`() = runBlocking {
        val now = updateWithChanges()
        val (vm, states) = now.statusOf()
        val first = states.filterNotNull().first()
        assertTrue(first.isPaused)
        assertEquals(
            listOf(PendingFile("a.org", PendingChange.EDITED), PendingFile("new.org", PendingChange.NEW)), first.pending,
        )
        assertTrue(first.lastSyncedAt != null)

        now.vaultOf(now.config!!).fileStore().write("b.org", "saved while paused")
        assertEquals(listOf("a.org", "b.org", "new.org"), vm.state.value!!.pending.map { it.path })
    }

    @Test
    fun `sync is said to be off even when the pending files can't be read`() = runBlocking {
        val (vm, _) = updateWithChanges().statusOf { throw IOException("disk") }
        assertTrue(vm.state.value!!.isPaused)
    }

    @Test
    fun `switching to a folder asks about the changes without offering to sync, and can export them`() = runBlocking {
        val now = updateWithChanges()
        val (status, _) = now.statusOf()
        val vm = LeaveServerViewModel(now.mover)
        vm.switchToFolder()
        assertEquals(2, vm.prompt.state.value!!.changes)
        assertFalse(vm.prompt.state.value!!.canSync)
        vm.prompt.export(now.otherFolder.path)
        assertEquals(mapOf("a.org" to "edited", "new.org" to "new"), now.contents(now.otherFolder))
        vm.prompt.goAhead()
        assertTrue(vm.isChoosingFolder.value)
        vm.folderPickerOpened()
        vm.pick(now.folder.path)
        assertEquals(VaultBackend.Local(now.folder.path), now.config!!.backend)
        now.settle()
        assertNull("nothing is said about a local folder", status.state.value)
    }

    @Test
    fun `the build with remote vaults picks up where it left off`() = runBlocking {
        val now = updateWithChanges()
        now.vaultOf(now.config!!).fileStore().write("b.org", "saved while paused")
        now.syncs.open(null)
        before.settle()
        before.sync()
        val expected = mapOf("a.org" to "edited", "b.org" to "saved while paused", "new.org" to "new", "img/p.png" to "png")
        assertEquals(expected, before.server.contents())
        assertEquals(expected, before.contents(before.tree))
        assertTrue(File(before.vaultData, "state").isDirectory)
    }
}
