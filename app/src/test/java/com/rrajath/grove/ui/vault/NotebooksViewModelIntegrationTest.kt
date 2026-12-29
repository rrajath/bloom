package com.rrajath.grove.ui.vault

import com.rrajath.grove.testing.support.assertWaitsForVaultLock
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.data.FavoriteNote
import com.rrajath.grove.data.FavoritesRepository
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.settings.PinKind
import com.rrajath.grove.settings.PinnedItem
import com.rrajath.grove.settings.SettingsRepository
import com.rrajath.grove.sync.SyncState
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.OrgFixtures
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.testing.TestVaultSeeder
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.vault.RemoteVaultStore
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer-1 integration coverage for [NotebooksViewModel]: the folder tree built
 * from the Room index, and the notebook/folder create / rename / move / delete
 * operations against a real [Vault] over an in-memory [FakeFileStore] plus their
 * index-row and sync side effects.
 *
 * These operations also re-key icon colours, pins and folder expansion through
 * the real [SettingsRepository], backed by this test's own
 * [IsolatedPreferencesDataStore]. Its writes run on `Dispatchers.IO`, off
 * virtual time, so those assertions poll with [settleUntil].
 * Every VM's scope is cancelled in teardown so its `state` collector and its
 * first-open-defaults write don't leak into the next Robolectric class.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class NotebooksViewModelIntegrationTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val app = ApplicationProvider.getApplicationContext<TestGroveApplication>()

    /** [OrgFixtures.all] plus two notebooks nested under `work/` for the folder cases. */
    private val nested = OrgFixtures.all + mapOf(
        "work/status.org" to "#+TITLE: Status\n\n* TODO Draft the update\n",
        "work/notes/standup.org" to "#+TITLE: Standup\n\n* Blockers\n",
    )

    private val store = FakeFileStore(nested)
    private val vaultFlow = MutableStateFlow<Vault?>(Vault(store, parseDispatcher = mainDispatcherRule.dispatcher))
    private val sync = FakeSyncTrigger()
    private val db: GroveDatabase =
        InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)
    private val repoScope = CoroutineScope(mainDispatcherRule.dispatcher)
    private val settingsStore = IsolatedPreferencesDataStore()
    private val settingsRepository = SettingsRepository(app, repoScope, settingsStore.store)
    private val favoritesStore = IsolatedPreferencesDataStore()
    private val favoritesRepository = FavoritesRepository(favoritesStore.store)

    private val liveVms = mutableListOf<NotebooksViewModel>()

    /**
     * The real [SettingsRepository] reads its DataStore on a real IO thread that
     * `advanceUntilIdle()` doesn't wait for, so a VM built before the first read lands
     * can sit on empty state on a slow runner. Awaiting the first value primes the
     * shared replay cache, which the VM then reads through the test scheduler.
     */
    private suspend fun notebooksVm(): NotebooksViewModel {
        settingsRepository.settings.first()
        return NotebooksViewModel(
            vaultFlow = vaultFlow,
            database = db,
            settingsRepository = settingsRepository,
            sync = sync,
            dispatchers = mainDispatcherRule.appDispatchers,
            favoritesRepository = favoritesRepository,
        ).also { liveVms += it }
    }

    private suspend fun favoriteFiles(): List<String> = favoritesRepository.favorites.first().map { it.fileName }

    /** Seed this test's own (initially empty) favorites store with [favs]. */
    private suspend fun TestScope.seedFavorites(vararg favs: FavoriteNote) {
        favs.forEach { favoritesRepository.addFavorite(it) }
        settleUntil { favoriteFiles() == favs.map { it.fileName } }
    }

    private suspend fun indexedFileNames(): Set<String> =
        db.indexDao().notebooks().map { it.fileName }.toSet()

    /** Poll (real time + scheduler drains) until [condition] holds, or fail. */
    private suspend fun TestScope.settleUntil(timeoutMs: Long = 5_000, condition: suspend () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            advanceUntilIdle()
            if (condition()) return
            @Suppress("BlockingMethodInNonBlockingContext")
            Thread.sleep(20)
        }
        advanceUntilIdle()
        if (!condition()) throw AssertionError("condition not met within ${timeoutMs}ms")
    }

    /** Seed the index and build a VM. */
    private suspend fun TestScope.seededVm(): NotebooksViewModel {
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        return notebooksVm().also {
            // state is SharingStarted.WhileSubscribed now — park a collector so it
            // leaves the NoVault seed and builds the real tree.
            backgroundScope.launch { it.state.collect {} }
        }
    }

    @After
    fun tearDown() {
        liveVms.forEach { it.viewModelScope.cancel() }
        repoScope.cancel()
        favoritesStore.close()
        db.close()
        settingsStore.close()
    }

    @Test
    fun `no vault yields the NoVault state`() = runTest {
        vaultFlow.value = null
        val vm = notebooksVm()
        // WhileSubscribed: without a collector this would read the Loading seed.
        backgroundScope.launch { vm.state.collect {} }
        advanceUntilIdle()

        assertEquals(NotebooksUiState.NoVault, vm.state.value)
    }

    @Test
    fun `an indexed vault builds a Loaded tree with every notebook and its folders`() = runTest {
        val vm = seededVm()
        advanceUntilIdle()

        val loaded = vm.state.value as NotebooksUiState.Loaded
        val names = loaded.notebooks.map { it.fileName }.toSet()
        assertTrue(names.contains("inbox.org"))
        assertTrue(names.contains("work/status.org"))
        assertTrue(names.contains("work/notes/standup.org"))
        assertTrue("the nested files should produce folder rows", loaded.hasFolders)
        assertTrue(loaded.rows.any { it is NotebookTreeRow.Folder && it.node.dir == "work" })
    }

    /** The screen's root collects this state, so an emission per synced file recomposes all of it. */
    @Test
    fun `a pass stepping through its files changes only syncState`() = runTest {
        val vm = seededVm()
        settleUntil { vm.state.value is NotebooksUiState.Loaded }
        val emitted = mutableListOf<NotebooksUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect { emitted += it } }
        assertEquals(1, emitted.size)

        repeat(50) {
            val step = SyncState.Pulling("file$it.org", it, 50)
            sync.emitState(step)
            advanceUntilIdle()
            assertEquals(step, vm.syncState.value)
        }
        assertEquals("only the state from before the pass", 1, emitted.size)
    }

    @Test
    fun `createNotebook writes the file and requests a sync`() = runTest {
        val vm = seededVm()

        vm.createNotebook("ideas")
        settleUntil { sync.syncRequests.contains("notebook created") }

        assertTrue(store.exists("ideas.org"))
    }

    @Test
    fun `createNotebook onto an existing name writes nothing and never syncs`() = runTest {
        val vm = seededVm()
        val before = store.snapshot()

        vm.createNotebook("inbox")
        advanceUntilIdle()

        assertEquals("the collision must not create a file", before, store.snapshot())
        assertFalse("no sync for a rejected create", sync.syncRequests.contains("notebook created"))
    }

    @Test
    fun `renameNotebook moves the file and drops the stale index row`() = runTest {
        val vm = seededVm()

        vm.renameNotebook("reading-list.org", "library")
        settleUntil { store.exists("library.org") && !indexedFileNames().contains("reading-list.org") }

        assertFalse(store.exists("reading-list.org"))
    }

    @Test
    fun `renameNotebook keeps the notebook in its folder`() = runTest {
        val vm = seededVm()

        vm.renameNotebook("work/status.org", "renamed")
        settleUntil { store.exists("work/renamed.org") }

        assertFalse(store.exists("work/status.org"))
        assertFalse(store.exists("renamed.org"))
    }

    @Test
    fun `renameNotebook onto an existing name is rejected and still syncs`() = runTest {
        val vm = seededVm()

        vm.renameNotebook("reading-list.org", "inbox")
        settleUntil { sync.syncRequests.contains("notebook renamed") }

        assertTrue("the rename must be rejected, not applied", store.exists("reading-list.org"))
    }

    @Test
    fun `deleteNotebook removes the file and its index row and syncs`() = runTest {
        val vm = seededVm()

        vm.deleteNotebook("table.org")
        settleUntil { sync.syncRequests.contains("notebook deleted") }

        assertFalse(store.exists("table.org"))
        assertFalse(indexedFileNames().contains("table.org"))
    }

    @Test
    fun `moveNotebook relocates the file into the target directory`() = runTest {
        val vm = seededVm()

        vm.moveNotebook("inbox.org", "work")
        settleUntil { store.exists("work/inbox.org") && !indexedFileNames().contains("inbox.org") }

        assertFalse(store.exists("inbox.org"))
    }

    @Test
    fun `deleteFolder removes every descendant notebook`() = runTest {
        val vm = seededVm()

        vm.deleteFolder("work")
        settleUntil { !store.exists("work/status.org") && !store.exists("work/notes/standup.org") }

        assertTrue("a file outside the folder is untouched", store.exists("inbox.org"))
    }

    @Test
    fun `renameFolder moves every descendant under the new directory`() = runTest {
        val vm = seededVm()

        vm.renameFolder("work", "office")
        settleUntil { store.exists("office/status.org") && store.exists("office/notes/standup.org") }

        assertFalse(store.exists("work/status.org"))
    }

    @Test
    fun `renameNotebook and moveNotebook keep favorites pointing at the file`() = runTest {
        val vm = seededVm()
        seedFavorites(
            FavoriteNote("work/status.org", 2, "Draft the update", customId = "S"),
            FavoriteNote("inbox.org", 0, "Untouched"),
        )

        vm.renameNotebook("work/status.org", "renamed")
        settleUntil { favoriteFiles() == listOf("work/renamed.org", "inbox.org") }

        vm.moveNotebook("work/renamed.org", "")
        settleUntil { favoriteFiles() == listOf("renamed.org", "inbox.org") }
    }

    @Test
    fun `renameFolder re-bases favorites in descendant files`() = runTest {
        val vm = seededVm()
        seedFavorites(
            FavoriteNote("work/status.org", 2, "Draft", customId = "S"),
            FavoriteNote("work/notes/standup.org", 2, "Blockers"),
        )

        vm.renameFolder("work", "office")
        settleUntil { favoriteFiles() == listOf("office/status.org", "office/notes/standup.org") }
    }

    @Test
    fun `movePin swaps with the visible neighbour and skips a stale pin`() = runTest {
        val vm = seededVm()
        val inbox = PinnedItem(PinKind.FILE, "inbox.org")
        val stale = PinnedItem(PinKind.FILE, "gone.org")
        val work = PinnedItem(PinKind.FOLDER, "work")
        // Seed through awaited repository calls, not vm.pinNotebook/pinFolder: those each
        // launch a write that hops to Dispatchers.IO on its own, so three fired back to back
        // reach DataStore's serial writer in whatever order the IO pool schedules them, and
        // the pin order (which this test is about) comes out random. Awaiting each write
        // fixes the order to inbox, gone, work.
        settingsRepository.pinNotebook("inbox.org")
        settingsRepository.pinNotebook("gone.org")
        settingsRepository.pinFolder("work")
        settleUntil { (vm.state.value as? NotebooksUiState.Loaded)?.livePins == listOf(inbox, work) }

        vm.movePin(work, -1)
        settleUntil { settingsRepository.settings.first().pinnedItems == listOf(work, stale, inbox) }

        // Already at the top: no-op.
        settleUntil { (vm.state.value as? NotebooksUiState.Loaded)?.livePins == listOf(work, inbox) }
        vm.movePin(work, -1)
        settleUntil { settingsRepository.settings.first().pinnedItems == listOf(work, stale, inbox) }
    }

    @Test
    fun `renameNotebook carries the notebook's colour and pin to the new name`() = runTest {
        val vm = seededVm()
        settingsRepository.setNotebookColor("reading-list.org", "sage")
        settingsRepository.pinNotebook("reading-list.org")

        vm.renameNotebook("reading-list.org", "library")
        settleUntil {
            val s = settingsRepository.settings.first()
            s.notebookColors == mapOf("library.org" to "sage") &&
                s.pinnedItems == listOf(PinnedItem(PinKind.FILE, "library.org"))
        }
    }

    @Test
    fun `moveNotebook carries the notebook's colour and pin into the target directory`() = runTest {
        val vm = seededVm()
        settingsRepository.setNotebookColor("inbox.org", "rust")
        settingsRepository.pinNotebook("inbox.org")

        vm.moveNotebook("inbox.org", "work")
        settleUntil {
            val s = settingsRepository.settings.first()
            s.notebookColors == mapOf("work/inbox.org" to "rust") &&
                s.pinnedItems == listOf(PinnedItem(PinKind.FILE, "work/inbox.org"))
        }
    }

    @Test
    fun `renameFolder re-bases colours and pins under the folder`() = runTest {
        val vm = seededVm()
        settingsRepository.setFolderColor("work", "sage")
        settingsRepository.setNotebookColor("work/notes/standup.org", "rust")
        settingsRepository.setNotebookColor("inbox.org", "ink")
        settingsRepository.pinFolder("work")
        settingsRepository.pinNotebook("work/status.org")

        vm.renameFolder("work", "office")
        settleUntil {
            val s = settingsRepository.settings.first()
            s.folderColors == mapOf("office" to "sage") &&
                s.notebookColors == mapOf("office/notes/standup.org" to "rust", "inbox.org" to "ink") &&
                s.pinnedItems == listOf(
                    PinnedItem(PinKind.FOLDER, "office"),
                    PinnedItem(PinKind.FILE, "office/status.org"),
                )
        }
    }

    @Test
    fun `deleteFolder drops colours and pins under the folder and keeps the rest`() = runTest {
        val vm = seededVm()
        settingsRepository.setFolderColor("work", "sage")
        settingsRepository.setNotebookColor("work/status.org", "rust")
        settingsRepository.setNotebookColor("inbox.org", "ink")
        settingsRepository.pinFolder("work")
        settingsRepository.pinNotebook("work/notes/standup.org")
        settingsRepository.pinNotebook("inbox.org")

        vm.deleteFolder("work")
        settleUntil {
            val s = settingsRepository.settings.first()
            s.folderColors.isEmpty() &&
                s.notebookColors == mapOf("inbox.org" to "ink") &&
                s.pinnedItems == listOf(PinnedItem(PinKind.FILE, "inbox.org"))
        }
    }

    @Test
    fun `toggleFolder persists the folder's expansion`() = runTest {
        val vm = seededVm()
        // Let the first-open heuristic stamp its expanded set first, so it can't
        // overwrite the toggle below.
        settleUntil {
            settingsRepository.settings.first().notebooksTreeDefaultsApplied &&
                vm.state.value is NotebooksUiState.Loaded
        }
        val before = settingsRepository.settings.first().expandedFolders
        val expected = if ("work" in before) before - "work" else before + "work"

        vm.toggleFolder("work")
        settleUntil { settingsRepository.settings.first().expandedFolders == expected }

        vm.toggleFolder("work")
        settleUntil { settingsRepository.settings.first().expandedFolders == before }
    }

    // --- vault write lock (structural ops can't interleave with a save) ---

    @Test
    fun `createNotebook waits for the vault write lock`() = runTest {
        val vm = seededVm()

        assertWaitsForVaultLock(vaultFlow.value!!, { store.snapshot() }) { vm.createNotebook("ideas") }

        settleUntil { store.exists("ideas.org") }
    }

    @Test
    fun `renameNotebook waits for the vault write lock`() = runTest {
        val vm = seededVm()

        assertWaitsForVaultLock(vaultFlow.value!!, { store.snapshot() }) {
            vm.renameNotebook("reading-list.org", "library")
        }

        settleUntil { store.exists("library.org") }
        assertFalse(store.exists("reading-list.org"))
    }

    @Test
    fun `deleteNotebook waits for the vault write lock`() = runTest {
        val vm = seededVm()

        assertWaitsForVaultLock(vaultFlow.value!!, { store.snapshot() }) { vm.deleteNotebook("reading-list.org") }

        settleUntil { !store.exists("reading-list.org") }
    }

    @Test
    fun `a vault on a server says so and refuses a name that differs only in case`() = runTest {
        vaultFlow.value = Vault(
            RemoteVaultStore("v", store, onChange = {}), parseDispatcher = mainDispatcherRule.dispatcher,
        )
        val vm = seededVm()
        settleUntil { vm.state.value is NotebooksUiState.Loaded }
        assertTrue((vm.state.value as NotebooksUiState.Loaded).onServer)
        val events = mutableListOf<NotebookEditEvent>()
        // Unconfined: advanceUntilIdle doesn't wait for work that only the background scope has.
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.editEvents.collect { events += it } }
        advanceUntilIdle()
        val before = store.snapshot()

        vm.createNotebook("INBOX")
        settleUntil { events.size == 1 }
        vm.renameNotebook("reading-list.org", "Inbox")
        settleUntil { events.size == 2 }

        assertTrue(events.all { it is NotebookEditEvent.NameTaken })
        assertEquals(before, store.snapshot())
    }
}
