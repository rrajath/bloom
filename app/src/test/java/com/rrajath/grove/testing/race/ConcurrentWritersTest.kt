package com.rrajath.grove.testing.race

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.R
import com.rrajath.grove.capture.CaptureContext
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.ShareIntake
import com.rrajath.grove.capture.SharedPayload
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.capture.TemplatesRepository
import com.rrajath.grove.clock.ClockId
import com.rrajath.grove.clock.ClockResult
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
import com.rrajath.grove.testing.TestVaultSeeder
import com.rrajath.grove.testing.localVaults
import com.rrajath.grove.testing.support.GatedFileStore
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.testing.support.raceWrites
import com.rrajath.grove.ui.capture.CaptureViewModel
import com.rrajath.grove.ui.capture.SaveState
import com.rrajath.grove.ui.editor.EditorViewModel
import com.rrajath.grove.ui.util.UiText
import com.rrajath.grove.ui.vault.DocumentUiState
import com.rrajath.grove.ui.vault.DocumentViewModel
import com.rrajath.grove.ui.vault.NoteRef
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
import java.time.LocalDateTime

/**
 * M3 race tests: two real in-app writers on one file, interleaved
 * deterministically by [raceWrites] (the first writer is held mid-save while
 * the second runs). Each pair runs in both orders, so every writer is once the
 * one that arrives while the other holds the vault lock. Every test fails when
 * the arriving writer skips [Vault.withWriteLock] or reads outside it: it then
 * builds on the pre-race text and one of the two changes is silently lost.
 *
 * Pairs (from the testing plan): editor save vs reminder Complete, clock-out vs
 * capture, Ledger widget mark-done vs an Outline edit, and the share sheet's
 * one-tap template save vs a default-destination share.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class ConcurrentWritersTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val app = ApplicationProvider.getApplicationContext<GroveApplication>()
    private val keywords = OrgKeywords.DEFAULT

    private val fake = FakeFileStore(
        mapOf(
            "work.org" to "* TODO Alpha\nAlpha body.\n* TODO Beta\nSCHEDULED: <2026-12-01 Tue 09:00>\n",
        ),
    )
    private val store = GatedFileStore(fake)
    private val vault = Vault(store, keywords, parseDispatcher = mainDispatcherRule.dispatcher)
    private val vaultFlow = MutableStateFlow<Vault?>(vault)
    private val sync = FakeSyncTrigger()
    private val settings = FakeSettingsRepository(GroveSettings(vaults = localVaults("content://vault/tree")))
    private val db: GroveDatabase = InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)
    private val scope = CoroutineScope(mainDispatcherRule.dispatcher)
    private var now = LocalDateTime.parse("2026-12-01T09:00")
    private val clockService = TestClockService.create(vaultFlow, db, store, settings, scope, keywords, now = { now })

    private val settingsStore = IsolatedPreferencesDataStore()
    private val settingsRepository = SettingsRepository(app, scope, settingsStore.store)
    private val liveVms = mutableListOf<androidx.lifecycle.ViewModel>()

    @After
    fun tearDown() {
        liveVms.forEach { it.viewModelScope.cancel() }
        scope.cancel()
        db.close()
        settingsStore.close()
    }

    private suspend fun disk(file: String = "work.org") = fake.read(file)

    private fun lineOf(text: String, title: String) = OrgParser.parse(text, keywords).headlines.first { it.title == title }.lineIndex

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
            clockService = clockService,
            fileIndexed = MutableSharedFlow(extraBufferCapacity = 8),
        ).also { liveVms += it }
    }

    private val betaReminder = ReminderEntity(
        key = "work.org|Beta",
        fileName = "work.org",
        headingPath = "Beta",
        headingTitle = "Beta",
        headingLevel = 1,
        planningType = "SCHEDULED",
        triggerAtMillis = 0,
        notificationId = 1,
        isTask = true,
    )

    private suspend fun completeBeta() {
        completeReminderInFile(vault, betaReminder, keywords.done.first(), settings, now)
    }

    private val inboxTemplate = CaptureTemplate(
        id = "t-work",
        name = "Work note",
        targetFile = "work.org",
        location = TargetLocation.BottomOfFile,
        template = "* %cursor",
    )

    // ---- Editor save vs reminder Complete -------------------------------------

    @Test
    fun `a reminder Complete that arrives during an editor save lands after it`() = runTest {
        val vm = editor()
        vm.load(NoteRef("work.org", 0))
        advanceUntilIdle()
        vm.onBufferChange(vm.state.value.buffer.trimEnd() + "\nMore alpha.\n")

        raceWrites(store, "work.org", first = { vm.save() }, second = { completeBeta() })

        val text = disk()
        assertTrue("editor edit lost:\n$text", text.contains("Alpha body.\nMore alpha.\n"))
        assertTrue("reminder Complete lost:\n$text", text.contains("* DONE Beta"))
    }

    @Test
    fun `an editor save that arrives during a reminder Complete asks to reload, and Force Save keeps both`() = runTest {
        val vm = editor()
        vm.load(NoteRef("work.org", 0))
        advanceUntilIdle()
        vm.onBufferChange(vm.state.value.buffer.trimEnd() + "\nMore alpha.\n")

        raceWrites(store, "work.org", first = { completeBeta() }, second = { vm.save() })

        assertTrue("the editor saved over a write it never saw", vm.state.value.staleFile)
        assertTrue(vm.state.value.dirty)
        assertTrue(disk().contains("* DONE Beta"))

        vm.save(force = true)
        advanceUntilIdle()
        val text = disk()
        assertTrue("editor edit lost:\n$text", text.contains("Alpha body.\nMore alpha.\n"))
        assertTrue("reminder Complete lost:\n$text", text.contains("* DONE Beta"))
    }

    // ---- Clock-out vs capture ---------------------------------------------------

    private suspend fun kotlinx.coroutines.test.TestScope.clockedInOnAlpha(): ClockId {
        TestVaultSeeder.index(db, store, keywords)
        advanceUntilIdle()
        val result = clockService.clockIn("work.org", 0, switchConfirmed = true)
        advanceUntilIdle()
        assertTrue("clock-in failed: $result", result is ClockResult.Done)
        now = now.plusMinutes(30)
        return ClockId("work.org", LocalDateTime.parse("2026-12-01T09:00"))
    }

    private fun assertClockClosedAndCaptured(text: String) {
        assertTrue("clock-out lost:\n$text", text.contains("CLOCK: [2026-12-01 Tue 09:00]--[2026-12-01 Tue 09:30] =>  0:30"))
        assertTrue("capture lost:\n$text", text.contains("* Captured during the clock\n"))
    }

    @Test
    fun `a capture that arrives during a clock-out lands after it`() = runTest {
        val clock = clockedInOnAlpha()
        val vm = capture()
        val ctx = CaptureContext(now = now)

        raceWrites(
            store, "work.org",
            first = { clockService.clockOut(clock, now, lineHint = 0) },
            second = { vm.save(inboxTemplate, "* Captured during the clock", ctx) },
        )

        assertEquals(SaveState.Saved("work.org"), vm.saveState.value)
        assertClockClosedAndCaptured(disk())
    }

    @Test
    fun `a clock-out that arrives during a capture lands after it`() = runTest {
        val clock = clockedInOnAlpha()
        val vm = capture()
        val ctx = CaptureContext(now = now)
        var result: ClockResult? = null

        raceWrites(
            store, "work.org",
            first = { vm.save(inboxTemplate, "* Captured during the clock", ctx) },
            second = { result = clockService.clockOut(clock, now, lineHint = 0) },
        )

        assertTrue("clock-out failed: $result", result is ClockResult.Done)
        assertClockClosedAndCaptured(disk())
    }

    // ---- Share sheet one-tap template save vs default-destination share --------

    private fun shareDeps() = ShareIntake.Deps(
        settings = FakeSettingsRepository(
            GroveSettings(
                vaults = localVaults("content://vault/tree"),
                shareTargetFile = "work",
                fetchSharedLinkTitles = false,
                addIdToNewNotes = false,
                addCreatedToNewNotes = false,
            ),
        ),
        vault = vaultFlow,
        sync = sync,
        context = app,
        newOrgId = { "share-id" },
        fetchTitle = { null },
        notify = {},
        now = { now },
        cpu = mainDispatcherRule.dispatcher,
    )

    private val bookmarkTemplate = CaptureTemplate(
        id = "bookmark",
        name = "Bookmark",
        targetFile = "work.org",
        location = TargetLocation.BottomOfFile,
        template = "* Bookmarked %shared_text",
    )

    private fun assertBothShares(text: String) {
        assertTrue("template save lost:\n$text", text.contains("* Bookmarked Template share\n"))
        assertTrue("default share lost:\n$text", text.contains("* Default share\n"))
        assertTrue("original content lost:\n$text", text.startsWith("* TODO Alpha\nAlpha body.\n* TODO Beta\n"))
    }

    @Test
    fun `a default share that arrives during a one-tap template save lands after it`() = runTest {
        raceWrites(
            store, "work.org",
            first = { ShareIntake.saveToTemplate(shareDeps(), bookmarkTemplate, SharedPayload(text = "Template share")) },
            second = { ShareIntake.consumeShare(shareDeps(), SharedPayload(text = "Default share")) },
        )

        assertBothShares(disk())
    }

    @Test
    fun `a one-tap template save that arrives during a default share lands after it`() = runTest {
        raceWrites(
            store, "work.org",
            first = { ShareIntake.consumeShare(shareDeps(), SharedPayload(text = "Default share")) },
            second = { ShareIntake.saveToTemplate(shareDeps(), bookmarkTemplate, SharedPayload(text = "Template share")) },
        )

        assertBothShares(disk())
    }

    // ---- Two completions that rewrite the same parent cookie ---------------------

    private val cookieFile = "* Project [0/2]\n** TODO Alpha\n** TODO Beta\nSCHEDULED: <2026-12-01 Tue 09:00>\n"

    private val nestedBetaReminder = betaReminder.copy(headingPath = "Project/Beta", headingLevel = 2)

    private suspend fun completeNestedBeta() {
        completeReminderInFile(vault, nestedBetaReminder, keywords.done.first(), settings, now)
    }

    private fun assertBothCounted(text: String) {
        assertTrue("a completion or its count was lost:\n$text", text.startsWith("* Project [2/2]\n** DONE Alpha\n"))
        assertTrue("reminder Complete lost:\n$text", text.contains("** DONE Beta\n"))
    }

    @Test
    fun `a reminder Complete that arrives during a widget done keeps both in the parent count`() = runTest {
        fake.write("work.org", cookieFile)
        raceWrites(store, "work.org", first = { ledgerDoneAlpha() }, second = { completeNestedBeta() })
        assertBothCounted(disk())
    }

    @Test
    fun `a widget done that arrives during a reminder Complete keeps both in the parent count`() = runTest {
        fake.write("work.org", cookieFile)
        raceWrites(store, "work.org", first = { completeNestedBeta() }, second = { ledgerDoneAlpha() })
        assertBothCounted(disk())
    }

    // ---- Ledger widget mark-done vs Outline edit ---------------------------------

    private suspend fun ledgerDoneAlpha() {
        markLedgerRowDone(vault, "work.org", lineOf(disk(), "Alpha"), "Alpha", null, null, settings, now)
    }

    private fun loaded(vm: DocumentViewModel) = vm.state.value as DocumentUiState.Loaded

    @Test
    fun `a widget mark-done that arrives during an Outline edit lands after it`() = runTest {
        val vm = outline()
        vm.load("work.org")
        advanceUntilIdle()
        val beta = loaded(vm).document.headlines.first { it.title == "Beta" }

        raceWrites(store, "work.org", first = { vm.setPriority(beta, 'A') }, second = { ledgerDoneAlpha() })

        val text = disk()
        assertTrue("Outline edit lost:\n$text", text.contains("* TODO [#A] Beta"))
        assertTrue("widget mark-done lost:\n$text", text.contains("* DONE Alpha"))
    }

    @Test
    fun `an Outline edit that arrives during a widget mark-done is dropped with a toast, not saved over it`() = runTest {
        val vm = outline()
        vm.load("work.org")
        advanceUntilIdle()
        val beta = loaded(vm).document.headlines.first { it.title == "Beta" }
        // The toast clears itself after a delay, which advanceUntilIdle skips past.
        val toasts = mutableListOf<UiText>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.toast.filterNotNull().collect { toasts += it.message }
        }

        raceWrites(store, "work.org", first = { ledgerDoneAlpha() }, second = { vm.setPriority(beta, 'A') })

        val text = disk()
        assertTrue("widget mark-done lost:\n$text", text.contains("* DONE Alpha"))
        assertFalse("the edit was applied to a document it never saw:\n$text", text.contains("[#A]"))
        assertEquals(listOf(UiText.res(R.string.outline_edit_stale)), toasts)
        assertEquals("the screen shows the disk version", text, loaded(vm).document.text)
    }
}
