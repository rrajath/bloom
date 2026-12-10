package com.rrajath.grove.widget

import com.rrajath.grove.ui.agenda.calendar.CalendarProjection
import com.rrajath.grove.search.NoteMeta
import com.rrajath.grove.settings.GroveSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * A calendar day-list checkbox must mark done exactly what the Agenda widget's
 * checkbox does for the same heading (task 4.4): same file, line, title,
 * repeater kind and occurrence date.
 */
class CalendarWidgetListParamsTest {

    private val today = LocalDate.of(2025, 6, 11)
    private val settings = GroveSettings()

    private fun note(
        title: String,
        line: Int,
        scheduled: String? = null,
        deadline: String? = null,
        active: String? = null,
        keyword: String? = "TODO",
    ) = NoteMeta(
        "work.org", line, title, keyword, false, null, emptyList(), emptyList(),
        scheduled, deadline, null, active, null, 0L, title,
    )

    private val notes = listOf(
        note("Plain scheduled", 3, scheduled = "<2025-06-11 Wed>"),
        // Keyword-less with a repeater: the done affordance advances the repeater instead.
        note("Weekly repeat", 9, scheduled = "<2025-06-11 Wed 09:00 +1w>", keyword = null),
        note("Deadline repeat", 14, deadline = "<2025-06-11 Wed ++1m>"),
        note("Timed future", 20, scheduled = "<2025-06-13 Fri 14:00-15:00>"),
    )

    /** The day's entries as the widget page placed them. */
    private fun placed(day: LocalDate) =
        CalendarProjection.entries(notes, listOf(day), today, settings.agendaCalendarShowDone)[day].orEmpty()

    @Test
    fun `every calendar list row carries the ledger row's mark-done parameters`() {
        val ledger = LedgerBuckets.build(notes, today, windowDays = 14, settings = settings)
            .flatMap { s -> s.rows.map { (s.day to (it.fileName to it.lineIndex)) to it } }
            .toMap()
        var compared = 0
        for (day in listOf(today, today.plusDays(2), today.plusDays(7))) {
            val items = calendarWidgetListItems(notes, day, today, settings, is24Hour = true, dayEntries = placed(day))
            for (item in items) {
                val ledgerRow = ledger[day to (item.row.fileName to item.row.lineIndex)] ?: continue
                assertEquals(
                    "${item.row.title} on $day",
                    markDoneParameters(ledgerRow).asMap(),
                    markDoneParameters(item.row).asMap(),
                )
                compared++
            }
        }
        assertTrue("every heading compared on its day, plus the projected repeat: $compared", compared >= notes.size + 1)
    }

    @Test
    fun `a keyword-less repeat names its repeater so mark-done advances it`() {
        val nextWeek = today.plusDays(7)
        val row = calendarWidgetListItems(notes, nextWeek, today, settings, true, placed(nextWeek))
            .single { it.row.title == "Weekly repeat" }.row
        val params = markDoneParameters(row).asMap().mapKeys { it.key.name }
        assertTrue(params.toString(), params.values.contains("SCHEDULED"))
    }
}
