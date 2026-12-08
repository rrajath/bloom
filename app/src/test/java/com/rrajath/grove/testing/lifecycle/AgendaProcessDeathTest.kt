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
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth

/**
 * The Agenda keeps its tab and the calendar's visible date in saved state: a
 * process-death return lands back on the Calendar at the same month, while a
 * cold start (an empty handle) opens Today with the calendar on today.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class AgendaProcessDeathTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val today = LocalDate.of(2026, 12, 7)
    private val store = FakeFileStore(mapOf("cal.org" to "* TODO Plan the trip\nSCHEDULED: <2027-03-10 Wed>\n"))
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

    private suspend fun agenda(handle: SavedStateHandle): AgendaViewModel {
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
            clock = { today },
        )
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
    fun `a fresh ViewModel over the restored handle comes back on the Calendar at March 2027`() = runTest {
        TestVaultSeeder.index(db, store)
        val handle = SavedStateHandle()
        val before = agenda(handle)
        before.setTab(AgendaTab.CALENDAR)
        before.setCalendar(LocalDate.of(2027, 3, 18), AgendaCalendarView.MONTH)
        advanceUntilIdle()

        val restored = agenda(processDeath(handle))

        // The first state, before any rebuild: no flash of Today.
        assertEquals(AgendaTab.CALENDAR, restored.state.value.tab)
        val calendar = restored.calendarState.filterNotNull().first()
        assertEquals(YearMonth.of(2027, 3), calendar.range.month)
        assertEquals(listOf("Plan the trip"), calendar.entries[LocalDate.of(2027, 3, 10)].orEmpty().map { it.title })
    }

    @Test
    fun `a cold start opens Today with the calendar on today`() = runTest {
        TestVaultSeeder.index(db, store)

        val vm = agenda(SavedStateHandle())

        assertEquals(AgendaTab.TODAY, vm.state.value.tab)
        val calendar = vm.calendarState.filterNotNull().first()
        assertEquals(today, calendar.anchor)
        assertEquals(today, calendar.today)
    }
}
