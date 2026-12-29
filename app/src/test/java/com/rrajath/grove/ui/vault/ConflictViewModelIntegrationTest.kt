package com.rrajath.grove.ui.vault

import android.app.Application
import com.rrajath.grove.AppDispatchers
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.sync.ConflictResolution
import com.rrajath.grove.sync.ConflictSource
import com.rrajath.grove.sync.OrphanResolution
import com.rrajath.grove.sync.OrphanedConflictCopy
import com.rrajath.grove.sync.SyncConflicts
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.OrgFixtures
import com.rrajath.grove.testing.TestVaultSeeder
import com.rrajath.grove.testing.support.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer-1 integration coverage for [ConflictViewModel]: it pairs the conflict
 * copy name cached on the notebook row with the two file texts the sync layer
 * hands back, and it reacts to a resolution that no longer had anything to write
 * by reloading rather than reporting a false success.
 *
 * The resolution *mechanics* (what KEEP_CURRENT / KEEP_CONFLICT_COPY / KEEP_BOTH
 * write to disk) are pinned by `SyncConflictsTest`; here [FakeSyncTrigger] stands
 * in for that layer so the VM's own branching is what's under test.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ConflictViewModelIntegrationTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val store = FakeFileStore(OrgFixtures.withConflict)
    private val db: GroveDatabase =
        InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)

    /** Index the vault and mark `notes.org` as shadowed by its sync-conflict sibling. */
    private suspend fun seedConflictRow() {
        TestVaultSeeder.index(db, store)
        db.indexDao().setConflict(OrgFixtures.CONFLICT_FILE, OrgFixtures.CONFLICT_SIBLING)
    }

    private fun conflictVm(
        sync: FakeSyncTrigger = FakeSyncTrigger(
            onConflictTexts = { name ->
                if (name == OrgFixtures.CONFLICT_FILE) {
                    OrgFixtures.CONFLICT_LOCAL to OrgFixtures.CONFLICT_REMOTE
                } else null
            },
        ),
        dispatchers: AppDispatchers = mainDispatcherRule.appDispatchers,
    ) = ConflictViewModel(database = db, sync = sync, dispatchers = dispatchers)

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `load pairs the copy name with both file texts and a formatted label`() = runTest {
        seedConflictRow()
        val vm = conflictVm()

        vm.load(OrgFixtures.CONFLICT_FILE)
        advanceUntilIdle()

        val state = vm.state.value as ConflictUiState.Loaded
        assertEquals(OrgFixtures.CONFLICT_FILE, state.fileName)
        assertEquals(OrgFixtures.CONFLICT_LOCAL, state.currentText)
        assertEquals(OrgFixtures.CONFLICT_REMOTE, state.copyText)
        assertEquals(SyncConflicts.label(OrgFixtures.CONFLICT_SIBLING), state.copyLabel)
        assertEquals("2026-09-03 12:00", state.copyLabel)
        assertEquals(ConflictSource.SYNCTHING, state.source)
    }

    @Test
    fun `the diff is worked out off Main and arrives with the texts`() = runTest {
        seedConflictRow()
        // Has a clock of its own, so nothing on it runs until it is told to.
        val background = TestCoroutineScheduler()
        val vm = conflictVm(
            dispatchers = mainDispatcherRule.appDispatchers.copy(default = StandardTestDispatcher(background)),
        )

        vm.load(OrgFixtures.CONFLICT_FILE)
        advanceUntilIdle()
        assertEquals(ConflictUiState.Loading, vm.state.value)

        background.advanceUntilIdle()
        advanceUntilIdle()
        val state = vm.state.value as ConflictUiState.Loaded
        assertEquals(computeUnifiedDiff(state.currentText, state.copyText), state.diff)
        assertTrue(state.diff.any { it is DiffRow.Line && it.prefix == '+' })
    }

    @Test
    fun `load with no conflict row on the notebook resolves to NoConflict`() = runTest {
        TestVaultSeeder.index(db, store) // indexed, but setConflict never called
        val vm = conflictVm()

        vm.load(OrgFixtures.CONFLICT_FILE)
        advanceUntilIdle()

        assertEquals(ConflictUiState.NoConflict, vm.state.value)
    }

    @Test
    fun `load resolves to NoConflict when the sync layer has no texts to show`() = runTest {
        seedConflictRow()
        // The row still points at a copy, but sync says the copy is already gone.
        val vm = conflictVm(FakeSyncTrigger(onConflictTexts = { null }))

        vm.load(OrgFixtures.CONFLICT_FILE)
        advanceUntilIdle()

        assertEquals(ConflictUiState.NoConflict, vm.state.value)
    }

    @Test
    fun `resolve reports Resolved when the sync layer wrote something`() = runTest {
        seedConflictRow()
        val resolutions = mutableListOf<ConflictResolution>()
        val vm = conflictVm(
            FakeSyncTrigger(
                onConflictTexts = { OrgFixtures.CONFLICT_LOCAL to OrgFixtures.CONFLICT_REMOTE },
                onResolveConflict = { _, resolution -> resolutions += resolution; true },
            ),
        )
        vm.load(OrgFixtures.CONFLICT_FILE)
        advanceUntilIdle()

        vm.resolve(OrgFixtures.CONFLICT_FILE, ConflictResolution.KEEP_BOTH)
        advanceUntilIdle()

        assertEquals(ConflictUiState.Resolved, vm.state.value)
        assertEquals(listOf(ConflictResolution.KEEP_BOTH), resolutions)
    }

    @Test
    fun `resolve reloads instead of claiming success when nothing was written`() = runTest {
        seedConflictRow()
        val vm = conflictVm(
            FakeSyncTrigger(
                // The copy vanished from under the picker: resolveConflict is a no-op
                // and conflictTexts now returns null, so the reload lands on NoConflict.
                onConflictTexts = { null },
                onResolveConflict = { _, _ -> false },
            ),
        )
        vm.load(OrgFixtures.CONFLICT_FILE)
        advanceUntilIdle()

        vm.resolve(OrgFixtures.CONFLICT_FILE, ConflictResolution.KEEP_CURRENT)
        advanceUntilIdle()

        assertEquals(ConflictUiState.NoConflict, vm.state.value)
        assertTrue(vm.state.value !is ConflictUiState.Resolved)
    }

    // --- orphaned copy: the notebook was deleted here, changed elsewhere ---

    private val orphanName = "gone.org"
    private val orphanCopy = OrphanedConflictCopy(
        copyName = "gone.sync-conflict-20261201-014416-DEVICE.org",
        text = "* Edited on the laptop",
    )

    @Test
    fun `load shows an orphaned copy when the notebook itself is gone`() = runTest {
        TestVaultSeeder.index(db, store) // gone.org has no notebook row
        val vm = conflictVm(FakeSyncTrigger(onOrphanedConflict = { if (it == orphanName) orphanCopy else null }))

        vm.load(orphanName)
        advanceUntilIdle()

        assertEquals(
            ConflictUiState.Orphaned(
                fileName = orphanName,
                copyText = "* Edited on the laptop",
                copyLabel = "2026-12-01 01:44",
                source = ConflictSource.SYNCTHING,
            ),
            vm.state.value,
        )
    }

    @Test
    fun `resolving an orphaned copy reports Resolved when it was applied`() = runTest {
        TestVaultSeeder.index(db, store)
        val resolutions = mutableListOf<OrphanResolution>()
        val vm = conflictVm(
            FakeSyncTrigger(
                onOrphanedConflict = { orphanCopy },
                onResolveOrphanedConflict = { _, r -> resolutions += r; true },
            ),
        )
        vm.load(orphanName)
        advanceUntilIdle()

        vm.resolveOrphan(orphanName, OrphanResolution.RESTORE)
        advanceUntilIdle()

        assertEquals(ConflictUiState.Resolved, vm.state.value)
        assertEquals(listOf(OrphanResolution.RESTORE), resolutions)
    }

    @Test
    fun `resolving an orphaned copy that changed underneath reloads`() = runTest {
        TestVaultSeeder.index(db, store)
        var copy: OrphanedConflictCopy? = orphanCopy
        val vm = conflictVm(
            FakeSyncTrigger(
                onOrphanedConflict = { copy },
                onResolveOrphanedConflict = { _, _ -> false },
            ),
        )
        vm.load(orphanName)
        advanceUntilIdle()

        copy = null // Syncthing removed the copy while the screen was open
        vm.resolveOrphan(orphanName, OrphanResolution.DISCARD)
        advanceUntilIdle()

        assertEquals(ConflictUiState.NoConflict, vm.state.value)
    }
}
