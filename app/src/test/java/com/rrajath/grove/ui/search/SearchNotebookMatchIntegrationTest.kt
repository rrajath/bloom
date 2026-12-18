package com.rrajath.grove.ui.search

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.data.RoomNoteIndex
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.search.SearchRepository
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.TestVaultSeeder
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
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
 * A notebook is findable by its file name and its `#+title:` even when it holds
 * no notes at all: a fresh org-roam node is only a property drawer plus `#+`
 * keywords, so the index has a `notebooks` row for it but no `notes` rows.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SearchNotebookMatchIntegrationTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    // The exact shape a roam capture template writes for a node made from a selection.
    private val emptyNode = "org-roam/20261215122246-benchmarking_bloom.org"
    private val emptyNodeText = ":PROPERTIES:\n:ID: 83796897-D4D2-4155-844F-B14D378D8631\n:END:\n" +
        "#+title: Benchmarking Bloom\n#+roam_refs: \n"

    // A node whose title shares no word with its file name, and has body text that doesn't match.
    private val renamedNode = "org-roam/20240101090000-old_slug.org"
    private val renamedNodeText = "#+title: Systems Thinking as a Language\n\nSome unrelated body text.\n"

    private val store = FakeFileStore(
        mapOf(
            emptyNode to emptyNodeText,
            renamedNode to renamedNodeText,
            "work.org" to "* Lunch plans\nramen again\n",
        ),
    )
    private val vaultFlow = MutableStateFlow<Vault?>(Vault(store, parseDispatcher = mainDispatcherRule.dispatcher))
    private val db: GroveDatabase =
        InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)
    private val liveVms = mutableListOf<SearchViewModel>()

    private fun search() = SearchViewModel(
        vaultFlow = vaultFlow,
        sync = FakeSyncTrigger(),
        searchRepository = SearchRepository(ApplicationProvider.getApplicationContext<Application>()),
        database = db,
        keywordsFlow = MutableStateFlow(OrgKeywords.DEFAULT),
        settings = FakeSettingsRepository(),
        dispatchers = mainDispatcherRule.appDispatchers,
    ).also { liveVms += it }

    @After
    fun tearDown() {
        liveVms.forEach { it.viewModelScope.cancel() }
        db.close()
    }

    /** See SearchViewModelIntegrationTest.readySearch: facets arrive on a real IO thread. */
    private suspend fun TestScope.indexedVm(): SearchViewModel {
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = search()
        val deadline = System.currentTimeMillis() + 5_000
        advanceUntilIdle()
        while (vm.state.value.catalog.notebooks.isEmpty()) {
            check(System.currentTimeMillis() < deadline) { "SearchViewModel never received its facets" }
            Thread.sleep(5)
            advanceUntilIdle()
        }
        return vm
    }

    private fun TestScope.query(vm: SearchViewModel, text: String) {
        vm.onQueryChange(text)
        advanceTimeBy(400)
        advanceUntilIdle()
    }

    @Test
    fun `one index write re-runs an open search once`() = runTest {
        val vm = indexedVm()
        query(vm, "ramen")
        assertEquals(listOf("work.org"), vm.state.value.groups.map { it.fileName })
        val before = vm.searchRuns.get()

        // One file indexed the way a sync does: `notes` and `notebooks` change in
        // one transaction, and Room re-emits each table's flow on its own.
        RoomNoteIndex(db).indexNotebook(
            fileName = "food.org",
            revision = "1:1",
            text = "* Ramen shops\nnear the station\n",
            lastModified = 1L,
            conflictFileName = null,
        )
        advanceUntilIdle()

        assertEquals(1, vm.searchRuns.get() - before)
        assertEquals(setOf("work.org", "food.org"), vm.state.value.groups.mapTo(HashSet()) { it.fileName })
    }

    @Test
    fun `a notebook with no notes is found by its file name`() = runTest {
        val vm = indexedVm()
        query(vm, "benchmarking")

        val group = vm.state.value.groups.single { it.fileName == emptyNode }
        assertNotNull(group.nameMatch)
        assertTrue(group.hasFileRow)
        assertEquals(1, vm.state.value.resultCount)
    }

    @Test
    fun `a notebook with no notes is found by its title words`() = runTest {
        val vm = indexedVm()
        query(vm, "Benchmarking Bloom")

        assertEquals(listOf(emptyNode), vm.state.value.groups.map { it.fileName })
        assertNotNull(vm.state.value.groups.single().nameMatch)
    }

    @Test
    fun `a notebook is found by a title that is not in its file name`() = runTest {
        val vm = indexedVm()
        query(vm, "systems thinking")

        val group = vm.state.value.groups.single()
        assertEquals(renamedNode, group.fileName)
        val match = assertNotNull(group.nameMatch)
        // "Systems" and "Thinking" in the title; nothing in the file name.
        assertEquals(listOf(0..6, 8..15), match.titleRanges)
        assertTrue(match.ranges.isEmpty())
    }

    @Test
    fun `filenames scope also matches titles`() = runTest {
        val vm = indexedVm()
        vm.toggleScope(SearchScope.FILENAMES)
        query(vm, "systems thinking")

        assertEquals(listOf(renamedNode), vm.state.value.groups.map { it.fileName })
    }

    @Test
    fun `a term in neither the name nor the title is not a notebook match`() = runTest {
        val vm = indexedVm()
        query(vm, "benchmarking language")

        assertTrue(vm.state.value.groups.none { it.nameMatch != null })
    }
}

private fun <T : Any> assertNotNull(value: T?): T {
    org.junit.Assert.assertNotNull(value)
    return value!!
}
