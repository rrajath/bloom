package com.rrajath.grove.ui.agenda

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.settings.AgendaCalendarView
import com.rrajath.grove.settings.AgendaGrouping
import com.rrajath.grove.settings.SettingsRepository
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.TestClockService
import com.rrajath.grove.testing.TestVaultSeeder
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * [AgendaViewModel.calendarState]: its own flow, apart from the list Agenda.
 * It follows today across midnight, ignores the Today/Upcoming levers, keeps
 * projected ranges across view switches, and drops them on new notes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class AgendaCalendarStateTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val vaultText = """
        #+TITLE: Calendar

        * TODO Water the plants
        SCHEDULED: <2026-12-01 Tue +1w>
        * TODO Ship the release
        DEADLINE: <2026-12-18 Fri>
    """.trimIndent() + "\n"

    private val store = FakeFileStore(mapOf("cal.org" to vaultText))
    private val vaultFlow = MutableStateFlow<Vault?>(Vault(store, parseDispatcher = mainDispatcherRule.dispatcher))
    private val db: GroveDatabase = InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)
    private val settingsStore = IsolatedPreferencesDataStore()
    private val settingsRepository = SettingsRepository(
        ApplicationProvider.getApplicationContext<Application>(),
        CoroutineScope(mainDispatcherRule.dispatcher),
        settingsStore.store,
    )

    /** The VM's clock: tests move it to cross midnight. */
    private var now = LocalDate.of(2026, 12, 8)

    @After
    fun tearDown() {
        db.close()
        settingsStore.close()
    }

    private suspend fun agenda(handle: SavedStateHandle = SavedStateHandle()): AgendaViewModel {
        settingsRepository.settings.first()
        return AgendaViewModel(
            settingsRepository = settingsRepository,
            keywordsFlow = MutableStateFlow(OrgKeywords.DEFAULT),
            database = db,
            vaultFlow = vaultFlow,
            sync = FakeSyncTrigger(),
            dispatchers = mainDispatcherRule.appDispatchers,
            clockService = TestClockService.create(
                vaultFlow, db, store, settingsRepository, CoroutineScope(mainDispatcherRule.dispatcher),
            ),
            handle = handle,
            clock = { now },
        )
    }

    /** Every non-null calendar state the VM emits, as the Calendar tab collects it. */
    private fun TestScope.collect(vm: AgendaViewModel): List<CalendarUiState> {
        val seen = mutableListOf<CalendarUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.calendarState.collect { it?.let(seen::add) } }
        return seen
    }

    private fun CalendarUiState.titlesOn(day: Int) =
        entries[LocalDate.of(2026, 12, day)].orEmpty().map { it.title }

    @Test
    fun `crossing midnight emits a calendar state with the new today and its repeats`() = runTest {
        TestVaultSeeder.index(db, store)
        val vm = agenda()
        val seen = collect(vm)
        advanceUntilIdle()
        assertEquals(LocalDate.of(2026, 12, 8), seen.last().today)
        assertEquals(listOf("Water the plants"), seen.last().titlesOn(8))

        now = LocalDate.of(2026, 12, 9)
        vm.onClockChanged()
        advanceUntilIdle()

        val after = seen.last()
        assertEquals(LocalDate.of(2026, 12, 9), after.today)
        // Dec 8 is now a missed occurrence: the physical calendar drops it, keeps the stored Dec 1.
        assertEquals(emptyList<String>(), after.titlesOn(8))
        assertEquals(listOf("Water the plants"), after.titlesOn(1))
        assertEquals(listOf("Water the plants"), after.titlesOn(15))
    }

    @Test
    fun `a resume on the same day emits nothing new`() = runTest {
        TestVaultSeeder.index(db, store)
        val vm = agenda()
        val seen = collect(vm)
        advanceUntilIdle()
        val before = seen.size

        vm.onClockChanged()
        advanceUntilIdle()

        assertEquals(before, seen.size)
    }

    @Test
    fun `changing a Today or Upcoming lever does not rebuild the calendar`() = runTest {
        TestVaultSeeder.index(db, store)
        val vm = agenda()
        val seen = collect(vm)
        advanceUntilIdle()
        val emissions = seen.size
        val builds = vm.calendarBuilds

        vm.setGrouping(AgendaGrouping.TAG)
        vm.setShowTags(false)
        settingsRepository.settings.first { it.agendaGroupingToday == AgendaGrouping.TAG && !it.agendaShowTags }
        advanceUntilIdle()

        assertEquals(emissions, seen.size)
        assertEquals("a lever change must not even reach the calendar builder", builds, vm.calendarBuilds)
    }

    @Test
    fun `switching Month to Week and back reuses the cached month`() = runTest {
        TestVaultSeeder.index(db, store)
        val vm = agenda()
        val seen = collect(vm)
        advanceUntilIdle()
        val month = seen.last()
        assertEquals(AgendaCalendarView.MONTH, month.view)
        // The visible range and its two neighbors, so a swiped-in page already has its pills.
        assertEquals(3, vm.calendarProjections)

        vm.setCalendar(month.anchor, AgendaCalendarView.WEEK)
        advanceUntilIdle()
        settingsRepository.settings.first { it.agendaCalendarView == AgendaCalendarView.WEEK }
        advanceUntilIdle()
        assertEquals(AgendaCalendarView.WEEK, seen.last().view)
        assertEquals(6, vm.calendarProjections)

        vm.setCalendar(month.anchor, AgendaCalendarView.MONTH)
        advanceUntilIdle()
        settingsRepository.settings.first { it.agendaCalendarView == AgendaCalendarView.MONTH }
        advanceUntilIdle()
        assertEquals(AgendaCalendarView.MONTH, seen.last().view)
        assertEquals("the month and its neighbors came from the cache", 6, vm.calendarProjections)
        assertSame(month.entries, seen.last().entries)
    }

    @Test
    fun `paging inside the same visible range is served from the cache`() = runTest {
        TestVaultSeeder.index(db, store)
        val vm = agenda()
        val seen = collect(vm)
        advanceUntilIdle()

        vm.setCalendar(LocalDate.of(2026, 12, 20), AgendaCalendarView.MONTH)
        advanceUntilIdle()

        assertEquals(LocalDate.of(2026, 12, 20), seen.last().anchor)
        assertEquals(3, vm.calendarProjections)

        // Paging a month on reuses December and January; only February is new.
        vm.setCalendar(LocalDate.of(2027, 1, 20), AgendaCalendarView.MONTH)
        advanceUntilIdle()
        assertEquals(LocalDate.of(2027, 1, 20), seen.last().anchor)
        assertEquals(4, vm.calendarProjections)
    }

    @Test
    fun `a notes emission invalidates the cached ranges`() = runTest {
        TestVaultSeeder.index(db, store)
        val vm = agenda()
        val seen = collect(vm)
        advanceUntilIdle()
        val before = seen.last()
        val projections = vm.calendarProjections

        store.write("cal.org", vaultText + "* TODO Book the dentist\nSCHEDULED: <2026-12-10 Thu>\n")
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()

        val after = seen.last()
        assertNotSame(before.entries, after.entries)
        assertTrue(vm.calendarProjections > projections)
        assertEquals(listOf("Book the dentist"), after.titlesOn(10))
    }

    @Test
    fun `a reindex that changes no planned heading keeps the cached ranges`() = runTest {
        TestVaultSeeder.index(db, store)
        val vm = agenda()
        val seen = collect(vm)
        advanceUntilIdle()
        val before = seen.last()
        val projections = vm.calendarProjections

        // A new note with no dates: the notes table changes, the planned set doesn't.
        store.write("ideas.org", "#+TITLE: Ideas\n\n* A thought with no date\nJust text.\n")
        TestVaultSeeder.index(db, store)
        advanceUntilIdle()

        assertEquals("an unrelated reindex re-projected the calendar", projections, vm.calendarProjections)
        assertSame(before.entries, seen.last().entries)
    }
}
