package com.rrajath.grove.testing.lifecycle

import android.app.Application
import android.os.Parcel
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.settings.AgendaCalendarView
import com.rrajath.grove.settings.SettingsRepository
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.TestClockService
import com.rrajath.grove.testing.TestVaultSeeder
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.ui.agenda.AgendaTab
import com.rrajath.grove.ui.agenda.AgendaViewModel
import com.rrajath.grove.ui.agenda.CalendarLink
import com.rrajath.grove.ui.nav.DeepLinks
import com.rrajath.grove.vault.Vault
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth

/**
 * Spec delta `agenda-calendar` › Calendar state lifetime: a calendar link from a
 * home-screen widget opens Agenda on the Calendar tab at the link's view and
 * date (with the Day Detail sheet when it names a day), makes that view the
 * selected one, and is applied only once per back-stack entry.
 *
 * The NavHost puts a deep link's arguments in the destination's
 * SavedStateHandle; [linkHandle] builds that handle from the same URI
 * `DeepLinks.calendar` gives a widget.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class AgendaCalendarLinkTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val today = LocalDate.of(2026, 12, 8)
    private val dec10 = LocalDate.of(2026, 12, 10)
    private val store = FakeFileStore(mapOf("cal.org" to "* TODO Call the dentist\nSCHEDULED: <2026-12-10 Thu>\n"))
    private val vaultFlow = MutableStateFlow<Vault?>(Vault(store, parseDispatcher = mainDispatcherRule.dispatcher))
    private val db: GroveDatabase = InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)
    private val settingsStore = IsolatedPreferencesDataStore()
    private val settingsRepository = SettingsRepository(
        ApplicationProvider.getApplicationContext<Application>(),
        CoroutineScope(mainDispatcherRule.dispatcher),
        settingsStore.store,
    )

    @After
    fun tearDown() {
        db.close()
        settingsStore.close()
    }

    private suspend fun agenda(handle: SavedStateHandle, settings: SettingsRepository = settingsRepository): AgendaViewModel {
        settings.settings.first()
        return AgendaViewModel(
            settingsRepository = settings,
            keywordsFlow = MutableStateFlow(OrgKeywords.DEFAULT),
            database = db,
            vaultFlow = vaultFlow,
            sync = FakeSyncTrigger(),
            dispatchers = mainDispatcherRule.appDispatchers,
            clockService = TestClockService.create(
                vaultFlow, db, store, settingsRepository, CoroutineScope(mainDispatcherRule.dispatcher),
            ),
            handle = handle,
            clock = { today },
        )
    }

    /**
     * The stored calendar view once it is [expected], or whatever it is after 5 s. DataStore
     * finishes the write on its own IO thread, so advanceUntilIdle can return before it lands.
     */
    private suspend fun SettingsRepository.awaitCalendarView(expected: AgendaCalendarView): AgendaCalendarView =
        withContext(Dispatchers.Default) {
            withTimeoutOrNull(5_000) { settings.first { it.agendaCalendarView == expected } }?.agendaCalendarView
                ?: current().agendaCalendarView
        }

    /** The Agenda entry's handle for a widget's calendar link: its query arguments, as strings. */
    private fun linkHandle(view: AgendaCalendarView, date: LocalDate, sheet: Boolean): SavedStateHandle {
        val uri = android.net.Uri.parse(DeepLinks.calendar(view, date, sheet))
        val args = listOf(CalendarLink.ARG_VIEW, CalendarLink.ARG_DATE, CalendarLink.ARG_SHEET)
            .associateWith { uri.getQueryParameter(it) }
        return SavedStateHandle(args)
    }

    /** Save [handle] as the activity would, parcel it, and restore a fresh handle from it. */
    private fun processDeath(handle: SavedStateHandle): SavedStateHandle {
        val saved = handle.savedStateProvider().saveState()
        val parcel = Parcel.obtain()
        val restored = try {
            parcel.writeBundle(saved)
            parcel.setDataPosition(0)
            parcel.readBundle(javaClass.classLoader)!!
        } finally {
            parcel.recycle()
        }
        return SavedStateHandle.createHandle(restored, null)
    }

    @Test
    fun `cold start from a 2-week cell opens its day in 2 Weeks with the sheet open`() = runTest {
        TestVaultSeeder.index(db, store)
        settingsRepository.setAgendaCalendarView(AgendaCalendarView.MONTH)

        val vm = agenda(linkHandle(AgendaCalendarView.TWO_WEEKS, dec10, sheet = true))

        // The first state, before any rebuild: no flash of Today.
        assertEquals(AgendaTab.CALENDAR, vm.state.value.tab)
        // The first calendar frame is already 2 Weeks, though the setting still says Month.
        val calendar = vm.calendarState.filterNotNull().first()
        assertEquals(AgendaCalendarView.TWO_WEEKS, calendar.view)
        assertEquals(dec10, calendar.anchor)
        assertEquals(listOf("Call the dentist"), calendar.entries[dec10].orEmpty().map { it.title })
        assertEquals(dec10, vm.sheetDay.value)
        assertEquals(dec10, vm.daySheet.filterNotNull().first().day)

        advanceUntilIdle()
        assertEquals("2 Weeks is now the selected view", AgendaCalendarView.TWO_WEEKS, settingsRepository.current().agendaCalendarView)
    }

    @Test
    fun `the first calendar frame is in the link's view even before the setting is written`() = runTest {
        TestVaultSeeder.index(db, store)
        settingsRepository.setAgendaCalendarView(AgendaCalendarView.MONTH)
        // Settings writes wait on this gate, so the setting still reads Month while the calendar draws.
        val writes = CompletableDeferred<Unit>()
        val gated = object : DataStore<Preferences> {
            override val data = settingsStore.store.data
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
                writes.await()
                return settingsStore.store.updateData(transform)
            }
        }
        val gatedSettings = SettingsRepository(
            ApplicationProvider.getApplicationContext<Application>(),
            CoroutineScope(mainDispatcherRule.dispatcher),
            gated,
        )

        val vm = agenda(linkHandle(AgendaCalendarView.TWO_WEEKS, dec10, sheet = true), gatedSettings)
        val calendar = vm.calendarState.filterNotNull().first()

        assertEquals(AgendaCalendarView.MONTH, gatedSettings.current().agendaCalendarView)
        assertEquals(AgendaCalendarView.TWO_WEEKS, calendar.view)
        writes.complete(Unit)
        assertEquals(AgendaCalendarView.TWO_WEEKS, gatedSettings.awaitCalendarView(AgendaCalendarView.TWO_WEEKS))
    }

    @Test
    fun `a title link opens the month with no sheet`() = runTest {
        TestVaultSeeder.index(db, store)

        val vm = agenda(linkHandle(AgendaCalendarView.MONTH, LocalDate.of(2027, 2, 1), sheet = false))

        assertEquals(AgendaTab.CALENDAR, vm.state.value.tab)
        val calendar = vm.calendarState.filterNotNull().first()
        assertEquals(AgendaCalendarView.MONTH, calendar.view)
        assertEquals(YearMonth.of(2027, 2), calendar.range.month)
        assertNull(vm.sheetDay.value)
    }

    @Test
    fun `the link's view is persisted as the selected view`() = runTest {
        settingsRepository.setAgendaCalendarView(AgendaCalendarView.MONTH)

        agenda(linkHandle(AgendaCalendarView.WEEK, dec10, sheet = false))

        assertEquals(AgendaCalendarView.WEEK, settingsRepository.awaitCalendarView(AgendaCalendarView.WEEK))
    }

    @Test
    fun `a closed sheet does not reopen after recreation or process death`() = runTest {
        TestVaultSeeder.index(db, store)
        val handle = linkHandle(AgendaCalendarView.TWO_WEEKS, dec10, sheet = true)
        val first = agenda(handle)
        assertEquals(dec10, first.sheetDay.value)
        first.closeDaySheet()
        first.setCalendar(LocalDate.of(2026, 12, 24), AgendaCalendarView.TWO_WEEKS) // paged on afterwards
        advanceUntilIdle()

        // A configuration change: a new ViewModel over the same handle.
        val recreated = agenda(handle)
        assertNull(recreated.sheetDay.value)
        assertEquals(AgendaTab.CALENDAR, recreated.state.value.tab)
        assertEquals(LocalDate.of(2026, 12, 24), recreated.calendarState.filterNotNull().first().anchor)

        // Process death: the handle is parcelled and restored.
        val restored = agenda(processDeath(handle))
        assertNull(restored.sheetDay.value)
        assertEquals(AgendaTab.CALENDAR, restored.state.value.tab)
        assertEquals(LocalDate.of(2026, 12, 24), restored.calendarState.filterNotNull().first().anchor)
    }

    @Test
    fun `a plain Agenda entry is unaffected`() = runTest {
        TestVaultSeeder.index(db, store)

        val vm = agenda(SavedStateHandle())

        assertEquals(AgendaTab.TODAY, vm.state.value.tab)
        assertNull(vm.sheetDay.value)
        assertEquals(today, vm.calendarState.filterNotNull().first().anchor)
    }
}
