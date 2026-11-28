package com.rrajath.grove.ui.editor

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.capture.TemplatesRepository
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.org.clocks
import com.rrajath.grove.org.runningClock
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.TestClockService
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.ui.clock.ClockDialog
import com.rrajath.grove.ui.vault.NoteRef
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime

/**
 * Clocking from the note editor (Edit mode): every clock action changes only
 * the buffer and never saves it, a clock running elsewhere is closed on disk
 * once the switch dialog is confirmed, and a disk write that missed the
 * buffer's lines moves the editor onto the new revision instead of leaving
 * the next save to ask to reload.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class EditorClockIntegrationTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val keywords = OrgKeywords.parse("TODO NEXT | DONE")
    private val store = FakeFileStore(
        mapOf(
            "work.org" to "* TODO Alpha\n* TODO Beta\n",
            "home.org" to "* TODO Gamma\nBody.\n",
        ),
    )
    private val vaultFlow = MutableStateFlow<Vault?>(Vault(store, keywords, parseDispatcher = mainDispatcherRule.dispatcher))
    private val db: GroveDatabase = InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)
    // Auto-save off: advanceUntilIdle would run its 5 s idle timer, and these
    // tests check that the clock action itself never saves.
    private val settings = FakeSettingsRepository(GroveSettings(autoSaveNotes = false))
    private val scope = CoroutineScope(mainDispatcherRule.dispatcher)
    private var now = LocalDateTime.parse("2026-10-30T09:00")
    private val service = TestClockService.create(vaultFlow, db, store, settings, scope, keywords, now = { now })

    private fun editor() = EditorViewModel(
        vaultFlow = vaultFlow,
        sync = FakeSyncTrigger(),
        database = db,
        settings = settings,
        keywords = MutableStateFlow(keywords),
        dispatchers = mainDispatcherRule.appDispatchers,
        templatesRepository = TemplatesRepository(ApplicationProvider.getApplicationContext<Application>()),
        clockService = service,
    )

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
    }

    private suspend fun line(file: String, title: String) =
        OrgParser.parse(store.read(file), keywords).headlines.first { it.title == title }.lineIndex

    private suspend fun TestScope.editing(file: String, title: String): EditorViewModel {
        val vm = editor()
        vm.load(NoteRef(file, line(file, title)))
        advanceUntilIdle()
        return vm
    }

    private suspend fun TestScope.serviceClockIn(file: String, title: String) {
        service.clockIn(file, line(file, title), switchConfirmed = true)
        advanceUntilIdle()
    }

    @Test
    fun `a clock-in in Edit mode changes the buffer and never saves`() = runTest {
        val vm = editing("home.org", "Gamma")
        val text = store.read("home.org")
        val revision = store.revisionOf("home.org")

        vm.clockIn()
        advanceUntilIdle()

        assertTrue(vm.state.value.buffer.contains("CLOCK: [2026-10-30 Fri 09:00]"))
        assertTrue(vm.state.value.dirty)
        assertEquals(text, store.read("home.org"))
        assertEquals("no Vault.save", revision, store.revisionOf("home.org"))
        assertTrue(vm.clockTarget?.let { (d, h) -> d.runningClock(h) != null } == true)

        now = LocalDateTime.parse("2026-10-30T09:20")
        vm.clockOut()
        advanceUntilIdle()
        val doc = OrgParser.parse(vm.state.value.buffer, keywords)
        assertNull(doc.runningClock(doc.headlines[0]))
        assertEquals(revision, store.revisionOf("home.org"))
    }

    @Test
    fun `cancelling in Edit mode drops the buffer's clock without saving`() = runTest {
        val vm = editing("home.org", "Gamma")
        vm.clockIn()
        advanceUntilIdle()
        val revision = store.revisionOf("home.org")

        vm.cancelClock()
        advanceUntilIdle()

        val doc = OrgParser.parse(vm.state.value.buffer, keywords)
        assertTrue(doc.clocks(doc.headlines[0]).isEmpty())
        assertEquals(revision, store.revisionOf("home.org"))
    }

    @Test
    fun `another file's clock asks to switch, then closes on disk while the buffer stays unsaved`() = runTest {
        serviceClockIn("work.org", "Alpha")
        val vm = editing("home.org", "Gamma")
        val home = store.read("home.org")

        now = LocalDateTime.parse("2026-10-30T09:30")
        vm.clockIn()
        advanceUntilIdle()
        assertTrue(vm.clockActions.dialog.value is ClockDialog.Switch)
        assertFalse(vm.state.value.buffer.contains("CLOCK:"))

        vm.clockActions.confirmSwitch()
        advanceUntilIdle()
        val work = OrgParser.parse(store.read("work.org"), keywords)
        assertNull(work.runningClock(work.headlines[0]))
        assertEquals(home, store.read("home.org"))
        assertTrue(vm.state.value.buffer.contains("CLOCK: [2026-10-30 Fri 09:30]"))
    }

    @Test
    fun `a clock closed above the buffer in the same file moves the editor, so the save splices in`() = runTest {
        serviceClockIn("work.org", "Alpha")
        val vm = editing("work.org", "Beta")
        vm.onBufferChange(vm.state.value.buffer.trimEnd() + "\nBeta's notes.\n")

        // Same minute: Alpha's 0:00 clock is discarded with its drawer, so
        // lines above Beta's subtree go away and its span has to shift up.
        vm.clockIn(switchConfirmed = true)
        advanceUntilIdle()
        assertEquals(store.revisionOf("work.org"), vm.state.value.loadedRevision)
        assertEquals(1, vm.state.value.lineIndex)

        vm.save()
        advanceUntilIdle()
        assertFalse(vm.state.value.staleFile)
        val work = OrgParser.parse(store.read("work.org"), keywords)
        assertEquals(listOf("Alpha", "Beta"), work.headlines.map { it.title })
        assertTrue(work.clocks(work.headlines[0]).isEmpty())
        assertEquals(now, work.runningClock(work.headlines[1])?.start)
        assertTrue(store.read("work.org").contains("Beta's notes."))
    }

    @Test
    fun `a clock-out elsewhere of the buffer's own clock leaves the save to ask to reload`() = runTest {
        serviceClockIn("work.org", "Beta")
        val vm = editing("work.org", "Beta")
        vm.onBufferChange(vm.state.value.buffer.trimEnd() + "\nMore.\n")

        // The notification's Clock out: a disk write to the lines the buffer holds.
        now = LocalDateTime.parse("2026-10-30T09:40")
        service.clockOut(service.running.value.single())
        advanceUntilIdle()

        vm.save()
        advanceUntilIdle()
        assertTrue(vm.state.value.staleFile)
    }
}
