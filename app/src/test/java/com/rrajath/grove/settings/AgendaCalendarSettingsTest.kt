package com.rrajath.grove.settings

import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Agenda Calendar tab's settings persist through [SettingsRepository]'s injected DataStore. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class AgendaCalendarSettingsTest {

    private val store = IsolatedPreferencesDataStore()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val repo = SettingsRepository(ApplicationProvider.getApplicationContext(), scope, store.store)

    @After
    fun tearDown() {
        scope.cancel()
        store.close()
    }

    /** The settings flow can replay the previous value right after an edit; wait for the write. */
    private fun after(lastWrite: (GroveSettings) -> Boolean) =
        runBlocking { withTimeout(5_000) { repo.settings.first(lastWrite) } }

    @Test
    fun `a fresh store reads Month, five columns and done hidden`() {
        val s = runBlocking { repo.settings.first() }
        assertEquals(AgendaCalendarView.MONTH, s.agendaCalendarView)
        assertEquals(AgendaCalendarWeekColumns.FIVE, s.agendaCalendarWeekColumns)
        assertFalse(s.agendaCalendarShowDone)
    }

    @Test
    fun `every calendar setter writes the injected store`() = runBlocking {
        repo.setAgendaCalendarView(AgendaCalendarView.TWO_WEEKS)
        repo.setAgendaCalendarShowDone(true)
        repo.setAgendaCalendarWeekColumns(AgendaCalendarWeekColumns.SEVEN)
        val s = after { it.agendaCalendarWeekColumns == AgendaCalendarWeekColumns.SEVEN }
        assertEquals(AgendaCalendarView.TWO_WEEKS, s.agendaCalendarView)
        assertEquals(true, s.agendaCalendarShowDone)
        assertEquals(AgendaCalendarWeekColumns.SEVEN, s.agendaCalendarWeekColumns)
    }

    @Test
    fun `restoring a backup writes all three calendar settings`() = runBlocking {
        val imported = GroveSettings(
            agendaCalendarView = AgendaCalendarView.WEEK,
            agendaCalendarWeekColumns = AgendaCalendarWeekColumns.SEVEN,
            agendaCalendarShowDone = true,
        )
        repo.applyImported(imported)
        val s = after { it.agendaCalendarShowDone }
        assertEquals(AgendaCalendarView.WEEK, s.agendaCalendarView)
        assertEquals(AgendaCalendarWeekColumns.SEVEN, s.agendaCalendarWeekColumns)
    }
}
