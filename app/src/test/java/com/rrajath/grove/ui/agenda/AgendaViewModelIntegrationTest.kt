package com.rrajath.grove.ui.agenda

import com.rrajath.grove.org.PlanningDates
import com.rrajath.grove.ui.util.UiText
import com.rrajath.grove.R
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.org.runningClock
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.org.OrgTimestamp
import com.rrajath.grove.org.PlanningKind
import com.rrajath.grove.settings.SettingsRepository
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.TestClockService
import com.rrajath.grove.testing.TestVaultSeeder
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * Layer-1 integration coverage for [AgendaViewModel]: planned notes indexed in
 * Room are bucketed into the agenda, and a swipe-to-done writes the file and
 * requests a sync.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class AgendaViewModelIntegrationTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    // A deadline of yesterday is always overdue, and a SCHEDULED date of
    // yesterday always carried onto today, whatever day the test runs.
    private val yesterday = LocalDate.now().minusDays(1)

    private fun orgDate(d: LocalDate): String =
        "<$d ${d.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() }}>"

    /** A repeater goes *inside* the timestamp's brackets, e.g. `<2025-06-09 Mon +1w>`. */
    private fun orgDate(d: LocalDate, repeater: String): String =
        "<$d ${d.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() }} $repeater>"

    private val vaultText = """
        #+TITLE: Agenda fixture

        * TODO Renew the domain
        DEADLINE: ${orgDate(yesterday)}
        * TODO Clean out the garage
        SCHEDULED: ${orgDate(yesterday)}
        * TODO Undated idea
    """.trimIndent() + "\n"

    private val today = LocalDate.now()
    private val inThreeDays = today.plusDays(3)
    private val inTwentyDays = today.plusDays(20) // outside the 14-day initial window, inside one page-out

    private val bucketsVault = """
        #+TITLE: Buckets

        * TODO Water the plants
        SCHEDULED: ${orgDate(today)}
        * TODO Quarterly review
        SCHEDULED: ${orgDate(inThreeDays)}
        * TODO Renew the passport
        SCHEDULED: ${orgDate(inTwentyDays)}
    """.trimIndent() + "\n"

    /** The title of the heading at [line] of [file] on disk, as an index row would carry it. */
    private suspend fun titleAt(file: String, line: Int): String =
        OrgParser.parse(store.read(file)).headlines.first { it.lineIndex == line }.title

    /** Line index of the first headline whose title starts with [prefix], in [store]'s [file]. */
    private suspend fun headlineLine(file: String, prefix: String): Int {
        val doc = com.rrajath.grove.org.OrgParser.parse(store.read(file))
        return doc.headlines.first { it.title.startsWith(prefix) }.lineIndex
    }

    private val store = FakeFileStore(mapOf("agenda.org" to vaultText))
    private val vaultFlow = MutableStateFlow<Vault?>(Vault(store, parseDispatcher = mainDispatcherRule.dispatcher))
    private val sync = FakeSyncTrigger()
    private val keywords = MutableStateFlow(OrgKeywords.DEFAULT)
    private val db: GroveDatabase =
        InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)
    private val settingsStore = IsolatedPreferencesDataStore()
    private val settingsRepository = SettingsRepository(
        ApplicationProvider.getApplicationContext<Application>(),
        CoroutineScope(mainDispatcherRule.dispatcher),
        settingsStore.store,
    )

    /**
     * The real [SettingsRepository] reads its DataStore on a real IO thread, which
     * `advanceUntilIdle()` doesn't wait for. The agenda builds no state until settings
     * arrive, so on a slow runner `advanceUntilIdle()` returned with the agenda still
     * empty. Awaiting the first settings value makes it replay at once to the VM.
     */
    private suspend fun agenda(): AgendaViewModel {
        settingsRepository.settings.first()
        return AgendaViewModel(
            settingsRepository = settingsRepository,
            keywordsFlow = keywords,
            database = db,
            vaultFlow = vaultFlow,
            sync = sync,
            dispatchers = mainDispatcherRule.appDispatchers,
            clockService = TestClockService.create(
                vaultFlow, db, store, settingsRepository, CoroutineScope(mainDispatcherRule.dispatcher),
            ),
        )
    }

    @After
    fun tearDown() {
        db.close()
        settingsStore.close()
    }

    @Test
    fun `a missed deadline is overdue and a past scheduled date is carried onto today`() = runTest {
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()

        val vm = agenda()
        advanceUntilIdle()

        val overdueTitles = vm.state.value.overdue.map { it.title }
        assertEquals(listOf("Renew the domain"), overdueTitles)
        val carried = vm.state.value.groups.single { it.key == AgendaViewModel.CARRIED_OVER_KEY }
        assertEquals(listOf("Clean out the garage"), carried.rows.map { it.title })
        assertEquals(AgendaViewModel.CARRIED_OVER_KEY, vm.state.value.groups.last().key)
        assertTrue(vm.state.value.groups.filter { it.key != AgendaViewModel.CARRIED_OVER_KEY }
            .flatMap { it.rows }.none { it.title == "Clean out the garage" })
        assertEquals(1, vm.state.value.todayCount)
        // The undated heading is excluded by the plannedNotes SQL narrowing.
        val everyTitle = (vm.state.value.overdue + vm.state.value.groups.flatMap { it.rows })
            .map { it.title }
        assertTrue(everyTitle.none { it == "Undated idea" })
    }

    @Test
    fun `todayCount stays Today's count across a tab switch with the calendar's done setting on`() = runTest {
        store.write("today.org", """
            * TODO Water the plants
            SCHEDULED: ${orgDate(today)}
            * DONE Feed the cat
            SCHEDULED: ${orgDate(today)}
        """.trimIndent() + "\n")
        TestVaultSeeder.index(db, store)
        settingsRepository.setAgendaCalendarShowDone(true)
        settingsRepository.settings.first { it.agendaCalendarShowDone }
        advanceUntilIdle()
        val vm = agenda()
        advanceUntilIdle()
        val onToday = vm.state.value.todayCount

        vm.setTab(AgendaTab.CALENDAR)
        advanceUntilIdle()
        assertEquals(AgendaTab.CALENDAR, vm.state.value.tab)
        assertEquals("the calendar's done setting must not leak into the header", onToday, vm.state.value.todayCount)
        // The Calendar tab skips the list work entirely.
        assertTrue(vm.state.value.groups.isEmpty())
        assertTrue(vm.state.value.overdue.isEmpty())

        vm.setTab(AgendaTab.UPCOMING)
        advanceUntilIdle()
        assertEquals(onToday, vm.state.value.todayCount)
    }

    @Test
    fun `markDone writes a done keyword to the file and requests a sync`() = runTest {
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = agenda()
        advanceUntilIdle()

        val row = vm.state.value.overdue.single { it.title == "Renew the domain" }
        vm.markDone(row.fileName, row.lineIndex, row.title)
        advanceUntilIdle()

        val updated = store.read("agenda.org")
        assertTrue("file should carry a DONE keyword now:\n$updated",
            updated.contains("* DONE Renew the domain") || updated.contains("DONE Renew the domain"))
        assertTrue(sync.reindexCalls.isNotEmpty())
    }

    @Test
    fun `markDone is a no-op on a keyword-less bare-timestamp event`() = runTest {
        val eventVault = """
            #+TITLE: Events

            * Team offsite
            ${orgDate(today)}
        """.trimIndent() + "\n"
        store.write("events.org", eventVault)
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = agenda()
        advanceUntilIdle()

        val before = store.read("events.org")
        val line = headlineLine("events.org", "Team offsite")
        vm.markDone("events.org", line, titleAt("events.org", line))
        advanceUntilIdle()

        assertEquals("an event has nothing to complete", before, store.read("events.org"))
        assertFalse(sync.syncRequests.contains("agenda toggle done"))
    }

    @Test
    fun `markDone is a no-op on a keyword-less scheduled heading`() = runTest {
        val eventVault = """
            #+TITLE: Events

            * Dentist appointment
            SCHEDULED: ${orgDate(today)}
        """.trimIndent() + "\n"
        store.write("events.org", eventVault)
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = agenda()
        advanceUntilIdle()

        val before = store.read("events.org")
        val line = headlineLine("events.org", "Dentist appointment")
        vm.markDone("events.org", line, titleAt("events.org", line))
        advanceUntilIdle()

        assertEquals("no keyword means nothing to complete", before, store.read("events.org"))
        assertFalse(sync.syncRequests.contains("agenda toggle done"))
    }

    @Test
    fun `advanceRepeater advances a keyword-less SCHEDULED repeater and requests a sync`() = runTest {
        val recurringVault = """
            #+TITLE: Recurring

            * Take out compost
            SCHEDULED: ${orgDate(today, "+1w")}
        """.trimIndent() + "\n"
        store.write("recurring.org", recurringVault)
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = agenda()
        advanceUntilIdle()

        val row = vm.state.value.groups.flatMap { it.rows }.single { it.title == "Take out compost" }
        assertEquals(PlanningKind.SCHEDULED, row.repeaterKind)

        vm.advanceRepeater(row)
        advanceUntilIdle()

        val updated = store.read("recurring.org")
        assertTrue("SCHEDULED should have advanced a week and kept no keyword:\n$updated",
            updated.contains("SCHEDULED: ${orgDate(today.plusDays(7), "+1w")}") && !updated.contains("* TODO"))
        assertTrue(sync.reindexCalls.isNotEmpty())
    }

    @Test
    fun `advanceRepeater advances a keyword-less repeating DEADLINE, leaving a non-repeating SCHEDULED on the same heading untouched`() = runTest {
        val recurringVault = """
            #+TITLE: Recurring

            * Renew passport
            SCHEDULED: ${orgDate(today)} DEADLINE: ${orgDate(today.plusDays(5), "+1y")}
        """.trimIndent() + "\n"
        store.write("recurring.org", recurringVault)
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = agenda()
        advanceUntilIdle()

        val row = vm.state.value.groups.flatMap { it.rows }.single { it.title == "Renew passport" }
        assertEquals(PlanningKind.DEADLINE, row.repeaterKind)

        vm.advanceRepeater(row)
        advanceUntilIdle()

        val updated = store.read("recurring.org")
        assertTrue("DEADLINE should advance a year:\n$updated",
            updated.contains("DEADLINE: ${orgDate(today.plusDays(5).plusYears(1), "+1y")}"))
        assertTrue("non-repeating SCHEDULED must stay untouched:\n$updated",
            updated.contains("SCHEDULED: ${orgDate(today)}"))
    }

    /** `<2027-01-06 Wed 01:45-02:30>`: [orgDate] with a time range inside the brackets. */
    private fun orgDateTime(d: LocalDate, time: String): String = orgDate(d).dropLast(1) + " $time>"

    private val titleStampVault: String
        get() = """
            #+TITLE: Title stamps

            * ${orgDateTime(today, "01:45-02:30")} Appointment
            * Dinner with Sam ${orgDate(inThreeDays)}
        """.trimIndent() + "\n"

    @Test
    fun `an active timestamp in the title puts the heading on Today, shown without the stamp`() = runTest {
        store.write("stamps.org", titleStampVault)
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = agenda()
        advanceUntilIdle()

        val row = vm.state.value.groups.flatMap { it.rows }.single { it.title.endsWith("Appointment") }
        assertEquals("Appointment", row.displayTitle)
        assertEquals(today, row.activeTs?.date)
        assertNull("a non-repeating event has nothing to complete", row.repeaterKind)
    }

    @Test
    fun `an active timestamp in the title puts the heading on Upcoming on its day`() = runTest {
        store.write("stamps.org", titleStampVault)
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = agenda()
        advanceUntilIdle()
        vm.setTab(AgendaTab.UPCOMING)
        advanceUntilIdle()

        val row = vm.state.value.groups.flatMap { it.rows }.single { it.title.startsWith("Dinner with Sam") }
        assertEquals("Dinner with Sam", row.displayTitle)
        assertEquals(inThreeDays, row.activeTs?.date)
    }

    @Test
    fun `advanceRepeater advances a repeating stamp in the title and leaves the rest of the file alone`() = runTest {
        val text = """
            #+TITLE: Recurring

            * ${orgDate(today, "+1w")} Standup :team:
            Bring notes.
        """.trimIndent() + "\n"
        store.write("recurring.org", text)
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = agenda()
        advanceUntilIdle()

        val row = vm.state.value.groups.flatMap { it.rows }.single { it.displayTitle == "Standup" }
        assertEquals(PlanningKind.ACTIVE, row.repeaterKind)

        vm.advanceRepeater(row)
        advanceUntilIdle()

        assertEquals(
            text.replace(orgDate(today, "+1w"), orgDate(today.plusDays(7), "+1w")),
            store.read("recurring.org"),
        )
    }

    @Test
    fun `a note scheduled today lands in the Today tab`() = runTest {
        store.write("buckets.org", bucketsVault)
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = agenda()
        advanceUntilIdle()

        val todayTitles = vm.state.value.groups.flatMap { it.rows }.map { it.title }
        assertTrue("expected 'Water the plants' in Today, was $todayTitles",
            todayTitles.contains("Water the plants"))
        assertTrue(vm.state.value.todayCount >= 1)
        assertFalse("a future note must not be in Today", todayTitles.contains("Quarterly review"))
    }

    @Test
    fun `a note scheduled within the window lands in the Upcoming tab`() = runTest {
        store.write("buckets.org", bucketsVault)
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = agenda()
        advanceUntilIdle()

        vm.setTab(AgendaTab.UPCOMING)
        advanceUntilIdle()

        val upcomingTitles = vm.state.value.groups.flatMap { it.rows }.map { it.title }
        assertTrue("expected 'Quarterly review' in Upcoming, was $upcomingTitles",
            upcomingTitles.contains("Quarterly review"))
        assertFalse("a note 30 days out is beyond the initial window",
            upcomingTitles.contains("Renew the passport"))
    }

    @Test
    fun `loadMoreDays grows the window to reach a further-out note`() = runTest {
        store.write("buckets.org", bucketsVault)
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = agenda()
        advanceUntilIdle()
        vm.setTab(AgendaTab.UPCOMING)
        advanceUntilIdle()

        vm.loadMoreDays()
        advanceUntilIdle()

        val upcomingTitles = vm.state.value.groups.flatMap { it.rows }.map { it.title }
        assertTrue("expected 'Renew the passport' after paging, was $upcomingTitles",
            upcomingTitles.contains("Renew the passport"))
    }

    @Test
    fun `a heading scheduled and active on the same day shows once, not twice`() = runTest {
        val sameDayVault = """
            #+TITLE: Same day

            * TODO Standup
            SCHEDULED: ${orgDate(today)}
            ${orgDate(today)}
        """.trimIndent() + "\n"
        store.write("sameday.org", sameDayVault)
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = agenda()
        advanceUntilIdle()

        val todayTitles = vm.state.value.groups.flatMap { it.rows }.map { it.title }
        assertEquals(
            "expected exactly one 'Standup' row, was $todayTitles",
            1,
            todayTitles.count { it == "Standup" },
        )
    }

    @Test
    fun `a heading scheduled today with an active date days later shows in both`() = runTest {
        val differentDaysVault = """
            #+TITLE: Different days

            * TODO Meeting
            SCHEDULED: ${orgDate(today)}
            ${orgDate(inThreeDays)}
        """.trimIndent() + "\n"
        store.write("differentdays.org", differentDaysVault)
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = agenda()
        advanceUntilIdle()

        val todayTitles = vm.state.value.groups.flatMap { it.rows }.map { it.title }
        assertEquals(
            "expected exactly one 'Meeting' row in Today, was $todayTitles",
            1,
            todayTitles.count { it == "Meeting" },
        )

        vm.setTab(AgendaTab.UPCOMING)
        advanceUntilIdle()

        val upcomingTitles = vm.state.value.groups.flatMap { it.rows }.map { it.title }
        assertEquals(
            "expected exactly one 'Meeting' row in Upcoming (its active-date occurrence), was $upcomingTitles",
            1,
            upcomingTitles.count { it == "Meeting" },
        )
    }

    @Test
    fun `setPlanningDates writes the new SCHEDULED date to the file and requests a sync`() = runTest {
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = agenda()
        advanceUntilIdle()

        val line = headlineLine("agenda.org", "Renew the domain")
        vm.setPlanningDates("agenda.org", line, titleAt("agenda.org", line), PlanningDates(OrgTimestamp(inThreeDays), null, emptyList()))
        advanceUntilIdle()

        assertTrue(store.read("agenda.org").contains("SCHEDULED: <$inThreeDays"))
        assertTrue(sync.reindexCalls.any { it.reason == "agenda planning edit" })
    }

    @Test
    fun `undo after markDone restores the file to its pre-mutation text`() = runTest {
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = agenda()
        advanceUntilIdle()
        val before = store.read("agenda.org")

        val row = vm.state.value.overdue.single { it.title == "Renew the domain" }
        vm.markDone(row.fileName, row.lineIndex, row.title)
        advanceUntilIdle()
        assertFalse(store.read("agenda.org") == before)

        vm.undo()
        advanceUntilIdle()

        assertEquals(before, store.read("agenda.org"))
        assertTrue(sync.reindexCalls.any { it.reason == "agenda undo" })
    }

    // --- report phases 4 and 5 ---

    private val parityVault get() = """
        #+TITLE: Parity

        * TODO Weekly review
        SCHEDULED: ${orgDate(today.minusDays(14), "+1w")}
        * TODO File taxes
        DEADLINE: ${orgDate(inThreeDays)}
        * TODO Held back
        SCHEDULED: ${orgDate(yesterday).dropLast(1)} -3d>
    """.trimIndent() + "\n"

    @Test
    fun `Today lists a near deadline under Due soon and hides a delayed plan`() = runTest {
        store.write("parity.org", parityVault)
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = agenda()
        advanceUntilIdle()

        val dueSoon = vm.state.value.groups.first()
        assertEquals(AgendaViewModel.DUE_SOON_KEY, dueSoon.key)
        assertEquals(listOf("File taxes"), dueSoon.rows.map { it.title })
        val everyTitle = (vm.state.value.overdue + vm.state.value.groups.flatMap { it.rows }).map { it.title }
        assertFalse("a -3d delay holds yesterday's plan back", everyTitle.contains("Held back"))
        // The weekly task left undone is carried onto today, once, and is not overdue.
        assertEquals(0, vm.state.value.overdue.count { it.title == "Weekly review" })
        assertEquals(1, vm.state.value.groups.flatMap { it.rows }.count { it.title == "Weekly review" })
    }

    @Test
    fun `Upcoming previews the next repeats of an overdue weekly task`() = runTest {
        store.write("parity.org", parityVault)
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = agenda()
        advanceUntilIdle()
        vm.setTab(AgendaTab.UPCOMING)
        advanceUntilIdle()

        val previews = vm.state.value.groups.flatMap { it.rows }.filter { it.title == "Weekly review" }
        // Repeats on today+7 and today+14 fall inside the 14-day window only for the first.
        assertEquals(1, previews.size)
        assertEquals(PlanningKind.SCHEDULED, previews.single().previewKind)
        assertTrue(vm.state.value.groups.none { it.key == AgendaViewModel.DUE_SOON_KEY })
    }

    @Test
    fun `clocking in on a row while another clock runs asks to switch, and confirming does`() = runTest {
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = agenda()
        advanceUntilIdle()
        val renew = headlineLine("agenda.org", "Renew the domain")
        val garage = headlineLine("agenda.org", "Clean out the garage")

        vm.toggleClock("agenda.org", renew, "Renew the domain")
        advanceUntilIdle()
        assertNull("nothing else ran, so no dialog", vm.clockActions.dialog.value)

        vm.toggleClock("agenda.org", headlineLine("agenda.org", "Clean out the garage"), "Clean out the garage")
        advanceUntilIdle()
        val ask = vm.clockActions.dialog.value as com.rrajath.grove.ui.clock.ClockDialog.Switch
        assertEquals("Renew the domain", ask.current.title)
        assertEquals("Clean out the garage", ask.targetTitle)

        vm.clockActions.confirmSwitch()
        advanceUntilIdle()
        val doc = com.rrajath.grove.org.OrgParser.parse(store.read("agenda.org"))
        assertNull(doc.runningClock(doc.headlines.first { it.title == "Renew the domain" }))
        assertNotNull(doc.runningClock(doc.headlines.first { it.title == "Clean out the garage" }))
        assertTrue(garage >= 0)
    }

    /**
     * M5 cold start: right after a process start, [com.rrajath.grove.clock.ClockService.running]
     * still holds its `emptyList()` seed until Room first emits. The toggle used to
     * decide in-vs-out from that seed, so swiping the running task clocked it in
     * again (a no-op) instead of out.
     */
    @Test
    fun `cold start toggling the running row clocks out before the running flow emits`() = runTest {
        store.write("agenda.org", vaultText.replace(
            "* TODO Renew the domain\n",
            "* TODO Renew the domain\n:LOGBOOK:\nCLOCK: [2026-11-30 Mon 08:30]\n:END:\n",
        ))
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        settingsRepository.settings.first()
        // A scope nothing advances: its `running` stays on the cold-start seed.
        val coldScope = CoroutineScope(kotlinx.coroutines.test.StandardTestDispatcher())
        val cold = TestClockService.create(vaultFlow, db, store, settingsRepository, coldScope)
        assertTrue("precondition: running still seeded empty", cold.running.value.isEmpty())
        val vm = AgendaViewModel(
            settingsRepository = settingsRepository,
            keywordsFlow = keywords,
            database = db,
            vaultFlow = vaultFlow,
            sync = sync,
            dispatchers = mainDispatcherRule.appDispatchers,
            clockService = cold,
        )

        vm.toggleClock("agenda.org", headlineLine("agenda.org", "Renew the domain"), "Renew the domain")
        advanceTimeBy(1000)

        val doc = com.rrajath.grove.org.OrgParser.parse(store.read("agenda.org"))
        assertNull("clocked out on disk", doc.runningClock(doc.headlines.first { it.title == "Renew the domain" }))
        assertTrue(store.read("agenda.org").contains("CLOCK: [2026-11-30 Mon 08:30]--"))
        coldScope.cancel()
    }

    @Test
    fun `toggling a row with nothing running clocks in, and toggling it again clocks out`() = runTest {
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = agenda()
        advanceUntilIdle()
        val renew = headlineLine("agenda.org", "Renew the domain")
        suspend fun renewClock() = com.rrajath.grove.org.OrgParser.parse(store.read("agenda.org")).let { doc ->
            doc.runningClock(doc.headlines.first { it.title == "Renew the domain" })
        }

        vm.toggleClock("agenda.org", renew, "Renew the domain")
        // Not advanceUntilIdle: that would also run the snack's auto-dismiss delay.
        advanceTimeBy(1000)
        assertNotNull("clocked in on disk", renewClock())
        assertEquals(
            com.rrajath.grove.ui.util.UiText.res(com.rrajath.grove.R.string.clock_snack_clocked_in),
            vm.snack.value?.message,
        )

        vm.toggleClock("agenda.org", renew, "Renew the domain")
        advanceUntilIdle()
        assertNull("the running row's toggle clocks out", renewClock())
        assertNull("clocking out never asks to switch", vm.clockActions.dialog.value)
    }

    @Test
    fun `keeping the current clock in the switch dialog changes nothing`() = runTest {
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = agenda()
        advanceUntilIdle()
        vm.toggleClock("agenda.org", headlineLine("agenda.org", "Renew the domain"), "Renew the domain")
        advanceUntilIdle()
        val before = store.read("agenda.org")

        vm.toggleClock("agenda.org", headlineLine("agenda.org", "Clean out the garage"), "Clean out the garage")
        advanceUntilIdle()
        assertNotNull(vm.clockActions.dialog.value)
        vm.clockActions.dismiss()
        advanceUntilIdle()

        assertNull(vm.clockActions.dialog.value)
        assertEquals("the file is untouched", before, store.read("agenda.org"))
    }

    @Test
    fun `toggling a row whose heading is gone shows the changed-on-disk snack and writes nothing`() = runTest {
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = agenda()
        advanceUntilIdle()
        val before = store.read("agenda.org")

        vm.toggleClock("agenda.org", 999, "Vanished heading")
        advanceTimeBy(1000)

        assertEquals(before, store.read("agenda.org"))
        assertEquals(
            com.rrajath.grove.ui.util.UiText.res(com.rrajath.grove.R.string.clock_toast_changed_on_disk),
            vm.snack.value?.message,
        )
    }

    @Test
    fun `markDone after the file was deleted elsewhere does not recreate it`() = runTest {
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = agenda()
        advanceUntilIdle()
        val row = vm.state.value.overdue.single { it.title == "Renew the domain" }
        store.delete(row.fileName)

        vm.markDone(row.fileName, row.lineIndex, row.title)
        advanceTimeBy(1000)

        assertFalse(store.exists(row.fileName))
    }

    @Test
    fun `undo refuses when the file changed since markDone`() = runTest {
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = agenda()
        advanceUntilIdle()
        val row = vm.state.value.overdue.single { it.title == "Renew the domain" }
        vm.markDone(row.fileName, row.lineIndex, row.title)
        advanceTimeBy(1000)

        val changed = store.read("agenda.org") + "* Added by sync\n"
        store.write("agenda.org", changed)
        vm.undo()
        advanceTimeBy(1000)

        assertEquals(changed, store.read("agenda.org"))
        assertEquals(UiText.res(R.string.undo_file_changed), vm.snack.value?.message)
    }

    // ---- rows drawn from an index that lags the file (M3) ----

    @Test
    fun `a row drawn before a sync moved its heading marks that heading, not the one now on its line`() = runTest {
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = agenda()
        advanceUntilIdle()
        val row = vm.state.value.overdue.single { it.title == "Renew the domain" }
        // A sync adds a heading above it; the index (and so the row) isn't refreshed yet.
        store.write("agenda.org", store.read("agenda.org").replace("* TODO Renew", "* TODO Synced from the laptop\n* TODO Renew"))

        vm.markDone(row.fileName, row.lineIndex, row.title)
        advanceTimeBy(1000)

        val doc = OrgParser.parse(store.read("agenda.org"))
        assertEquals("TODO", doc.headlines.single { it.title == "Synced from the laptop" }.keyword)
        assertEquals("DONE", doc.headlines.single { it.title == "Renew the domain" }.keyword)
        assertTrue(vm.snack.value!!.undoable)
    }

    @Test
    fun `a row whose heading was renamed by a sync writes nothing and refreshes the index`() = runTest {
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()
        val vm = agenda()
        advanceUntilIdle()
        val row = vm.state.value.overdue.single { it.title == "Renew the domain" }
        val synced = store.read("agenda.org")
            .replace("* TODO Renew the domain", "* TODO Synced from the laptop\n* TODO Renew the domain and DNS")
        store.write("agenda.org", synced)

        vm.addNote(row.fileName, row.lineIndex, row.title, "Called the registrar")
        advanceTimeBy(1000)

        assertEquals(synced, store.read("agenda.org"))
        assertEquals(UiText.res(R.string.row_changed_not_applied), vm.snack.value?.message)
        assertFalse("nothing to undo, so no UNDO", vm.snack.value!!.undoable)
        assertTrue(sync.reindexCalls.any { it.fileName == "agenda.org" && it.text == synced })
    }

    @Test
    fun `changing uiDateLocale updates agenda header immediately without touching org file locale`() = runTest {
        val savedLocale = java.util.Locale.getDefault()
        val savedOrg = com.rrajath.grove.org.DateLocales.orgOverride
        val savedUi = com.rrajath.grove.org.DateLocales.uiOverride
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMANY)
            com.rrajath.grove.org.DateLocales.orgOverride = null
            com.rrajath.grove.org.DateLocales.uiOverride = null
            TestVaultSeeder.index(db, store)
            advanceUntilIdle()
            val vm = agenda()
            advanceUntilIdle()

            val germanDay = today.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.GERMANY)
            val englishDay = today.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH)
            assertEquals(germanDay, vm.state.value.headerDay)

            settingsRepository.setUiDateLocale(com.rrajath.grove.settings.DateLocalePreference.ENGLISH)
            advanceUntilIdle()
            assertEquals(englishDay, vm.state.value.headerDay)
            // .org file locale stayed on phone's locale (German).
            assertEquals(java.util.Locale.GERMANY, com.rrajath.grove.org.orgLocale())
        } finally {
            com.rrajath.grove.org.DateLocales.orgOverride = savedOrg
            com.rrajath.grove.org.DateLocales.uiOverride = savedUi
            java.util.Locale.setDefault(savedLocale)
        }
    }
}
