package com.rrajath.grove.testing.race

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.R
import com.rrajath.grove.capture.CaptureContext
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.FilePerTargetPath
import com.rrajath.grove.capture.PlaceholderExpander
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.capture.TemplateKind
import com.rrajath.grove.capture.TemplatesRepository
import com.rrajath.grove.data.FavoritesRepository
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.data.ReminderEntity
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.org.OrgParser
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
import com.rrajath.grove.ui.capture.CaptureViewModel
import com.rrajath.grove.ui.capture.SaveState
import com.rrajath.grove.ui.editor.EditorViewModel
import com.rrajath.grove.ui.util.UiText
import com.rrajath.grove.ui.vault.DocumentUiState
import com.rrajath.grove.ui.vault.DocumentViewModel
import com.rrajath.grove.ui.vault.NoteRef
import com.rrajath.grove.vault.FakeDocumentsProvider
import com.rrajath.grove.vault.FileStore
import com.rrajath.grove.vault.LineEndingFileStore
import com.rrajath.grove.vault.SafFileStore
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.widget.markLedgerRowDone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Ignore
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDateTime

/**
 * M3 external-writer tests: a file changes on disk outside the app (a
 * Syncthing pull) while a note is open or an action is pending, then the app
 * writes. Each writer must rebase onto the new text or surface a conflict, and
 * never silently drop the external change or apply its edit to the wrong
 * heading.
 *
 * Runs over the in-memory store and over [SafFileStore] on
 * [FakeDocumentsProvider] (a real directory edited with `java.io.File`, as
 * Syncthing would), both behind [LineEndingFileStore] as in the app.
 * [SafFileStore] does its I/O on `Dispatchers.IO`, so view-model actions are
 * waited for with [settle] rather than `advanceUntilIdle` alone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class ExternalWriterTest(private val backend: Backend) {

    enum class Backend { MEMORY, SAF }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun backends() = Backend.entries.map { arrayOf<Any>(it) }

        const val WORK = "* TODO Alpha\nAlpha body.\n* TODO Beta\nSCHEDULED: <2026-12-01 Tue 09:00>\n"
    }

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<GroveApplication>()
    private val keywords = OrgKeywords.DEFAULT
    private val now = LocalDateTime.parse("2026-12-01T09:00")

    private lateinit var memory: FakeFileStore
    private lateinit var store: FileStore
    private lateinit var vault: Vault
    private lateinit var vaultFlow: MutableStateFlow<Vault?>

    private val sync = FakeSyncTrigger()
    private val settings = FakeSettingsRepository(GroveSettings(vaults = localVaults("content://vault/tree")))
    private val db: GroveDatabase = InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)
    private val scope = CoroutineScope(mainDispatcherRule.dispatcher)
    private val settingsStore = IsolatedPreferencesDataStore()
    private val settingsRepository = SettingsRepository(app, scope, settingsStore.store)
    private val liveVms = mutableListOf<androidx.lifecycle.ViewModel>()

    @Before
    fun setUp() {
        val seed = mapOf("work.org" to WORK)
        val raw: FileStore = when (backend) {
            Backend.MEMORY -> FakeFileStore(seed).also { memory = it }
            Backend.SAF -> {
                seed.forEach { (name, text) -> File(tmp.root, name).writeText(text) }
                FakeDocumentsProvider.install(tmp.root)
                SafFileStore(app, FakeDocumentsProvider.treeUri())
            }
        }
        store = LineEndingFileStore(raw)
        vault = Vault(store, keywords, parseDispatcher = mainDispatcherRule.dispatcher)
        vaultFlow = MutableStateFlow(vault)
    }

    @After
    fun tearDown() {
        liveVms.forEach { it.viewModelScope.cancel() }
        scope.cancel()
        db.close()
        settingsStore.close()
    }

    // ---- helpers ------------------------------------------------------------

    /** Change [name] outside the app, as a sync tool would: new text and a newer mtime. */
    private suspend fun externalWrite(name: String, text: String) {
        when (backend) {
            Backend.MEMORY -> memory.write(name, text)
            Backend.SAF -> File(tmp.root, name).apply {
                val before = lastModified()
                writeText(text)
                setLastModified(maxOf(lastModified(), before + 1_000))
            }
        }
    }

    private suspend fun externalDelete(name: String) {
        when (backend) {
            Backend.MEMORY -> memory.delete(name)
            Backend.SAF -> File(tmp.root, name).delete()
        }
    }

    private suspend fun disk(name: String = "work.org"): String? = when (backend) {
        Backend.MEMORY -> if (memory.exists(name)) memory.read(name) else null
        Backend.SAF -> File(tmp.root, name).takeIf { it.exists() }?.readText()
    }

    /** Drain the test scheduler until [done], letting real-thread SAF I/O finish in between. */
    private suspend fun TestScope.settle(what: String, done: suspend () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (true) {
            advanceUntilIdle()
            if (done()) return
            check(System.nanoTime() < deadline) { "timed out waiting for $what" }
            Thread.sleep(2)
        }
    }

    private fun editor() = EditorViewModel(
        vaultFlow = vaultFlow,
        sync = sync,
        database = db,
        settings = settings,
        keywords = MutableStateFlow(keywords),
        dispatchers = mainDispatcherRule.appDispatchers,
        templatesRepository = TemplatesRepository(app),
    ).also { liveVms += it }

    private fun capture() = CaptureViewModel(
        templatesRepository = TemplatesRepository(app),
        database = db,
        sync = sync,
        vaultFlow = vaultFlow,
        settings = settings,
        dispatchers = mainDispatcherRule.appDispatchers,
    ).also { liveVms += it }

    private suspend fun outline(): DocumentViewModel {
        settingsRepository.settings.first()
        return DocumentViewModel(
            vaultFlow = vaultFlow,
            keywordsFlow = MutableStateFlow(keywords),
            sync = sync,
            database = db,
            settingsRepository = settingsRepository,
            favoritesRepository = FavoritesRepository(app),
            dispatchers = mainDispatcherRule.appDispatchers,
            app = app,
            clockService = TestClockService.create(vaultFlow, db, store, settings, scope, keywords),
            fileIndexed = MutableSharedFlow(extraBufferCapacity = 8),
        ).also { liveVms += it }
    }

    private suspend fun TestScope.loadedEditor(): EditorViewModel {
        val vm = editor()
        vm.load(NoteRef("work.org", 0))
        settle("editor load") { !vm.state.value.loading && vm.state.value.loadedRevision != null }
        return vm
    }

    private val synced = "* TODO Synced from the laptop\n"

    // ---- editor ---------------------------------------------------------------

    @Test
    fun `an editor save after an external edit asks to reload, and Force Save keeps the external edit`() = runTest {
        val vm = loadedEditor()
        vm.onBufferChange(vm.state.value.buffer.trimEnd() + "\nMore alpha.")
        externalWrite("work.org", WORK + synced)

        vm.save()
        settle("stale prompt") { vm.state.value.staleFile }
        assertEquals("nothing written over the external edit", WORK + synced, disk())

        vm.save(force = true)
        settle("forced save") { !vm.state.value.dirty }
        assertEquals(
            "* TODO Alpha\nAlpha body.\nMore alpha.\n* TODO Beta\nSCHEDULED: <2026-12-01 Tue 09:00>\n" + synced,
            disk(),
        )
    }

    @Test
    fun `an editor save after the file was deleted externally does not bring it back`() = runTest {
        val vm = loadedEditor()
        vm.onBufferChange(vm.state.value.buffer.trimEnd() + "\nMore alpha.")
        externalDelete("work.org")

        vm.save()
        settle("stale prompt") { vm.state.value.staleFile }
        assertNull(disk())
    }

    // ---- Outline ----------------------------------------------------------------

    @Test
    fun `an Outline edit after an external edit is dropped and the screen shows the disk`() = runTest {
        val vm = outline()
        vm.load("work.org")
        settle("outline load") { vm.state.value is DocumentUiState.Loaded }
        val beta = (vm.state.value as DocumentUiState.Loaded).document.headlines.first { it.title == "Beta" }
        val toasts = mutableListOf<UiText>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.toast.filterNotNull().collect { toasts += it.message }
        }
        externalWrite("work.org", synced + WORK)

        vm.setPriority(beta, 'A')
        settle("stale toast") { toasts.isNotEmpty() }

        assertEquals(listOf(UiText.res(R.string.outline_edit_stale)), toasts)
        assertEquals(synced + WORK, disk())
        assertEquals(synced + WORK, (vm.state.value as DocumentUiState.Loaded).document.text)
    }

    // ---- Capture ------------------------------------------------------------------

    @Test
    fun `a capture draft survives an external edit above it, and Save keeps that edit`() = runTest {
        val template = CaptureTemplate(
            id = "t-work", name = "Work note", targetFile = "work.org",
            location = TargetLocation.BottomOfFile, template = "* %cursor",
        )
        val ctx = CaptureContext(now = now)
        val vm = capture()
        vm.autosave(template, "* Half-typed thought", ctx)
        settle("autosave") { disk()!!.contains("* Half-typed thought") }
        externalWrite("work.org", synced + disk()!!)

        vm.save(template, "* Finished thought", ctx)
        settle("capture save") { vm.saveState.value is SaveState.Saved || vm.saveState.value is SaveState.Failed }

        assertEquals(SaveState.Saved("work.org"), vm.saveState.value)
        assertEquals(synced + WORK + "* Finished thought\n", disk())
    }

    @Test
    fun `a Dailies capture whose day file arrives by sync before Save appends only its entry`() = runTest {
        val journal = CaptureTemplate(
            id = "t-journal", name = "Journal", targetFile = "", location = TargetLocation.BottomOfFile, template = "",
            kind = TemplateKind.DAILY, filenamePattern = "%<%Y-%m-%d>", newFileTemplate = "#+title: %date\n\n* %time %?",
        )
        val ctx = CaptureContext(now = now, id = "PHONE-ID")
        val path = FilePerTargetPath.resolve(journal, "", now)!!
        val vm = capture()
        // The editor found no day file, so its draft is the whole template ...
        assertFalse(vm.roamFileExists(path))
        val draft = PlaceholderExpander.expand(journal.newFileTemplate, ctx).text + "Phone entry"
        // ... and the laptop's day file syncs in before Save.
        val laptop = ":PROPERTIES:\n:ID: LAPTOP\n:END:\n#+title: 2026-12-01\n\n* 08:00 Laptop entry\n"
        externalWrite(path, laptop)

        vm.saveRoam(path, draft, ctx)
        settle("dailies save") { vm.saveState.value is SaveState.Saved || vm.saveState.value is SaveState.Failed }

        assertEquals(SaveState.Saved(path), vm.saveState.value)
        assertEquals(laptop + "\n* 9:00 Phone entry\n", disk(path))
    }

    // ---- Headless actions -----------------------------------------------------------

    @Test
    fun `a reminder Complete after an external edit finds its heading where it moved`() = runTest {
        val reminder = ReminderEntity(
            key = "work.org|Beta", fileName = "work.org", headingPath = "Beta", headingTitle = "Beta",
            headingLevel = 1, planningType = "SCHEDULED", triggerAtMillis = 0, notificationId = 1, isTask = true,
        )
        externalWrite("work.org", synced + WORK)

        val saved = completeReminderInFile(vault, reminder, keywords.done.first(), settings, now)

        assertTrue(saved != null)
        val text = disk()!!
        assertTrue("external edit lost:\n$text", text.startsWith(synced))
        assertTrue("Beta not completed:\n$text", text.contains("* DONE Beta"))
        assertTrue("another heading changed:\n$text", text.contains("* TODO Alpha\n"))
    }

    @Test
    fun `a widget mark-done from a row drawn before an external edit marks the heading it showed`() = runTest {
        // The widget row was drawn from the index while Alpha was line 0.
        val alphaLine = OrgParser.parse(WORK, keywords).headlines.first { it.title == "Alpha" }.lineIndex
        externalWrite("work.org", synced + WORK)

        val result = markLedgerRowDone(vault, "work.org", alphaLine, "Alpha", null, null, settings, now)

        val text = disk()!!
        assertTrue(result!!.wrote)
        assertTrue("marked a heading the user never tapped:\n$text", text.startsWith(synced))
        assertTrue("the tapped heading wasn't marked:\n$text", text.contains("* DONE Alpha\n"))
    }

    @Test
    fun `a widget mark-done whose heading was renamed externally writes nothing and redraws`() = runTest {
        val alphaLine = OrgParser.parse(WORK, keywords).headlines.first { it.title == "Alpha" }.lineIndex
        val renamed = synced + WORK.replace("* TODO Alpha", "* TODO Alpha, renamed on the laptop")
        externalWrite("work.org", renamed)

        val result = markLedgerRowDone(vault, "work.org", alphaLine, "Alpha", null, null, settings, now)

        assertFalse(result!!.wrote)
        assertEquals("the file is reindexed so the widget redraws", listOf("work.org" to renamed), result.reindex)
        assertEquals(renamed, disk())
    }

    /**
     * Known gap, logged 2026-12-01 in internal/testing-overhaul/write-paths.md
     * (Follow-ups after M3): Vault's parse cache and the editor's stale check
     * key on mtime:size, so an external edit that keeps both (same-size text,
     * mtime preserved or within the filesystem's granularity) is invisible and
     * the next save writes over it. Unignore once revisions check content.
     */
    @Ignore("Known gap: same-size, same-mtime external edits are invisible (see KDoc)")
    @Test
    fun `an external edit that keeps the file's size and mtime is not saved over`() = runTest {
        org.junit.Assume.assumeTrue(backend == Backend.SAF)
        val vm = loadedEditor()
        vm.onBufferChange(vm.state.value.buffer.trimEnd() + "\nMore alpha.")
        val file = File(tmp.root, "work.org")
        val mtime = file.lastModified()
        file.writeText(WORK.replace("Beta", "Bxta"))
        file.setLastModified(mtime)

        vm.save()
        settle("save") { vm.state.value.staleFile || !vm.state.value.dirty }
        assertTrue("external edit lost:\n" + disk(), disk()!!.contains("Bxta"))
    }
}
