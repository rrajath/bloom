package com.rrajath.grove.ui.search

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.data.GroveDatabase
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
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
 * A search matching more than [SearchViewModel.FIRST_PAGE_FILES] files shows its
 * first page before every row is built. What the user sees first must be the top
 * of the final list, in the final order, with the counts held back until known.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SearchFirstPageTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val db: GroveDatabase =
        InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)
    private val liveVms = mutableListOf<SearchViewModel>()

    @After
    fun tearDown() {
        liveVms.forEach { it.viewModelScope.cancel() }
        db.close()
    }

    /**
     * [bodyFiles] files with "zebra" in a body line, plus two whose heading is
     * exactly "zebra": those rank first, ahead of every body-only file.
     */
    private fun vault(bodyFiles: Int): FakeFileStore {
        val files = (1..bodyFiles).associate { i ->
            "note-%03d.org".format(i) to "* Heading $i\nA zebra crossed line $i.\n"
        } + mapOf(
            "title-a.org" to "* zebra\nnothing else here\n",
            "title-b.org" to "* zebra\nnothing else here\n",
        )
        return FakeFileStore(files)
    }

    private fun TestScope.readySearch(store: FakeFileStore): SearchViewModel {
        val vm = SearchViewModel(
            vaultFlow = MutableStateFlow(Vault(store, parseDispatcher = mainDispatcherRule.dispatcher)),
            sync = FakeSyncTrigger(),
            searchRepository = SearchRepository(ApplicationProvider.getApplicationContext<Application>()),
            database = db,
            keywordsFlow = MutableStateFlow(OrgKeywords.DEFAULT),
            settings = FakeSettingsRepository(),
            dispatchers = mainDispatcherRule.appDispatchers,
        ).also { liveVms += it }
        // Facets arrive via a real DataStore on a real IO thread (see
        // SearchViewModelIntegrationTest.readySearch): wait until they have.
        val deadline = System.currentTimeMillis() + 5_000
        advanceUntilIdle()
        while (vm.state.value.catalog.notebooks.isEmpty()) {
            check(System.currentTimeMillis() < deadline) { "SearchViewModel never received its facets" }
            Thread.sleep(5)
            advanceUntilIdle()
        }
        return vm
    }

    /** Every state [vm] publishes for "zebra", in order, from the query on. */
    private fun TestScope.statesFor(vm: SearchViewModel): List<SearchUiState> {
        val seen = mutableListOf<SearchUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect { seen += it } }
        vm.onQueryChange("zebra")
        advanceTimeBy(400) // clear the 300ms debounce
        advanceUntilIdle()
        return seen.filter { it.query == "zebra" && !it.isBlank }
    }

    @Test
    fun `a large search shows the top of the final list first, counts held back`() = runTest {
        val store = vault(bodyFiles = 70)
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = readySearch(store)

        val states = statesFor(vm)
        val first = states.first()
        val final = states.last()

        // First on screen: one page of files, no counts yet.
        assertTrue("first state should hold the counts back", first.countsPending)
        assertEquals(SearchViewModel.FIRST_PAGE_FILES, first.groups.size)
        assertEquals(0, first.resultCount)

        // Then everything, with exact counts.
        assertFalse(final.countsPending)
        assertEquals(72, final.groups.size)
        assertEquals(72, final.notebookCount)
        assertEquals(final.groups.sumOf { it.rows.size }, final.resultCount)

        // Invariant: the first page is exactly the top of the final list, rows
        // included, so nothing on screen reorders or changes when the rest lands.
        assertEquals(final.groups.take(SearchViewModel.FIRST_PAGE_FILES), first.groups)

        // Ranking is unchanged: exact heading-title matches lead.
        assertEquals(setOf("title-a.org", "title-b.org"), first.groups.take(2).map { it.fileName }.toSet())
    }

    @Test
    fun `a search within one page shows its final result first, never pending`() = runTest {
        val store = vault(bodyFiles = 10)
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = readySearch(store)

        val states = statesFor(vm)

        assertTrue("no state may be pending", states.none { it.countsPending })
        val first = states.first()
        assertEquals(12, first.groups.size)
        assertEquals(12, first.notebookCount)
        assertEquals(first.groups.sumOf { it.rows.size }, first.resultCount)
    }
}
