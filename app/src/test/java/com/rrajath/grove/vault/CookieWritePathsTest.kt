package com.rrajath.grove.vault

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.capture.CaptureContext
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.ShareIntake
import com.rrajath.grove.capture.SharedPayload
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.capture.TemplatesRepository
import com.rrajath.grove.clock.ClockId
import com.rrajath.grove.data.FavoritesRepository
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.data.ReminderEntity
import com.rrajath.grove.search.SearchRepository
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.org.PlanningDates
import com.rrajath.grove.reminders.completeReminderInFile
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.SettingsRepository
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.TestClockService
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.testing.localVaults
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.ui.agenda.AgendaViewModel
import com.rrajath.grove.ui.capture.CaptureViewModel
import com.rrajath.grove.ui.editor.EditorViewModel
import com.rrajath.grove.ui.search.SearchViewModel
import com.rrajath.grove.ui.vault.DocumentUiState
import com.rrajath.grove.ui.vault.DocumentViewModel
import com.rrajath.grove.ui.vault.NoteRef
import com.rrajath.grove.widget.markLedgerRowDone
import com.rrajath.grove.widget.quickAddToFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime

/**
 * Statistics cookies on every surface that changes what they count: each test
 * calls the function the surface calls and judges the stored file.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class CookieWritePathsTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val app = ApplicationProvider.getApplicationContext<GroveApplication>()
    private val keywords = OrgKeywords.DEFAULT
    private val store = FakeFileStore(mapOf("work.org" to WORK))
    private val vault = Vault(store, keywords, parseDispatcher = mainDispatcherRule.dispatcher)
    private val vaultFlow = MutableStateFlow<Vault?>(vault)
    private val sync = FakeSyncTrigger()
    private val db: GroveDatabase = InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)
    private val scope = CoroutineScope(mainDispatcherRule.dispatcher)
    private val now = LocalDateTime.parse("2026-12-01T09:00")
    private val settingsStore = IsolatedPreferencesDataStore()
    private val settingsRepository = SettingsRepository(app, scope, settingsStore.store)
    private val settings = FakeSettingsRepository(GroveSettings(vaults = localVaults("content://vault/tree")))
    private val liveVms = mutableListOf<ViewModel>()

    @After
    fun tearDown() {
        liveVms.forEach { it.viewModelScope.cancel() }
        scope.cancel()
        db.close()
        settingsStore.close()
    }

    private suspend fun disk(file: String = "work.org") = store.read(file)

    private suspend fun seed(text: String) = store.write("work.org", text)

    private suspend fun line(title: String, file: String = "work.org") =
        OrgParser.parse(disk(file), keywords).headlines.first { it.title.startsWith(title) }.lineIndex

    private fun clock(settings: com.rrajath.grove.settings.SettingsSource = this.settings) =
        TestClockService.create(vaultFlow, db, store, settings, scope, keywords, now = { now })

    private suspend fun TestScope.outline(): DocumentViewModel {
        settingsRepository.settings.first()
        val vm = DocumentViewModel(
            vaultFlow = vaultFlow,
            keywordsFlow = MutableStateFlow(keywords),
            sync = sync,
            database = db,
            settingsRepository = settingsRepository,
            favoritesRepository = FavoritesRepository(app),
            dispatchers = mainDispatcherRule.appDispatchers,
            app = app,
            clockService = clock(),
            fileIndexed = MutableSharedFlow(extraBufferCapacity = 8),
        ).also { liveVms += it }
        vm.load("work.org")
        advanceUntilIdle()
        return vm
    }

    private fun DocumentViewModel.headline(title: String) =
        (state.value as DocumentUiState.Loaded).document.headlines.first { it.title.startsWith(title) }

    private fun editor() = EditorViewModel(
        vaultFlow = vaultFlow,
        sync = sync,
        database = db,
        settings = settings,
        keywords = MutableStateFlow(keywords),
        dispatchers = mainDispatcherRule.appDispatchers,
        templatesRepository = TemplatesRepository(app),
    ).also { liveVms += it }

    private suspend fun TestScope.editorOn(title: String): EditorViewModel = editor().also {
        it.load(NoteRef("work.org", line(title)))
        advanceUntilIdle()
    }

    private suspend fun agenda(): AgendaViewModel {
        settingsRepository.settings.first()
        return AgendaViewModel(
            settingsRepository = settingsRepository,
            keywordsFlow = MutableStateFlow(keywords),
            database = db,
            vaultFlow = vaultFlow,
            sync = sync,
            dispatchers = mainDispatcherRule.appDispatchers,
            clockService = clock(),
        ).also { liveVms += it }
    }

    // --- keyword changes ------------------------------------------------------

    @Test
    fun `outline state change recounts the parent`() = runTest {
        val vm = outline()
        vm.setState(vm.headline("Alpha"), "DONE")
        advanceUntilIdle()
        assertLines("* Project [2/2]")
    }

    @Test
    fun `outline bulk state change recounts and undoes in one step`() = runTest {
        val vm = outline()
        vm.setStateEach(setOf(vm.headline("Alpha").lineIndex, vm.headline("Beta").lineIndex), "TODO")
        advanceUntilIdle()
        assertLines("* Project [0/2]")
        vm.undo()
        advanceUntilIdle()
        assertEquals(WORK, disk())
    }

    @Test
    fun `agenda done and reopen recount, and undo restores the whole file`() = runTest {
        val vm = agenda()
        vm.toggleDone("work.org", line("Alpha"), "Alpha")
        advanceUntilIdle()
        assertLines("* Project [2/2]")
        vm.undo()
        advanceUntilIdle()
        assertEquals(WORK, disk())

        vm.toggleDone("work.org", line("Beta"), "Beta")
        advanceUntilIdle()
        assertLines("* Project [0/2]")
    }

    @Test
    fun `search state change recounts`() = runTest {
        val vm = SearchViewModel(
            vaultFlow = vaultFlow,
            sync = sync,
            searchRepository = SearchRepository(app),
            database = db,
            keywordsFlow = MutableStateFlow(keywords),
            settings = settings,
            dispatchers = mainDispatcherRule.appDispatchers,
        ).also { liveVms += it }
        vm.setState("work.org", line("Alpha"), "Alpha", "DONE")
        advanceUntilIdle()
        assertLines("* Project [2/2]")
    }

    @Test
    fun `reminder complete recounts`() = runTest {
        val reminder = ReminderEntity(
            key = "work.org|Alpha", fileName = "work.org", headingPath = "Project/Alpha", headingTitle = "Alpha",
            headingLevel = 2, planningType = "SCHEDULED", triggerAtMillis = 0, notificationId = 1, isTask = true,
        )
        completeReminderInFile(vault, reminder, "DONE", settings, now)
        assertLines("* Project [2/2]")
    }

    @Test
    fun `ledger widget done recounts`() = runTest {
        markLedgerRowDone(vault, "work.org", line("Alpha"), "Alpha", null, null, settings, now)
        assertLines("* Project [2/2]")
    }

    @Test
    fun `clock-out state switch recounts`() = runTest {
        val service = clock(FakeSettingsRepository(GroveSettings(clockOutState = "DONE")))
        service.clockIn("work.org", line("Alpha"), switchConfirmed = true)
        service.clockOut(ClockId("work.org", now), now.plusMinutes(30), lineHint = line("Alpha"))
        assertLines("* Project [2/2]")
    }

    @Test
    fun `a clock write that carries typed edits recounts against the file`() = runTest {
        val typed = OrgParser.parse(WORK.replace("** TODO Alpha", "** DONE Alpha"), keywords)
        clock().clockIn("work.org", line("Beta"), base = typed, switchConfirmed = true)
        assertLines("* Project [2/2]")
    }

    // --- checkboxes -------------------------------------------------------------

    @Test
    fun `a checkbox tap recounts the heading`() = runTest {
        seed("* Shopping [0/2] [%]\n- [ ] milk\n- [ ] eggs\n")
        val vm = outline()
        vm.toggleChecklistDone(1)
        advanceUntilIdle()
        assertEquals("* Shopping [1/2] [50%]\n- [X] milk\n- [ ] eggs\n", disk())
    }

    // --- structure ----------------------------------------------------------------

    @Test
    fun `delete recounts and undo restores task and cookie together`() = runTest {
        val vm = outline()
        vm.deleteNotes(setOf(vm.headline("Beta").lineIndex))
        advanceUntilIdle()
        assertLines("* Project [0/1]")
        vm.undo()
        advanceUntilIdle()
        assertEquals(WORK, disk())
    }

    @Test
    fun `adding a child recounts once it is a task`() = runTest {
        seed("* Project [0/0]\n** Note\n")
        val vm = outline()
        vm.setState(vm.headline("Note"), "TODO")
        advanceUntilIdle()
        assertLines("* Project [0/1]")
        vm.newChild(vm.headline("Note")) {}
        advanceUntilIdle()
        assertLines("* Project [0/1]")
    }

    @Test
    fun `promote and demote recount the old and new parent`() = runTest {
        val vm = outline()
        vm.promote(vm.headline("Beta"))
        advanceUntilIdle()
        assertLines("* Project [0/1]")
        vm.demote(vm.headline("Beta"))
        advanceUntilIdle()
        assertLines("* Project [1/2]")
    }

    @Test
    fun `manual archive to another file recounts both files and undoes both`() = runTest {
        val source = "#+ARCHIVE: done.org::* Archived [/]\n$WORK"
        seed(source)
        val dest = "* Archived [0/0]\n"
        store.write("done.org", dest)
        val vm = outline()
        vm.startRefile(vm.headline("Beta"))
        advanceUntilIdle()
        vm.refileToArchive()
        advanceUntilIdle()
        assertLines("* Project [0/1]")
        assertLines("* Archived [1/1]", file = "done.org")
        vm.undo()
        advanceUntilIdle()
        assertEquals(source, disk())
        assertEquals(dest, disk("done.org"))
    }

    @Test
    fun `an action leaves an unrelated stale cookie alone`() = runTest {
        seed(WORK + "* Stale [7/9]\n")
        val vm = outline()
        vm.setState(vm.headline("Alpha"), "DONE")
        advanceUntilIdle()
        assertLines("* Project [2/2]", "* Stale [7/9]")
    }

    @Test
    fun `undo restores a stale cookie as it was`() = runTest {
        val stale = WORK.replace("[1/2]", "[9/9]")
        seed(stale)
        val vm = agenda()
        vm.toggleDone("work.org", line("Alpha"), "Alpha")
        advanceUntilIdle()
        vm.undo()
        advanceUntilIdle()
        assertEquals(stale, disk())
    }

    // --- capture, share, quick add ------------------------------------------------

    private val underProject = CaptureTemplate(
        id = "t", name = "Task", targetFile = "work.org",
        location = TargetLocation.UnderHeading(path = listOf("Project"), appendLast = true), template = "* %cursor",
    )

    @Test
    fun `capture recounts, redrafting does not duplicate, and discard restores`() = runTest {
        val vm = CaptureViewModel(
            templatesRepository = TemplatesRepository(app),
            database = db,
            sync = sync,
            vaultFlow = vaultFlow,
            settings = settings,
            dispatchers = mainDispatcherRule.appDispatchers,
        ).also { liveVms += it }
        val context = CaptureContext(now = now)

        vm.autosave(underProject, "* TODO Gamma [/]\n- [ ] step", context)
        advanceUntilIdle()
        assertLines("* Project [1/3]", "** TODO Gamma [0/1]")

        vm.autosave(underProject, "* DONE Gamma [/]\n- [X] step", context)
        advanceUntilIdle()
        assertLines("* Project [2/3]", "** DONE Gamma [1/1]")
        assertEquals(1, disk().lines().count { "Gamma" in it })

        vm.discardDraft(underProject)
        advanceUntilIdle()
        assertEquals(WORK, disk())
    }

    /** Discard recounts with the vault's keywords, so a custom one (`WAIT`) still counts as a task. */
    @Test
    fun `discard recounts with the vault's own keywords`() = runTest {
        val custom = OrgKeywords(active = listOf("TODO", "WAIT"), done = listOf("DONE"))
        val file = "* Project [1/2]\n** WAIT Alpha\n** DONE Beta\n"
        val customStore = FakeFileStore(mapOf("work.org" to file))
        val vm = CaptureViewModel(
            templatesRepository = TemplatesRepository(app),
            database = db,
            sync = sync,
            vaultFlow = MutableStateFlow(Vault(customStore, custom, parseDispatcher = mainDispatcherRule.dispatcher)),
            settings = settings,
            dispatchers = mainDispatcherRule.appDispatchers,
        ).also { liveVms += it }

        vm.autosave(underProject, "* TODO Gamma", CaptureContext(now = now))
        advanceUntilIdle()
        assertEquals("* Project [1/3]", customStore.read("work.org").substringBefore('\n'))

        vm.discardDraft(underProject)
        advanceUntilIdle()
        assertEquals(file, customStore.read("work.org"))
    }

    @Test
    fun `share into a heading recounts`() = runTest {
        seed("* Project [%]\n- [X] one\n")
        ShareIntake.consumeShare(
            ShareIntake.Deps(
                settings = FakeSettingsRepository(
                    GroveSettings(
                        vaults = localVaults("content://vault/tree"), shareTargetFile = "work",
                        shareTargetHeadingPath = "Project", fetchSharedLinkTitles = false,
                        addIdToNewNotes = false, addCreatedToNewNotes = false, todoKeywords = "TODO | DONE",
                    ),
                ),
                vault = vaultFlow, sync = sync, context = app, newOrgId = { "id" }, fetchTitle = { null },
                notify = {}, now = { now }, cpu = mainDispatcherRule.dispatcher,
            ),
            SharedPayload(text = "TODO shared task"),
        )
        assertLines("* Project [0%]")
    }

    @Test
    fun `widget quick add recounts`() = runTest {
        quickAddToFile(
            vault, com.rrajath.grove.widget.QuickAddTarget("work.org", listOf("Project")), "TODO Gamma", null,
            PlanningDates.None, settings, { "id" }, { now }, mainDispatcherRule.dispatcher,
        )
        assertLines("* Project [1/3]")
    }

    // --- editor ---------------------------------------------------------------------

    @Test
    fun `a typed state change updates the parent in the file and a heading cookie in the editor`() = runTest {
        val vm = editorOn("Project")
        vm.onBufferChange(vm.state.value.buffer.replace("** TODO Alpha", "** DONE Alpha"))
        vm.save()
        advanceUntilIdle()
        assertLines("* Project [2/2]")
        assertEquals(disk(), vm.state.value.buffer)
        assertFalse(vm.state.value.dirty)

        vm.onBufferChange(vm.state.value.buffer.replace("** DONE Beta", "** TODO Beta"))
        vm.save()
        advanceUntilIdle()
        assertFalse("the second save read as a conflict", vm.state.value.staleFile)
        assertLines("* Project [1/2]")

        val restarted = editorOn("Project")
        assertEquals(disk(), restarted.state.value.buffer)
    }

    @Test
    fun `saving a child updates the parent outside the buffer`() = runTest {
        val vm = editorOn("Alpha")
        vm.onBufferChange(vm.state.value.buffer.replace("TODO", "DONE"))
        vm.save()
        advanceUntilIdle()
        assertLines("* Project [2/2]", "** DONE Alpha")

        vm.onBufferChange(vm.state.value.buffer.trimEnd('\n') + "\nMore.\n")
        vm.save()
        advanceUntilIdle()
        assertLines("* Project [2/2]", "More.", "** DONE Beta")
    }

    @Test
    fun `an outside change mid-edit is still detected`() = runTest {
        val vm = editorOn("Project")
        vm.onBufferChange(vm.state.value.buffer.replace("** TODO Alpha", "** DONE Alpha"))
        val outside = "$WORK* Added elsewhere\n"
        seed(outside)
        vm.save()
        advanceUntilIdle()
        assertEquals(true, vm.state.value.staleFile)
        assertEquals(outside, disk())
    }

    @Test
    fun `editor done on a heading and editor delete recount`() = runTest {
        val vm = editorOn("Alpha")
        vm.changeKeyword("DONE")
        advanceUntilIdle()
        assertLines("* Project [2/2]")

        vm.deleteSubtree()
        advanceUntilIdle()
        assertLines("* Project [1/1]")
    }

    // --- auto-archive ------------------------------------------------------------

    private suspend fun autoArchiving(text: String, vararg done: String) {
        seed("#+ARCHIVE: done.org::\n$text")
        val settings = GroveSettings(autoArchiveDoneItems = true)
        val doc = vault.open("work.org")!!
        if (done.size == 1) {
            val h = doc.headlines.first { it.title.startsWith(done[0]) }
            when (val r = AutoArchive.apply(vault, settings, doc, "work.org", h, "DONE", now)) {
                is StateChangeResult.Plain -> vault.save("work.org", r.text)
                is StateChangeResult.Archived -> {
                    vault.save("work.org", r.sourceText)
                    vault.save(r.destFile, r.destText)
                }
            }
        } else {
            val lines = done.map { t -> doc.headlines.first { it.title.startsWith(t) }.lineIndex }.toSet()
            val r = AutoArchive.applyToEach(vault, settings, doc, "work.org", lines, "DONE", now)!!
            vault.save("work.org", r.sourceText)
            r.destWrites.forEach { (file, _, after) -> vault.save(file, after) }
        }
    }

    private suspend fun archived() = if (store.list().any { it.name == "done.org" }) {
        OrgParser.parse(disk("done.org"), keywords).headlines.map { it.title.substringBefore(" [") }
    } else {
        emptyList()
    }

    @Test
    fun `a counted subtask stays and the parent is recounted`() = runTest {
        autoArchiving("* Example [0/2]\n** TODO One\n** TODO Two\n", "One")
        assertLines("* Example [1/2]", "** DONE One")
        assertEquals(emptyList<String>(), archived())
    }

    @Test
    fun `a cookie on a grandparent only does not keep the task`() = runTest {
        autoArchiving("* Example [/]\n** Group\n*** TODO One\n", "One")
        assertEquals(listOf("One"), archived())
    }

    @Test
    fun `a checkbox-only parent does not keep the task`() = runTest {
        autoArchiving(
            "* Example [0/1]\n:PROPERTIES:\n:COOKIE_DATA: checkbox\n:END:\n- [ ] box\n** TODO One\n", "One",
        )
        assertEquals(listOf("One"), archived())
    }

    @Test
    fun `a completed counting parent takes its subtree along`() = runTest {
        autoArchiving("* TODO Example [1/1]\n** DONE One\n", "Example")
        assertEquals(listOf("Example", "One"), archived())
    }

    @Test
    fun `a done checklist heading is archived`() = runTest {
        autoArchiving("* TODO List [0/1]\n- [ ] box\n", "List")
        assertEquals(listOf("List"), archived())
    }

    @Test
    fun `several tasks at once keep only the counted ones`() = runTest {
        autoArchiving("* Example [0/1]\n** TODO Counted\n* Plain\n** TODO Free\n", "Counted", "Free")
        assertEquals(listOf("Free"), archived())
        assertLines("* Example [1/1]", "** DONE Counted")
    }

    private suspend fun assertLines(vararg expected: String, file: String = "work.org") {
        val lines = disk(file).lines()
        expected.forEach { e ->
            assertEquals("missing \"$e\" in:\n${disk(file)}", true, lines.any { it.startsWith(e) })
        }
    }

    private companion object {
        const val WORK = "* Project [1/2]\n** TODO Alpha\nSCHEDULED: <2026-12-01 Tue 09:00>\n** DONE Beta\n"
    }
}
