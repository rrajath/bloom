package com.rrajath.grove.widget

import com.rrajath.grove.data.toNoteMeta
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.ui.agenda.AgendaViewModel
import com.rrajath.grove.ui.agenda.calendar.CalendarProjection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * The calendar widget's day list builds its rows from the entries its page already
 * placed instead of projecting the day again (PERFORMANCE_AUDIT_2026-12-09 minor).
 * Invariant: for every day a page can show, those rows are the Day Detail sheet's
 * rows, which project the day on their own.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CalendarWidgetListEntriesTest {

    private val today = CalendarWidgetFixtures.TODAY

    @Test
    fun `rows built from a page's entries match the sheet's own projection on every day`() {
        val notes = (CalendarWidgetFixtures.rows + CalendarWidgetFixtures.budgetRows + CalendarWidgetFixtures.worstCaseRows)
            .map { it.toNoteMeta() }
        // Wider than any page: last month's grid through the worst-case month's.
        val days = generateSequence(LocalDate.of(2026, 10, 25)) { it.plusDays(1) }
            .takeWhile { !it.isAfter(LocalDate.of(2027, 2, 13)) }
            .toList()
        var compared = 0
        for (showDone in listOf(false, true)) {
            val settings = GroveSettings(agendaCalendarShowDone = showDone)
            // The widget places the whole page in one projection ([CalendarWidget.provideGlance]).
            val page = CalendarProjection.entries(notes, days, today, showDone)
            for (day in days) {
                val fromPage = calendarWidgetListItems(notes, day, today, settings, is24Hour = true, dayEntries = page[day].orEmpty())
                    .map { it.row }
                val own = AgendaViewModel.calendarDayRows(notes, day, today, settings, is24Hour = true)
                assertEquals("$day, showDone=$showDone", own, fromPage)
                compared += own.size
            }
        }
        assertTrue("the fixtures fill the range: $compared rows", compared > 500)
    }
}
