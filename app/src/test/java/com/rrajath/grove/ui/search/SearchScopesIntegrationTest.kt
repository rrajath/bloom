package com.rrajath.grove.ui.search

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.linkednotes.LinkedNotesState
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Search scopes (Headings / Filenames / Linked Notes) run against the real FTS index:
 * what each scope keeps, what it drops, and that no scope is today's search.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SearchScopesIntegrationTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val store = FakeFileStore(
        mapOf(
            // Name matches "ramen"; one heading title matches, one only in body.
            "ramen-guide.org" to "* Tokyo trip\nWe ate ramen every night.\n* Ramen shops\nIchiran\n",
            // A body-only match and a title match.
            "work.org" to "* Lunch plans\nramen again\n* TODO Book ramen table\n",
            // Tag-only match.
            "notes.org" to "* Groceries :ramen:\n",
            // Linked Notes fixture (folder "roam"); none of it contains "ramen".
            // A file node matched by its #+title:.
            "roam/miso-soup.org" to ":PROPERTIES:\n:ID: f-miso\n:END:\n#+title: Miso soup\n",
            // A file node whose title doesn't match, with one ID'd heading and one plain heading.
            "roam/broth.org" to ":PROPERTIES:\n:ID: f-broth\n:END:\n#+title: Broth\n" +
                "* Miso glaze\n:PROPERTIES:\n:ID: h-glaze\n:END:\n* Miso notes\n",
            // A file-level ROAM_EXCLUDE hides its ID'd heading.
            "roam/excluded.org" to ":PROPERTIES:\n:ROAM_EXCLUDE: t\n:END:\n#+title: Excluded\n" +
                "* Miso excluded\n:PROPERTIES:\n:ID: h-ex\n:END:\n",
            // A file node that matches only by path, never by title.
            "roam/miso-path.org" to ":PROPERTIES:\n:ID: f-path\n:END:\n#+title: Tofu\n",
            // Nodes outside the linked notes folder.
            "outside/miso-out.org" to ":PROPERTIES:\n:ID: f-out\n:END:\n#+title: Miso outside\n" +
                "* Miso outer\n:PROPERTIES:\n:ID: h-out\n:END:\n",
        ),
    )
    private val linkedScope = MutableStateFlow(LinkedNotesScope(LinkedNotesState.Active("roam"), attach = null))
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
        linkedNotesScope = linkedScope,
    ).also { liveVms += it }

    @After
    fun tearDown() {
        liveVms.forEach { it.viewModelScope.cancel() }
        db.close()
    }

    /** See SearchViewModelIntegrationTest.readySearch: facets arrive on a real IO thread. */
    private fun TestScope.readySearch(): SearchViewModel {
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

    private suspend fun TestScope.indexedVm(): SearchViewModel {
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        return readySearch()
    }

    private fun TestScope.query(vm: SearchViewModel, text: String) {
        vm.onQueryChange(text)
        advanceTimeBy(400)
        advanceUntilIdle()
    }

    private fun TestScope.settle() {
        advanceTimeBy(400)
        advanceUntilIdle()
    }

    private fun SearchViewModel.headingTitles(): List<String> =
        state.value.groups.flatMap { it.headings }.map { it.title }.sorted()

    @Test
    fun `fresh view model starts with no scope`() = runTest {
        val vm = indexedVm()
        assertTrue(vm.state.value.scopes.isEmpty())
    }

    @Test
    fun `headings scope shows only heading rows whose title matches`() = runTest {
        val vm = indexedVm()
        vm.toggleScope(SearchScope.HEADINGS)
        query(vm, "ramen")

        val groups = vm.state.value.groups
        assertEquals(listOf("Book ramen table", "Ramen shops"), vm.headingTitles())
        assertTrue("no body snippets", groups.flatMap { it.rows }.all { it is SearchRow.Heading })
        assertTrue("no file rows", groups.none { it.hasFileRow })
        assertEquals(setOf("ramen-guide.org", "work.org"), groups.map { it.fileName }.toSet())
    }

    @Test
    fun `filenames scope shows only file rows`() = runTest {
        val vm = indexedVm()
        vm.toggleScope(SearchScope.FILENAMES)
        query(vm, "ramen")

        val group = vm.state.value.groups.single()
        assertEquals("ramen-guide.org", group.fileName)
        assertNotNull(group.nameMatch)
        assertTrue(group.rows.isEmpty())
        assertEquals(1, vm.state.value.resultCount)
    }

    @Test
    fun `both scopes return the union`() = runTest {
        val vm = indexedVm()
        vm.toggleScope(SearchScope.HEADINGS)
        vm.toggleScope(SearchScope.FILENAMES)
        query(vm, "ramen")

        val groups = vm.state.value.groups
        assertEquals("ramen-guide.org", groups.first().fileName)
        assertNotNull(groups.first().nameMatch)
        assertEquals(listOf("Book ramen table", "Ramen shops"), vm.headingTitles())
        assertTrue(groups.flatMap { it.rows }.all { it is SearchRow.Heading })
    }

    @Test
    fun `no scope matches the unscoped run`() = runTest {
        val vm = indexedVm()
        query(vm, "ramen")
        val unscoped = vm.state.value.groups
        // The full search still sees body, tag and name matches.
        assertEquals(setOf("ramen-guide.org", "work.org", "notes.org"), unscoped.map { it.fileName }.toSet())

        vm.toggleScope(SearchScope.HEADINGS)
        settle()
        vm.toggleScope(SearchScope.HEADINGS)
        settle()

        assertTrue(vm.state.value.scopes.isEmpty())
        assertEquals(unscoped, vm.state.value.groups)
    }

    @Test
    fun `facet-only query ignores scopes`() = runTest {
        val vm = indexedVm()
        query(vm, "i.TODO")
        val unscoped = vm.state.value.groups

        vm.toggleScope(SearchScope.HEADINGS)
        vm.toggleScope(SearchScope.FILENAMES)
        settle()

        assertEquals(listOf("Book ramen table"), vm.headingTitles())
        assertEquals(unscoped, vm.state.value.groups)
    }

    @Test
    fun `filenames scope honors notebook exclude`() = runTest {
        val vm = indexedVm()
        vm.toggleScope(SearchScope.FILENAMES)
        // Include, then exclude.
        vm.toggleNotebook("ramen-guide.org")
        vm.toggleNotebook("ramen-guide.org")
        query(vm, "ramen")

        assertTrue("ramen-guide.org" in vm.state.value.filters.excludedNotebooks)
        assertTrue(vm.state.value.groups.isEmpty())
        assertNull(vm.state.value.groups.firstOrNull()?.nameMatch)
    }

    private fun SearchViewModel.fileRows(): Set<String> =
        state.value.groups.filter { it.nameMatch != null }.map { it.fileName }.toSet()

    @Test
    fun `linked notes scope shows only node titles in the folder`() = runTest {
        val vm = indexedVm()
        vm.toggleScope(SearchScope.LINKED_NOTES)
        query(vm, "miso")

        val groups = vm.state.value.groups
        assertEquals(setOf("roam/miso-soup.org", "roam/broth.org"), groups.map { it.fileName }.toSet())
        val soup = groups.single { it.fileName == "roam/miso-soup.org" }
        assertNotNull(soup.nameMatch)
        assertTrue(soup.rows.isEmpty())
        val broth = groups.single { it.fileName == "roam/broth.org" }
        assertNull("broth's title doesn't match", broth.nameMatch)
        assertEquals(listOf("Miso glaze"), vm.headingTitles())
        assertTrue(groups.flatMap { it.rows }.all { it is SearchRow.Heading })
    }

    @Test
    fun `linked notes with headings is the union`() = runTest {
        val vm = indexedVm()
        vm.toggleScope(SearchScope.HEADINGS)
        vm.toggleScope(SearchScope.LINKED_NOTES)
        query(vm, "miso")

        assertEquals(listOf("Miso excluded", "Miso glaze", "Miso notes", "Miso outer"), vm.headingTitles())
        assertEquals(setOf("roam/miso-soup.org"), vm.fileRows())
        assertTrue(vm.state.value.groups.flatMap { it.rows }.all { it is SearchRow.Heading })
    }

    @Test
    fun `linked notes with filenames is the union`() = runTest {
        val vm = indexedVm()
        vm.toggleScope(SearchScope.FILENAMES)
        vm.toggleScope(SearchScope.LINKED_NOTES)
        query(vm, "miso")

        assertEquals(setOf("roam/miso-soup.org", "roam/miso-path.org", "outside/miso-out.org"), vm.fileRows())
        assertEquals(listOf("Miso glaze"), vm.headingTitles())
    }

    @Test
    fun `linked notes off drops the scope`() = runTest {
        val vm = indexedVm()
        query(vm, "miso")
        val unscoped = vm.state.value.groups
        assertTrue(vm.state.value.linkedNotesAvailable)

        vm.toggleScope(SearchScope.LINKED_NOTES)
        settle()
        assertEquals(setOf(SearchScope.LINKED_NOTES), vm.state.value.scopes)
        assertTrue(vm.state.value.groups != unscoped)

        linkedScope.value = LinkedNotesScope.Off
        settle()

        assertTrue(vm.state.value.scopes.isEmpty())
        assertFalse(vm.state.value.linkedNotesAvailable)
        assertEquals(unscoped, vm.state.value.groups)
    }

    @Test
    fun `linked notes with no folder drops the scope`() = runTest {
        val vm = indexedVm()
        query(vm, "miso")
        val unscoped = vm.state.value.groups
        vm.toggleScope(SearchScope.LINKED_NOTES)
        settle()

        linkedScope.value = LinkedNotesScope(LinkedNotesState.NoFolder, attach = null)
        settle()

        assertTrue(vm.state.value.scopes.isEmpty())
        assertFalse(vm.state.value.linkedNotesAvailable)
        assertEquals(unscoped, vm.state.value.groups)
    }

    @Test
    fun `toggling linked notes while inactive does nothing`() = runTest {
        linkedScope.value = LinkedNotesScope.Off
        val vm = indexedVm()
        vm.toggleScope(SearchScope.LINKED_NOTES)
        settle()

        assertTrue(vm.state.value.scopes.isEmpty())
        assertFalse(vm.state.value.linkedNotesAvailable)
    }

    @Test
    fun `folder change re-runs the search`() = runTest {
        val vm = indexedVm()
        vm.toggleScope(SearchScope.LINKED_NOTES)
        query(vm, "miso")
        assertEquals(listOf("Miso glaze"), vm.headingTitles())

        linkedScope.value = LinkedNotesScope(LinkedNotesState.Active("outside"), attach = null)
        settle()

        val group = vm.state.value.groups.single()
        assertEquals("outside/miso-out.org", group.fileName)
        assertNotNull(group.nameMatch)
        assertEquals(listOf("Miso outer"), vm.headingTitles())
    }
}
