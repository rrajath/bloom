package com.rrajath.grove.ui.vault

import com.rrajath.grove.settings.LinkedNotesSystem
import kotlinx.coroutines.test.advanceTimeBy
import com.rrajath.grove.ui.util.UiText
import com.rrajath.grove.R
import com.rrajath.grove.clock.ClockService
import com.rrajath.grove.testing.support.english
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.data.FavoritesRepository
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.org.OrgHeadline
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.org.OrgTimestamp
import com.rrajath.grove.org.runningClock
import com.rrajath.grove.settings.SettingsRepository
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.OrgFixtures
import com.rrajath.grove.testing.TestClockService
import com.rrajath.grove.ui.clock.ClockDialog
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.testing.TestVaultSeeder
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.ui.editor.filterLinkSearch
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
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
import java.time.LocalDateTime
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * Layer-1 integration coverage for [DocumentViewModel]: load/error, org-link
 * resolution across every target form, the structural outline mutations
 * (move / promote / demote / delete) and their single-step undo, note creation,
 * the metadata edits (state / priority / tags / planning / logbook), the
 * heading-less-intro promote, favorites (with the `:ID:` it forces), the
 * open-editor pending-buffer splice, and cross-file refile.
 *
 * The 27 link forms also have Maestro end-to-end coverage (flow 05); this pins
 * the resolution at the VM level against the Room index + vault.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class DocumentViewModelIntegrationTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val app = ApplicationProvider.getApplicationContext<GroveApplication>()

    private val introFile = """
        #+TITLE: Intro fixture

        Heading-less prose that lives before any heading.

        * TODO A real heading
        Body of the heading.
    """.trimIndent() + "\n"

    private val store = FakeFileStore(OrgFixtures.all + mapOf("intro.org" to introFile))
    private val vault = Vault(store, parseDispatcher = mainDispatcherRule.dispatcher)
    private val vaultFlow = MutableStateFlow<Vault?>(vault)
    private val keywords = MutableStateFlow(OrgKeywords.DEFAULT)
    private val sync = FakeSyncTrigger()
    private val db: GroveDatabase =
        InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)
    private val repoScope = CoroutineScope(mainDispatcherRule.dispatcher)
    private val settingsStore = IsolatedPreferencesDataStore()
    private val settingsRepository = SettingsRepository(app, repoScope, settingsStore.store)
    private val favoritesRepository = FavoritesRepository(app)

    private val clockService = TestClockService.create(vaultFlow, db, store, settingsRepository, repoScope)
    private val fileIndexed = MutableSharedFlow<String>(extraBufferCapacity = 8)

    private val liveVms = mutableListOf<DocumentViewModel>()

    /**
     * The real [SettingsRepository] reads its DataStore on a real IO thread that
     * `advanceUntilIdle()` doesn't wait for, so a VM built before the first read lands
     * can sit on empty state on a slow runner. Awaiting the first value primes the
     * shared replay cache, which the VM then reads through the test scheduler.
     */
    private suspend fun documentVm(clocks: ClockService = clockService): DocumentViewModel {
        settingsRepository.settings.first()
        return DocumentViewModel(
            vaultFlow = vaultFlow,
            keywordsFlow = keywords,
            sync = sync,
            database = db,
            settingsRepository = settingsRepository,
            favoritesRepository = favoritesRepository,
            dispatchers = mainDispatcherRule.appDispatchers,
            app = app,
            clockService = clocks,
            fileIndexed = fileIndexed,
        ).also { liveVms += it }
    }

    @After
    fun tearDown() {
        liveVms.forEach { it.viewModelScope.cancel() }
        repoScope.cancel()
        db.close()
        settingsStore.close()
    }

    // --- helpers -----------------------------------------------------------

    private fun loadedDoc(vm: DocumentViewModel): OrgDocument =
        (vm.state.value as DocumentUiState.Loaded).document

    private fun headline(vm: DocumentViewModel, titlePrefix: String): OrgHeadline =
        loadedDoc(vm).headlines.first { it.title.startsWith(titlePrefix) }

    private suspend fun TestScope.loaded(fileName: String): DocumentViewModel {
        // Edits like setState await `settings.first()`; documentVm() primes the replay
        // cache so that read is immediate instead of racing DataStore's IO thread.
        val vm = documentVm()
        vm.load(fileName)
        advanceUntilIdle()
        return vm
    }

    /** Record every resolved link so a test can assert what navigation fired. */
    private class LinkSpy {
        val notes = mutableListOf<NoteRef>()
        val outlines = mutableListOf<String>()
    }

    private fun DocumentViewModel.follow(rawTarget: String, currentFile: String, spy: LinkSpy) =
        openOrgLink(rawTarget, currentFile, onOpenNote = { spy.notes += it }, onOpenOutline = { spy.outlines += it })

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

    // --- load ------------------------------------------------------------

    @Test
    fun `load with no vault configured surfaces an error`() = runTest {
        vaultFlow.value = null
        val vm = documentVm()
        vm.load("inbox.org")
        advanceUntilIdle()

        assertTrue(vm.state.value is DocumentUiState.Error)
    }

    @Test
    fun `load of an unknown file surfaces a not-found error`() = runTest {
        val vm = loaded("does-not-exist.org")
        val state = vm.state.value as DocumentUiState.Error
        assertTrue(state.message.english().contains("does-not-exist.org"))
    }

    @Test
    fun `load parses the file into the Loaded state`() = runTest {
        val vm = loaded("projects.org")
        val state = vm.state.value as DocumentUiState.Loaded
        assertEquals("projects.org", state.fileName)
        assertTrue(state.document.headlines.any { it.title == "Ship v2 release" })
    }

    // --- org link resolution -------------------------------------------

    @Test
    fun `star and fuzzy heading links in the same file resolve to that heading`() = runTest {
        val vm = loaded("links-hub.org")
        val spy = LinkSpy()

        vm.follow("*Hub Target Star", "links-hub.org", spy)
        vm.follow("Hub Target Star", "links-hub.org", spy)
        advanceUntilIdle()

        assertEquals(2, spy.notes.size)
        assertTrue(spy.notes.all { it.fileName == "links-hub.org" })
    }

    @Test
    fun `custom-id and heading-id links in the same file resolve to that heading`() = runTest {
        val vm = loaded("links-hub.org")
        val spy = LinkSpy()

        vm.follow("#hub-custom", "links-hub.org", spy)
        vm.follow("id:hub-heading-0000000000", "links-hub.org", spy)
        advanceUntilIdle()

        assertEquals(2, spy.notes.size)
    }

    @Test
    fun `a file-level id link opens that file's outline`() = runTest {
        val vm = loaded("links-hub.org")
        val spy = LinkSpy()

        vm.follow("id:hub-file-0000000000", "links-hub.org", spy)
        advanceUntilIdle()

        assertEquals(listOf("links-hub.org"), spy.outlines)
    }

    @Test
    fun `a cross-file heading-id link resolves through the index`() = runTest {
        TestVaultSeeder.index(db, store)
        val vm = loaded("links-hub.org")
        val spy = LinkSpy()

        vm.follow("id:far-heading-0000000000", "links-hub.org", spy)
        advanceUntilIdle()

        assertEquals(1, spy.notes.size)
        assertEquals("links-far.org", spy.notes.single().fileName)
    }

    @Test
    fun `a bare cross-file link opens the other file's outline`() = runTest {
        TestVaultSeeder.index(db, store)
        val vm = loaded("links-hub.org")
        val spy = LinkSpy()

        vm.follow("file:links-far.org", "links-hub.org", spy)
        vm.follow("links-far.org", "links-hub.org", spy)
        advanceUntilIdle()

        assertEquals(listOf("links-far.org", "links-far.org"), spy.outlines)
    }

    @Test
    fun `a file link with a heading search resolves to that heading`() = runTest {
        TestVaultSeeder.index(db, store)
        val vm = loaded("links-hub.org")
        val spy = LinkSpy()

        vm.follow("file:links-far.org::*Far Heading", "links-hub.org", spy)
        advanceUntilIdle()

        assertEquals("links-far.org", spy.notes.single().fileName)
    }

    @Test
    fun `a file link whose heading is gone falls back to the file outline`() = runTest {
        TestVaultSeeder.index(db, store)
        val vm = loaded("links-hub.org")
        val spy = LinkSpy()

        vm.follow("file:links-far.org::*No Such Heading", "links-hub.org", spy)
        advanceUntilIdle()

        assertEquals(listOf("links-far.org"), spy.outlines)
        assertTrue(spy.notes.isEmpty())
    }

    private val denoteFile = "journal/2024/20240101T120000--trip-plan__travel.org"

    private suspend fun seedDenoteNote() {
        store.write(
            denoteFile,
            """
                #+title: Trip plan
                #+identifier: 20240101T120000

                * Day one
                * Day two
                :PROPERTIES:
                :CUSTOM_ID: day-two
                :END:
            """.trimIndent() + "\n",
        )
        TestVaultSeeder.index(db, store)
    }

    @Test
    fun `a denote link opens the note with that identifier from another folder`() = runTest {
        seedDenoteNote()
        val vm = loaded("links-hub.org")
        val spy = LinkSpy()

        vm.follow("denote:20240101T120000", "links-hub.org", spy)
        advanceUntilIdle()

        assertEquals(listOf(denoteFile), spy.outlines)
    }

    @Test
    fun `a denote link with a heading or custom-id search resolves to that heading`() = runTest {
        seedDenoteNote()
        val vm = loaded("links-hub.org")
        val spy = LinkSpy()

        vm.follow("denote:20240101T120000::*Day one", "links-hub.org", spy)
        vm.follow("denote:20240101T120000::#day-two", "links-hub.org", spy)
        advanceUntilIdle()

        assertEquals(listOf(denoteFile, denoteFile), spy.notes.map { it.fileName })
        assertEquals(listOf(3, 4), spy.notes.map { it.lineIndex })
    }

    @Test
    fun `an unknown denote identifier shows a toast and navigates nowhere`() = runTest {
        seedDenoteNote()
        val vm = loaded("links-hub.org")
        val spy = LinkSpy()
        val toasts = mutableListOf<OutlineToast?>()
        backgroundScope.launch { vm.toast.toList(toasts) }

        vm.follow("denote:19990101T000000", "links-hub.org", spy)
        advanceUntilIdle()

        assertTrue(spy.notes.isEmpty() && spy.outlines.isEmpty())
        assertTrue(toasts.any { it?.message?.english()?.contains("denote:19990101T000000") == true })
    }

    @Test
    fun `an external link is handed to the OS`() = runTest {
        val vm = loaded("links-hub.org")
        val spy = LinkSpy()

        vm.follow("https://example.com/grove", "links-hub.org", spy)
        advanceUntilIdle()

        val started = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull(started)
        assertEquals("https://example.com/grove", started.dataString)
        assertTrue(spy.notes.isEmpty() && spy.outlines.isEmpty())
    }

    @Test
    fun `an unresolved link shows a toast and navigates nowhere`() = runTest {
        val vm = loaded("links-hub.org")
        val spy = LinkSpy()
        val toasts = mutableListOf<OutlineToast?>()
        backgroundScope.launch { vm.toast.toList(toasts) }

        vm.follow("id:nonexistent-0000000000", "links-hub.org", spy)
        advanceUntilIdle()

        assertTrue(spy.notes.isEmpty() && spy.outlines.isEmpty())
        assertTrue(toasts.any { it?.message?.english()?.contains("Couldn't find") == true })
    }

    // --- structural outline edits + undo -------------------------------

    @Test
    fun `moveDown reorders the subtree and persists it`() = runTest {
        val vm = loaded("projects.org")
        val ship = headline(vm, "Ship v2 release")

        vm.moveDown(ship)
        advanceUntilIdle()

        val text = store.read("projects.org")
        assertTrue("Backlog should now precede Ship v2", text.indexOf("Backlog") < text.indexOf("Ship v2 release"))
        assertTrue(sync.reindexCalls.isNotEmpty())
    }

    @Test
    fun `an edit built on a document the disk has moved past is dropped and the disk shown`() = runTest {
        val vm = loaded("projects.org")
        val ship = headline(vm, "Ship v2 release")
        // A write the screen hasn't reloaded yet (a clock or widget action).
        val external = store.read("projects.org") + "\n* Written elsewhere\n"
        store.write("projects.org", external)

        vm.moveDown(ship)
        advanceUntilIdle()

        assertEquals(external, store.read("projects.org"))
        assertEquals(external, loadedDoc(vm).text)
    }

    @Test
    fun `moveUp at the top of the file is blocked and writes nothing`() = runTest {
        val vm = loaded("projects.org")
        val before = store.read("projects.org")
        val toasts = mutableListOf<OutlineToast?>()
        backgroundScope.launch { vm.toast.toList(toasts) }

        vm.moveUp(headline(vm, "Ship v2 release"))
        advanceUntilIdle()

        assertEquals(before, store.read("projects.org"))
        assertTrue(toasts.any { it?.message?.english() == "Can't move further" })
    }

    @Test
    fun `promote of a top-level heading is blocked`() = runTest {
        val vm = loaded("projects.org")
        val before = store.read("projects.org")
        val toasts = mutableListOf<OutlineToast?>()
        backgroundScope.launch { vm.toast.toList(toasts) }

        vm.promote(headline(vm, "Ship v2 release"))
        advanceUntilIdle()

        assertEquals(before, store.read("projects.org"))
        assertTrue(toasts.any { it?.message?.english() == "Already top level" })
    }

    @Test
    fun `demote then promote round-trips a heading's level`() = runTest {
        val vm = loaded("projects.org")

        vm.demote(headline(vm, "Backlog"))
        advanceUntilIdle()
        assertEquals(2, OrgParser.parse(store.read("projects.org")).headlines.first { it.title == "Backlog" }.level)

        vm.promote(headline(vm, "Backlog"))
        advanceUntilIdle()
        assertEquals(1, OrgParser.parse(store.read("projects.org")).headlines.first { it.title == "Backlog" }.level)
    }

    @Test
    fun `bulk promote acts on every selected heading, keeps them selected, and undoes in one step`() = runTest {
        val vm = loaded("projects.org")
        val before = store.read("projects.org")
        val tag = headline(vm, "Tag the release")
        val store2 = headline(vm, "Write the store listing")

        vm.startSelection(tag.lineIndex)
        vm.toggleSelected(store2.lineIndex)
        vm.promote(vm.selectedLines.value)
        advanceUntilIdle()

        val after = OrgParser.parse(store.read("projects.org"))
        assertEquals(1, after.headlines.first { it.title == "Tag the release" }.level)
        assertEquals(1, after.headlines.first { it.title == "Write the store listing" }.level)
        assertEquals(
            setOf(headline(vm, "Tag the release").lineIndex, headline(vm, "Write the store listing").lineIndex),
            vm.selectedLines.value,
        )

        vm.undo()
        advanceUntilIdle()
        assertEquals(before, store.read("projects.org"))
        assertTrue(vm.selectedLines.value.isEmpty())
    }

    @Test
    fun `a move publishes a line remap that carries collapsed headings to their new lines`() = runTest {
        val vm = loaded("projects.org")
        val titles = listOf("Ship v2 release", "Backlog", "Dark mode polish")
        val collapsedBefore = titles.map { headline(vm, it).lineIndex }

        vm.moveDown(setOf(headline(vm, "Ship v2 release").lineIndex))
        advanceUntilIdle()

        val remap = (vm.state.value as DocumentUiState.Loaded).lineRemap
        assertNotNull(remap)
        assertEquals(titles.map { headline(vm, it).lineIndex }, collapsedBefore.map { remap!!(it) })
    }

    @Test
    fun `two quick moves on a selection both land, each building on the last`() = runTest {
        val vm = loaded("projects.org")
        vm.startSelection(headline(vm, "Write the store listing").lineIndex)

        // The second tap arrives before the first move has published.
        vm.moveUp(vm.selectedLines.value)
        vm.moveUp(vm.selectedLines.value)
        advanceUntilIdle()

        val children = OrgParser.parse(store.read("projects.org")).headlines
            .filter { it.level == 2 }.map { it.title }.take(3)
        assertEquals(listOf("Write the store listing", "Cut the changelog", "Tag the release"), children)
        assertEquals(setOf(headline(vm, "Write the store listing").lineIndex), vm.selectedLines.value)
    }

    @Test
    fun `two quick bulk edits both land, and undo restores the state between them`() = runTest {
        val vm = loaded("projects.org")
        val lines = setOf(headline(vm, "Ship v2 release").lineIndex, headline(vm, "Backlog").lineIndex)
        vm.startSelection(lines.first())
        vm.toggleSelected(lines.last())

        // The second command arrives before the first has published.
        vm.addNoteEach(vm.selectedLines.value, "logged-before-priority")
        vm.setPriorityEach(vm.selectedLines.value, 'A')
        advanceUntilIdle()

        val after = store.read("projects.org")
        listOf("Ship v2 release", "Backlog").forEach { title ->
            assertEquals('A', OrgParser.parse(after).headlines.first { it.title == title }.priority)
        }
        assertEquals(2, Regex("logged-before-priority").findAll(after).count())

        vm.undo()
        advanceUntilIdle()
        val undone = store.read("projects.org")
        assertNull(OrgParser.parse(undone).headlines.first { it.title == "Backlog" }.priority)
        assertEquals(2, Regex("logged-before-priority").findAll(undone).count())
    }

    @Test
    fun `a state change and a checklist tap on the same note in quick succession both land`() = runTest {
        store.write("projects.org", "* TODO Groceries\n- [ ] milk\n- [ ] eggs\n* TODO Other\n")
        val vm = loaded("projects.org")

        vm.setState(headline(vm, "Groceries"), "DONE")
        vm.toggleChecklistDone(2)
        vm.toggleChecklistDone(1)
        advanceUntilIdle()

        val after = store.read("projects.org")
        assertEquals("DONE", OrgParser.parse(after).headlines.first { it.title == "Groceries" }.keyword)
        assertTrue(after, after.contains("- [X] milk\n- [X] eggs"))
    }

    @Test
    fun `an edit queued behind a reload with other text is dropped, not applied to the wrong heading`() = runTest {
        val vm = loaded("projects.org")
        val toasts = mutableListOf<OutlineToast?>()
        backgroundScope.launch { vm.toast.toList(toasts) }
        val backlog = headline(vm, "Backlog")

        // A sync lands between the tap and its turn.
        store.write("projects.org", "* Synced in\n" + store.read("projects.org"))
        vm.load("projects.org")
        vm.setPriority(backlog, 'A')
        advanceUntilIdle()

        val after = OrgParser.parse(store.read("projects.org"))
        assertTrue(after.headlines.none { it.priority == 'A' })
        assertTrue(toasts.any { it?.message?.english()?.startsWith("The file changed") == true })
    }

    @Test
    fun `a reload with changed text clears the selection and says why`() = runTest {
        val vm = loaded("projects.org")
        val toasts = mutableListOf<OutlineToast?>()
        backgroundScope.launch { vm.toast.toList(toasts) }
        vm.startSelection(headline(vm, "Tag the release").lineIndex)

        // Same text: the selection survives a reload.
        vm.load("projects.org")
        advanceUntilIdle()
        assertFalse(vm.selectedLines.value.isEmpty())

        // A sync adds a heading at the top, shifting every line.
        store.write("projects.org", "* Synced in\n" + store.read("projects.org"))
        vm.load("projects.org")
        advanceUntilIdle()

        assertTrue(vm.selectedLines.value.isEmpty())
        assertTrue(toasts.any { it?.message?.english()?.startsWith("Selection cleared") == true })
    }

    @Test
    fun `bulk metadata edits every selected heading and undoes in one step`() = runTest {
        val vm = loaded("projects.org")
        val before = store.read("projects.org")
        val lines = setOf(headline(vm, "Ship v2 release").lineIndex, headline(vm, "Backlog").lineIndex)
        vm.startSelection(lines.first())
        vm.toggleSelected(lines.last())

        vm.setStateEach(lines, "DONE")
        advanceUntilIdle()
        vm.setPriorityEach(vm.selectedLines.value, 'A')
        advanceUntilIdle()

        val after = OrgParser.parse(store.read("projects.org"))
        listOf("Ship v2 release", "Backlog").forEach { title ->
            val h = after.headlines.first { it.title == title }
            assertEquals("DONE", h.keyword)
            assertEquals('A', h.priority)
        }
        assertEquals("TODO", after.headlines.first { it.title == "Tag the release" }.keyword)
        // The CLOSED lines shifted Backlog down; the selection followed it.
        assertEquals(
            setOf(headline(vm, "Ship v2 release").lineIndex, headline(vm, "Backlog").lineIndex),
            vm.selectedLines.value,
        )

        vm.undo()
        advanceUntilIdle()
        assertEquals("DONE", OrgParser.parse(store.read("projects.org")).headlines.first { it.title == "Backlog" }.keyword)
        assertTrue(before != store.read("projects.org"))
    }

    @Test
    fun `deleteNote removes the subtree and undo restores the file`() = runTest {
        val vm = loaded("projects.org")
        val before = store.read("projects.org")

        vm.deleteNote(headline(vm, "Backlog"))
        advanceUntilIdle()
        val afterDelete = store.read("projects.org")
        assertFalse(afterDelete.contains("Backlog"))
        assertFalse("a child of the deleted subtree", afterDelete.contains("Dark mode polish"))

        vm.undo()
        advanceUntilIdle()

        assertEquals(before, store.read("projects.org"))
        assertTrue(sync.reindexCalls.any { it.reason == "undo" })
    }

    // --- note creation ------------------------------------------------

    @Test
    fun `newChild inserts a blank child and reports its line`() = runTest {
        val vm = loaded("projects.org")
        var createdLine: Int? = null

        vm.newChild(headline(vm, "Backlog")) { createdLine = it }
        advanceUntilIdle()

        assertNotNull(createdLine)
        val doc = OrgParser.parse(store.read("projects.org"))
        val child = doc.headlines.first { it.lineIndex == createdLine }
        assertEquals(2, child.level)
        assertTrue(sync.reindexCalls.any { it.reason == "note added" })
    }

    @Test
    fun `newTopLevelNote appends a level-1 heading to the file`() = runTest {
        val vm = loaded("projects.org")
        val countBefore = loadedDoc(vm).headlines.count { it.level == 1 }
        var createdLine: Int? = null

        vm.newTopLevelNote { createdLine = it }
        advanceUntilIdle()

        assertNotNull(createdLine)
        val doc = OrgParser.parse(store.read("projects.org"))
        assertEquals(countBefore + 1, doc.headlines.count { it.level == 1 })
    }

    // --- metadata edits ---------------------------------------------

    @Test
    fun `setState to a done keyword writes it to the file`() = runTest {
        val vm = loaded("projects.org")

        vm.setState(headline(vm, "Ship v2 release"), "DONE")
        advanceUntilIdle()

        assertTrue(store.read("projects.org").contains("DONE Ship v2 release"))
        assertTrue(sync.reindexCalls.isNotEmpty())
    }

    @Test
    fun `setState done on a recurring task publishes which repeating dates advanced`() = runTest {
        store.write(
            "recurring.org",
            "* TODO Water plants\nSCHEDULED: <2026-10-01 Thu +1w> DEADLINE: <2026-10-02 Fri>\n",
        )
        val vm = loaded("recurring.org")
        val h = headline(vm, "Water plants")

        vm.setState(h, "DONE")
        advanceUntilIdle()

        val advance = requireNotNull(vm.repeatAdvanced.value)
        assertEquals(h.lineIndex, advance.lineIndex)
        assertTrue(advance.planning.scheduled)
        assertFalse(advance.planning.deadline)

        vm.clearRepeatAdvanced(advance.id)
        assertNull(vm.repeatAdvanced.value)
    }

    @Test
    fun `setState done on a plain task publishes no repeat advance`() = runTest {
        val vm = loaded("projects.org")

        vm.setState(headline(vm, "Ship v2 release"), "DONE")
        advanceUntilIdle()

        assertNull(vm.repeatAdvanced.value)
    }

    @Test
    fun `setPriority writes a priority cookie to the heading`() = runTest {
        val vm = loaded("projects.org")

        vm.setPriority(headline(vm, "Ship v2 release"), 'A')
        advanceUntilIdle()

        assertTrue(store.read("projects.org").contains("[#A]"))
    }

    @Test
    fun `setTags rewrites the heading's tag list`() = runTest {
        val vm = loaded("projects.org")

        vm.setTags(headline(vm, "Ship v2 release"), listOf("release", "urgent"))
        advanceUntilIdle()

        assertTrue(store.read("projects.org").lineSequence().first { it.contains("Ship v2 release") }
            .contains(":release:urgent:"))
    }

    @Test
    fun `setPlanningDates writes the SCHEDULED stamp`() = runTest {
        val vm = loaded("projects.org")
        val when_ = LocalDate.now().plusDays(2)

        vm.setPlanningDates(headline(vm, "Backlog"), OrgTimestamp(when_), null, emptyList())
        advanceUntilIdle()

        assertTrue(store.read("projects.org").contains("SCHEDULED: <$when_"))
    }

    @Test
    fun `setPlanningDates writes a dedicated active-timestamp line`() = runTest {
        val vm = loaded("projects.org")
        val event = LocalDate.now().plusDays(5)

        vm.setPlanningDates(
            headline(vm, "Backlog"),
            scheduled = null,
            deadline = null,
            active = listOf(OrgTimestamp(event)),
        )
        advanceUntilIdle()

        val text = store.read("projects.org")
        val backlog = com.rrajath.grove.org.OrgParser.parse(text).headlines.first { it.title == "Backlog" }
        assertEquals(listOf(event), backlog.dedicatedActiveTimestamps.map { it.date })

        // Clearing it removes the line again.
        vm.setPlanningDates(headline(vm, "Backlog"), null, null, emptyList())
        advanceUntilIdle()
        assertFalse(store.read("projects.org").contains("<$event"))
    }

    @Test
    fun `addNote appends a timestamped entry to the heading's logbook`() = runTest {
        val vm = loaded("projects.org")

        vm.addNote(headline(vm, "Ship v2 release"), "Waiting on legal sign-off")
        advanceUntilIdle()

        val text = store.read("projects.org")
        assertTrue(text.contains(":LOGBOOK:"))
        assertTrue(text.contains("Waiting on legal sign-off"))
    }

    // --- heading-less intro --------------------------------------------

    @Test
    fun `withIntroHeading wraps the intro prose in a new heading and publishes its line`() = runTest {
        val vm = loaded("intro.org")

        vm.withIntroHeading(describe = "") { doc, h -> com.rrajath.grove.org.OrgMutations.setPriority(doc, h, 'B') }
        advanceUntilIdle()

        assertNotNull(vm.introPromotedLine.value)
        val text = store.read("intro.org")
        assertTrue("a heading was added with the mutation applied", text.contains("[#B]"))
        val headingLine = text.lineSequence().indexOfFirst { it.startsWith("* ") }
        val proseLine = text.lineSequence().indexOfFirst { it.contains("Heading-less prose that lives before any heading.") }
        assertTrue("the prose is now under the new heading", headingLine in 0 until proseLine)
        assertTrue(sync.reindexCalls.any { it.reason == "intro promoted to heading" })
    }

    // --- favorites (and the ID they force) ----------------------------

    @Test
    fun `ensureStableId writes an ID onto a heading that has none`() = runTest {
        val vm = loaded("projects.org")
        var resolved: String? = null

        vm.ensureStableId(headline(vm, "Backlog")) { resolved = it }
        advanceUntilIdle()

        assertNotNull(resolved)
        val text = store.read("projects.org")
        assertTrue(text.contains(":ID: $resolved"))
        assertFalse(text.contains(":CUSTOM_ID:"))
    }

    @Test
    fun `toggleFavorite adds the heading to favorites with a stable id`() = runTest {
        val vm = loaded("projects.org")

        vm.toggleFavorite(headline(vm, "Backlog"))
        settleUntil { favoritesRepository.favorites.first().any { it.title == "Backlog" } }

        val fav = favoritesRepository.favorites.first().first { it.title == "Backlog" }
        assertEquals("projects.org", fav.fileName)
        assertNotNull("favorite should carry the ID it forced", fav.customId)
    }

    @Test
    fun `toggleIntroFavorite favorites the heading-less intro without adding a heading`() = runTest {
        val vm = loaded("intro.org")
        val before = store.read("intro.org")

        vm.toggleIntroFavorite()
        settleUntil { favoritesRepository.favorites.first().any { it.fileName == "intro.org" } }

        assertEquals("the file must be untouched", before, store.read("intro.org"))
        val fav = favoritesRepository.favorites.first().first { it.fileName == "intro.org" }
        assertEquals(com.rrajath.grove.org.INTRO_LINE_INDEX, fav.lineIndex)
    }

    // --- open-editor pending-buffer splice --------------------------

    @Test
    fun `a read-mode edit folds into the open editor's buffer instead of hitting disk`() = runTest {
        val vm = loaded("projects.org")
        val ship = headline(vm, "Ship v2 release")
        val subtree = com.rrajath.grove.org.OrgMutations.subtreeText(loadedDoc(vm), ship)
        val diskBefore = store.read("projects.org")

        var folded: String? = null
        vm.setPendingEdit(
            PendingEdit("projects.org", ship.lineIndex, subtree),
            onBufferChanged = { folded = it },
        )

        vm.setPriority(ship, 'C')
        advanceUntilIdle()

        assertEquals("disk must be untouched while the editor holds the subtree", diskBefore, store.read("projects.org"))
        assertNotNull(folded)
        assertTrue(folded!!.contains("[#C]"))
        assertTrue("no sync for a buffered edit", sync.syncRequests.isEmpty())
    }

    @Test
    fun `a whole-file pending buffer is rendered by load and absorbs read-mode edits`() = runTest {
        val diskBefore = store.read("projects.org")
        val buffer = "* TODO Unsaved daily entry\n- [ ] pick up milk\n"
        val vm = documentVm()
        var folded: String? = null
        vm.setPendingEdit(
            PendingEdit("projects.org", 0, buffer, wholeFile = true),
            onBufferChanged = { folded = it },
        )
        vm.load("projects.org")
        advanceUntilIdle()

        assertEquals("Unsaved daily entry", loadedDoc(vm).headlines.single().title)

        vm.toggleChecklistDone(1)
        advanceUntilIdle()

        assertEquals("disk must be untouched while the editor holds the file", diskBefore, store.read("projects.org"))
        assertNotNull(folded)
        assertTrue(folded!!.contains("- [X] pick up milk"))
        assertTrue("no sync for a buffered edit", sync.syncRequests.isEmpty())
    }

    // --- linked references: gated on Linked Notes ------------------

    /**
     * The loader gates on a real-DataStore settings read (a real IO thread,
     * invisible to [advanceUntilIdle]), so a test expecting a non-empty result
     * passes [awaitNonEmpty] to poll for it instead of reading once.
     */
    private suspend fun TestScope.linkedRefsForShipRelease(awaitNonEmpty: Boolean = false): LinkedReferencesResult {
        store.write("mentions.org", "* Weekly notes\nTalked about Ship v2 release today.\n")
        TestVaultSeeder.index(db, store)
        val vm = loaded("projects.org")
        val ship = headline(vm, "Ship v2 release")
        vm.loadLinkedReferences("projects.org", ship.lineIndex, ship.id, ship.title)
        if (awaitNonEmpty) settleUntil { vm.linkedReferences.value != LinkedReferencesResult.EMPTY }
        advanceUntilIdle()
        return vm.linkedReferences.value
    }

    @Test
    fun `linked references are not computed while Linked Notes are off`() = runTest {
        settingsRepository.setLinkedNotesSystem(LinkedNotesSystem.OFF)
        settingsRepository.setLinkedNotesShowBacklinks(true)
        assertEquals(LinkedReferencesResult.EMPTY, linkedRefsForShipRelease())
    }

    @Test
    fun `linked references are not computed while the backlinks toggle is off`() = runTest {
        settingsRepository.setLinkedNotesSystem(LinkedNotesSystem.ORG_ROAM)
        settingsRepository.setOrgRoamFolder("")
        settingsRepository.setLinkedNotesShowBacklinks(false)
        assertEquals(LinkedReferencesResult.EMPTY, linkedRefsForShipRelease())
    }

    @Test
    fun `linked references are computed when Linked Notes and backlinks are on`() = runTest {
        settingsRepository.setLinkedNotesSystem(LinkedNotesSystem.ORG_ROAM)
        settingsRepository.setOrgRoamFolder("")
        settingsRepository.setLinkedNotesShowBacklinks(true)
        val result = linkedRefsForShipRelease(awaitNonEmpty = true)
        assertTrue(result.unlinkedCount > 0)
        // Crumbs come from the hit files' own outlines.
        assertEquals("Weekly notes", result.unlinked.first { it.fileName == "mentions.org" }.crumb)
    }

    /**
     * Found on the 2k Roam vault: a link inserted into a heading title
     * (`* Research boundary [[id:…][Probe Hub Small]]`) never counted, because
     * Backlinks only searched and parsed note bodies. org-roam counts it.
     */
    @Test
    fun `links and mentions in another heading's title count as backlinks`() = runTest {
        settingsRepository.setLinkedNotesSystem(LinkedNotesSystem.ORG_ROAM)
        settingsRepository.setOrgRoamFolder("")
        settingsRepository.setLinkedNotesShowBacklinks(true)
        val hubId = "950cde69-1f0e-4c4b-9a4e-2b1d6c7e8f90"
        store.write("hub.org", "* Probe Hub\n:PROPERTIES:\n:ID: $hubId\n:END:\nThe hub.\n")
        store.write("body-link.org", "* Day log\nRead [[id:$hubId][Probe Hub]] today.\n")
        store.write("title-link.org", "* Research boundary [[id:$hubId][Probe Hub]]\nNo link in the body.\n")
        store.write("title-mention.org", "* Why Probe Hub matters\nNothing here.\n")
        TestVaultSeeder.index(db, store)
        val vm = loaded("hub.org")
        val hub = headline(vm, "Probe Hub")
        vm.loadLinkedReferences("hub.org", hub.lineIndex, hub.id, hub.title)
        settleUntil { vm.linkedReferences.value != LinkedReferencesResult.EMPTY }
        advanceUntilIdle()

        val result = vm.linkedReferences.value
        assertEquals(listOf("body-link.org", "title-link.org"), result.linkedByFile.map { it.fileName })
        assertEquals(listOf("title-mention.org"), result.unlinked.map { it.fileName })
        // The title hit's crumb shows the heading as text, not the raw link.
        assertEquals(
            "Research boundary Probe Hub",
            result.linkedByFile.single { it.fileName == "title-link.org" }.hits.single().crumb,
        )
    }

    /**
     * The Backlinks load over the real index, with a linked notes folder: links from
     * outside it form the "Outside" group, mentions outside it and anything under
     * `ROAM_EXCLUDE` (read back from the index's column) are left out.
     */
    @Test
    fun `backlinks split links by the linked notes folder and drop excluded and outside mentions`() = runTest {
        settingsRepository.setLinkedNotesSystem(LinkedNotesSystem.ORG_ROAM)
        settingsRepository.setOrgRoamFolder("org-roam")
        settingsRepository.setLinkedNotesShowBacklinks(true)
        store.write("org-roam/idea.org", ":PROPERTIES:\n:ID: idea-id\n:END:\n#+title: Idea\n\nBody.\n")
        store.write("org-roam/near.org", "* Near\nSee [[id:idea-id][Idea]].\n* Mentions\nIdea came up.\n")
        store.write(
            "org-roam/journal.org",
            "* Private\n:PROPERTIES:\n:ROAM_EXCLUDE: t\n:END:\nSee [[id:idea-id][Idea]] and Idea.\n",
        )
        store.write("inbox.org", "* Inbox\nSee [[id:idea-id][Idea]].\n* Later\nIdea again.\n")
        TestVaultSeeder.index(db, store)
        val vm = loaded("org-roam/idea.org")
        vm.loadLinkedReferences("org-roam/idea.org", -1, "idea-id", "Idea")
        settleUntil { vm.linkedReferences.value != LinkedReferencesResult.EMPTY }
        advanceUntilIdle()

        val result = vm.linkedReferences.value
        assertEquals(listOf("org-roam/near.org"), result.linkedByFile.map { it.fileName })
        assertEquals(listOf("inbox.org"), result.outsideLinked.map { it.fileName })
        assertEquals("org-roam", result.folder)
        assertEquals(2, result.linkedCount)
        assertEquals(listOf("org-roam/near.org" to "Mentions"), result.unlinked.map { it.fileName to it.crumb })
        assertEquals("Inbox", result.outsideLinked.single().hits.single().crumb)
    }

    /**
     * `id:` links resolve vault-wide: from a roam note, a link to a heading or a
     * file outside the linked notes folder opens it, with Linked Notes Off and with
     * it on and scoped to `org-roam/`.
     */
    @Test
    fun `id links from a roam note reach targets outside the folder whether Linked Notes is off or on`() = runTest {
        store.write(
            "org-roam/idea.org",
            ":PROPERTIES:\n:ID: idea-id\n:END:\n#+title: Idea\n\nSee [[id:ship-id][Ship]] and [[id:shop-id][Shopping]].\n",
        )
        store.write("work.org", "* Plans\n** Ship plan\n:PROPERTIES:\n:ID: ship-id\n:END:\nDetails.\n")
        store.write("shopping.org", ":PROPERTIES:\n:ID: shop-id\n:END:\n#+title: Shopping\n\n* Milk\n")
        TestVaultSeeder.index(db, store)

        for (system in listOf(LinkedNotesSystem.OFF, LinkedNotesSystem.ORG_ROAM)) {
            settingsRepository.setLinkedNotesSystem(system)
            settingsRepository.setOrgRoamFolder("org-roam")
            val vm = loaded("org-roam/idea.org")
            val spy = LinkSpy()

            vm.follow("id:ship-id", "org-roam/idea.org", spy)
            vm.follow("id:shop-id", "org-roam/idea.org", spy)
            advanceUntilIdle()

            assertEquals("$system: heading", listOf("work.org" to 1), spy.notes.map { it.fileName to it.lineIndex })
            assertEquals("$system: file-level id", listOf("shopping.org"), spy.outlines)
        }
    }

    // --- refile ------------------------------------------------------

    @Test
    fun `refile moves a subtree into another file, updating both`() = runTest {
        TestVaultSeeder.index(db, store)
        val vm = loaded("projects.org")

        vm.startRefile(headline(vm, "Backlog"))
        advanceUntilIdle()
        vm.refilePickNotebook("reading-list.org")
        advanceUntilIdle()
        vm.refileConfirm()
        advanceUntilIdle()

        assertFalse("source file loses the subtree", store.read("projects.org").contains("Backlog"))
        val dest = store.read("reading-list.org")
        assertTrue("dest file gains the subtree", dest.contains("Backlog"))
        assertTrue("a child came along", dest.contains("Dark mode polish"))
        assertTrue(sync.reindexCalls.any { it.reason == "refile" })
    }

    @Test
    fun `refile to another folder pins the inherited DIR, and undo takes it back`() = runTest {
        store.write("Notes/trip.org", "* Trip\n:PROPERTIES:\n:DIR: photos\n:END:\n** Day\n[[attachment:a.jpg]]\n")
        store.write("Archive/a.org", "* Inbox\n")
        TestVaultSeeder.index(db, store)
        val before = store.snapshot()
        val vm = loaded("Notes/trip.org")

        vm.startRefile(headline(vm, "Day"))
        advanceUntilIdle()
        vm.refilePickNotebook("Archive/a.org")
        advanceUntilIdle()
        vm.refileConfirm()
        advanceUntilIdle()

        val day = OrgParser.parse(store.read("Archive/a.org")).headlines.first { it.title == "Day" }
        assertEquals("../Notes/photos", day.properties["DIR"])

        vm.undo()
        advanceUntilIdle()
        assertEquals(before, store.snapshot())
    }

    @Test
    fun `bulk refile within the file pins the DIR when the new parent has another`() = runTest {
        store.write(
            "projects.org",
            "* Trip\n:PROPERTIES:\n:DIR: photos\n:END:\n** Day\n[[attachment:a.jpg]]\n* Other\n:PROPERTIES:\n:DIR: x\n:END:\n",
        )
        TestVaultSeeder.index(db, store)
        val vm = loaded("projects.org")
        vm.startRefileEach(setOf(headline(vm, "Day").lineIndex))
        advanceUntilIdle()
        vm.refilePickNotebook("projects.org")
        advanceUntilIdle()
        vm.refileDrillInto(headline(vm, "Other").lineIndex)
        advanceUntilIdle()
        vm.refileConfirm()
        advanceUntilIdle()

        val doc = OrgParser.parse(store.read("projects.org"))
        val day = doc.headlines.first { it.title == "Day" }
        assertEquals("Other", doc.parent(day)?.title)
        assertEquals("photos", day.properties["DIR"])
    }

    @Test
    fun `refile search hit selects the heading as the target, then confirms like the drill-down`() = runTest {
        TestVaultSeeder.index(db, store)
        val vm = loaded("projects.org")

        vm.startRefile(headline(vm, "Backlog"))
        advanceUntilIdle()
        assertNotNull(vm.refile.value!!.searchIndex)
        val index = vm.refile.value!!.searchIndex!!
        val hit = filterRefileSearch(index, "rust ownership", "projects.org", emptyList()).single()
        assertTrue(vm.refileSelectSearchResult(hit))
        val picker = vm.refile.value!!
        assertEquals("reading-list.org", picker.pickedFile)
        assertEquals("Rust ownership, revisited", picker.pickedDoc!!.headlineAtLine(picker.path.last())!!.title)
        assertEquals("Articles", picker.pickedDoc!!.headlineAtLine(picker.path.first())!!.title)

        vm.refileConfirm()
        advanceUntilIdle()

        val dest = OrgParser.parse(store.read("reading-list.org"))
        val backlog = dest.headlines.first { it.title == "Backlog" }
        assertEquals("Rust ownership, revisited", dest.parent(backlog)?.title)
    }

    @Test
    fun `refile search never offers or accepts the moved subtree`() = runTest {
        TestVaultSeeder.index(db, store)
        val vm = loaded("projects.org")
        val before = store.snapshot()

        vm.startRefile(headline(vm, "Backlog"))
        advanceUntilIdle()
        val index = vm.refile.value!!.searchIndex!!
        val excluded = refileExcludedRanges(loadedDoc(vm), vm.refile.value!!.sourceLines)
        assertTrue(filterRefileSearch(index, "dark mode", "projects.org", excluded).isEmpty())

        // Even a hit that bypassed the filter is refused and leaves the picker as it was.
        val inside = filterLinkSearch(index, "dark mode").single()
        assertFalse(vm.refileSelectSearchResult(inside))
        assertNull(vm.refile.value!!.pickedFile)
        assertEquals(before, store.snapshot())
    }

    @Test
    fun `refileCancel drops the picker without touching any file`() = runTest {
        val vm = loaded("projects.org")
        val before = store.snapshot()

        vm.startRefile(headline(vm, "Backlog"))
        advanceUntilIdle()
        vm.refileCancel()
        advanceUntilIdle()

        assertNull(vm.refile.value)
        assertEquals(before, store.snapshot())
    }

    @Test
    fun `bulk refile moves every selected subtree into another file and undoes in one step`() = runTest {
        TestVaultSeeder.index(db, store)
        val vm = loaded("projects.org")
        val before = store.snapshot()
        // "Tag the release" sits inside Ship v2's subtree, so it travels along.
        val lines = setOf(
            headline(vm, "Ship v2 release").lineIndex,
            headline(vm, "Tag the release").lineIndex,
            headline(vm, "Backlog").lineIndex,
        )

        vm.startRefileEach(lines)
        advanceUntilIdle()
        assertEquals(2, vm.refile.value!!.sourceLines.size)
        vm.refilePickNotebook("reading-list.org")
        advanceUntilIdle()
        vm.refileConfirm()
        advanceUntilIdle()

        assertTrue(OrgParser.parse(store.read("projects.org")).headlines.isEmpty())
        val dest = store.read("reading-list.org")
        assertTrue("original order kept", dest.indexOf("Ship v2 release") < dest.indexOf("Backlog"))
        assertTrue(dest.indexOf("Ship v2 release") < dest.indexOf("Tag the release"))
        assertTrue(dest.indexOf("Tag the release") < dest.indexOf("Backlog"))

        vm.undo()
        advanceUntilIdle()
        assertEquals(before, store.snapshot())
    }

    @Test
    fun `bulk refile within the file lands under the picked heading`() = runTest {
        TestVaultSeeder.index(db, store)
        val vm = loaded("projects.org")
        vm.startRefileEach(setOf(headline(vm, "Cut the changelog").lineIndex, headline(vm, "Tag the release").lineIndex))
        advanceUntilIdle()
        vm.refilePickNotebook("projects.org")
        advanceUntilIdle()
        vm.refileDrillInto(headline(vm, "Backlog").lineIndex)
        vm.refileConfirm()
        advanceUntilIdle()

        val doc = OrgParser.parse(store.read("projects.org"))
        val backlog = doc.headlines.first { it.title == "Backlog" }
        assertEquals(
            listOf("Dark mode polish", "Drop the widget rewrite", "Cut the changelog", "Tag the release"),
            doc.directChildren(backlog).map { it.title },
        )
        assertEquals(
            listOf("Write the store listing"),
            doc.directChildren(doc.headlines.first { it.title == "Ship v2 release" }).map { it.title },
        )
    }

    // --- clocking ------------------------------------------------------

    @Test
    fun `clocking in from the sheet writes the LOGBOOK and offers undo`() = runTest {
        TestVaultSeeder.index(db, store)
        val vm = loaded("projects.org")
        val before = store.read("projects.org")
        vm.clockIn(headline(vm, "Tag the release"))
        // Not advanceUntilIdle: that would also run the snack's auto-dismiss delay.
        advanceTimeBy(1000)

        val doc = OrgParser.parse(store.read("projects.org"))
        val tag = doc.headlines.first { it.title == "Tag the release" }
        assertNotNull(doc.runningClock(tag))
        assertNotNull("the screen shows the clock at once", loadedDoc(vm).runningClock(headline(vm, "Tag the release")))
        assertEquals(UiText.res(R.string.clock_snack_clocked_in), vm.snack.value?.message)

        vm.undo()
        advanceUntilIdle()
        assertEquals(before, store.read("projects.org"))
    }

    /** The editor's unsaved edit of Ship v2's subtree, handed to [vm]; returns the buffer updates it gets. */
    private suspend fun TestScope.pendingShipEdit(vm: DocumentViewModel, persisted: () -> Unit = {}): MutableList<String> {
        val ship = headline(vm, "Ship v2 release")
        val edited = com.rrajath.grove.org.OrgMutations.subtreeText(loadedDoc(vm), ship)
            .replace("* TODO Ship v2 release", "* TODO Ship v2 release, edited")
        val updates = mutableListOf<String>()
        vm.setPendingEdit(PendingEdit("projects.org", ship.lineIndex, edited), onBufferChanged = { updates += it }, onPersisted = persisted)
        vm.load("projects.org")
        advanceUntilIdle()
        return updates
    }

    /** A clock running on inbox.org's "Captured", started through the service the way another screen would. */
    private suspend fun TestScope.clockRunningInInbox() {
        TestVaultSeeder.index(db, store)
        val line = OrgParser.parse(store.read("inbox.org")).headlines.first { it.title == "Captured" }.lineIndex
        clockService.clockIn("inbox.org", line, switchConfirmed = true)
        advanceUntilIdle()
    }

    private suspend fun inboxClockRuns(): Boolean =
        OrgParser.parse(store.read("inbox.org")).let { d -> d.runningClock(d.headlines.first { it.title == "Captured" }) != null }

    @Test
    fun `a clock-in in Read mode over unsaved edits changes only the buffer`() = runTest {
        val vm = loaded("projects.org")
        val before = store.read("projects.org")
        var persisted = false
        val updates = pendingShipEdit(vm) { persisted = true }

        vm.clockIn(headline(vm, "Ship v2 release, edited"))
        advanceTimeBy(1000)

        assertEquals("nothing saved", before, store.read("projects.org"))
        assertFalse("the editor keeps its buffer", persisted)
        val buffer = updates.last()
        assertTrue(buffer.startsWith("* TODO Ship v2 release, edited"))
        assertTrue(buffer.contains("CLOCK: ["))
        assertNotNull("the screen shows it", loadedDoc(vm).runningClock(headline(vm, "Ship v2 release, edited")))
        assertNull("no Undo that would drop the buffer", vm.snack.value)
    }

    @Test
    fun `clocking in while another file's clock runs asks to switch, and confirming closes it`() = runTest {
        clockRunningInInbox()
        val vm = loaded("projects.org")
        val before = store.read("projects.org")

        vm.clockIn(headline(vm, "Tag the release"))
        advanceTimeBy(1000)
        val ask = vm.clockActions.dialog.value as ClockDialog.Switch
        assertEquals("Captured", ask.current.title)
        assertEquals("Tag the release", ask.targetTitle)
        assertEquals("nothing written while asking", before, store.read("projects.org"))
        assertTrue(inboxClockRuns())

        vm.clockActions.confirmSwitch()
        advanceTimeBy(1000)
        assertNull(vm.clockActions.dialog.value)
        assertFalse(inboxClockRuns())
        val doc = OrgParser.parse(store.read("projects.org"))
        assertNotNull(doc.runningClock(doc.headlines.first { it.title == "Tag the release" }))
    }

    @Test
    fun `switching to a heading below a 0-00 clock keeps Read mode on it`() = runTest {
        // Alpha's clock started this minute, so switching discards it and its drawer,
        // moving Beta up three lines.
        store.write(
            "switch.org",
            "* TODO Alpha\n:LOGBOOK:\nCLOCK: [2026-10-30 Fri 09:00]\n:END:\n* TODO Beta\nBody.\n",
        )
        val fixed = TestClockService.create(
            vaultFlow, db, store, settingsRepository, repoScope, now = { LocalDateTime.parse("2026-10-30T09:00:30") },
        )
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = documentVm(fixed)
        vm.load("switch.org")
        advanceUntilIdle()
        val oldBeta = headline(vm, "Beta").lineIndex

        vm.clockIn(headline(vm, "Beta"))
        advanceTimeBy(1000)
        (vm.clockActions.dialog.value as ClockDialog.Switch)
        vm.clockActions.confirmSwitch()
        advanceTimeBy(1000)

        val loaded = vm.state.value as DocumentUiState.Loaded
        val newBeta = loaded.document.headlines.first { it.title == "Beta" }.lineIndex
        assertEquals(oldBeta - 3, newBeta)
        assertEquals("Read mode can follow Beta", newBeta, loaded.lineRemap?.invoke(oldBeta))
    }

    @Test
    fun `keeping the current clock changes nothing`() = runTest {
        clockRunningInInbox()
        val vm = loaded("projects.org")
        val before = store.read("projects.org")

        vm.clockIn(headline(vm, "Tag the release"))
        advanceTimeBy(1000)
        vm.clockActions.dismiss()
        advanceUntilIdle()

        assertNull(vm.clockActions.dialog.value)
        assertEquals(before, store.read("projects.org"))
        assertTrue(inboxClockRuns())
    }

    @Test
    fun `a buffer clock-in closes another file's clock on disk once confirmed`() = runTest {
        clockRunningInInbox()
        val vm = loaded("projects.org")
        val before = store.read("projects.org")
        val updates = pendingShipEdit(vm)

        vm.clockIn(headline(vm, "Ship v2 release, edited"))
        advanceTimeBy(1000)
        assertTrue(vm.clockActions.dialog.value is ClockDialog.Switch)
        vm.clockActions.confirmSwitch()
        advanceTimeBy(1000)

        assertFalse(inboxClockRuns())
        assertEquals(before, store.read("projects.org"))
        assertTrue(updates.last().contains("CLOCK: ["))
    }

    @Test
    fun `a write from elsewhere reloads the open file`() = runTest {
        val vm = loaded("projects.org")
        store.write("projects.org", store.read("projects.org").replace("Backlog", "Someday"))
        fileIndexed.emit("notes.org")
        advanceUntilIdle()
        assertTrue(loadedDoc(vm).headlines.any { it.title == "Backlog" })

        fileIndexed.emit("projects.org")
        advanceUntilIdle()
        assertTrue(loadedDoc(vm).headlines.any { it.title == "Someday" })
    }

    @Test
    fun `setState after the file was deleted elsewhere does not recreate it`() = runTest {
        TestVaultSeeder.index(db, store)
        val vm = loaded("projects.org")
        val target = headline(vm, "Backlog")
        store.delete("projects.org")

        vm.setState(target, "DONE")
        advanceTimeBy(1000)

        assertFalse(store.exists("projects.org"))
        assertEquals(UiText.res(R.string.outline_edit_file_gone), vm.toast.value?.message)
    }

    @Test
    fun `undo of a refile refuses when the destination file changed since`() = runTest {
        TestVaultSeeder.index(db, store)
        val vm = loaded("projects.org")
        vm.startRefileEach(setOf(headline(vm, "Backlog").lineIndex))
        advanceUntilIdle()
        vm.refilePickNotebook("reading-list.org")
        advanceUntilIdle()
        vm.refileConfirm()
        advanceUntilIdle()

        // The open file is untouched, so only the guard can catch this.
        val source = store.read("projects.org")
        val changedDest = store.read("reading-list.org") + "* Added by sync\n"
        store.write("reading-list.org", changedDest)
        vm.undo()
        advanceUntilIdle()

        assertEquals(source, store.read("projects.org"))
        assertEquals(changedDest, store.read("reading-list.org"))
    }
}
