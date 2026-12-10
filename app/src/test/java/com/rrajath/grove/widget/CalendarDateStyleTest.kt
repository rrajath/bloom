package com.rrajath.grove.widget

import com.rrajath.grove.ui.agenda.calendar.CalendarEntry
import com.rrajath.grove.ui.agenda.calendar.CalendarKind
import com.rrajath.grove.ui.theme.GroveBloomLightColors
import org.junit.Assert.assertEquals
import org.junit.Test
import com.rrajath.grove.widget.CalendarWidgetMetrics as M

/** The accent-date rule every calendar widget's date number follows (spec: Accent date day markers). */
class CalendarDateStyleTest {

    private val c = GroveBloomLightColors

    private fun entry(kind: CalendarKind, done: Boolean = false) =
        CalendarEntry("work.org", 0, "Item", kind, isDone = done, isRepeat = false, start = null, end = null)

    private val plain = DateStyle(c.ink, bold = false, circle = null)
    private val accent = DateStyle(c.accent, bold = true, circle = null)

    @Test
    fun `a day with an open entry shows a bold accent date, whatever the kind`() {
        assertEquals(accent, dateStyle(c, listOf(entry(CalendarKind.SCHEDULED), entry(CalendarKind.DEADLINE)), isToday = false, alpha = 1f))
        CalendarKind.entries.forEach { kind ->
            assertEquals("$kind", accent, dateStyle(c, listOf(entry(kind)), isToday = false, alpha = 1f))
        }
    }

    @Test
    fun `one open entry among done ones is enough`() {
        val entries = listOf(entry(CalendarKind.SCHEDULED, done = true), entry(CalendarKind.ACTIVE))
        assertEquals(accent, dateStyle(c, entries, isToday = false, alpha = 1f))
    }

    @Test
    fun `a day with only done entries, or none, shows a plain date`() {
        assertEquals(plain, dateStyle(c, listOf(entry(CalendarKind.SCHEDULED, done = true)), isToday = false, alpha = 1f))
        assertEquals(plain, dateStyle(c, emptyList(), isToday = false, alpha = 1f))
    }

    @Test
    fun `today keeps its accent circle with accent-ink text, with or without open entries`() {
        val today = DateStyle(c.accentInk, bold = false, circle = c.accent)
        assertEquals(today, dateStyle(c, listOf(entry(CalendarKind.SCHEDULED)), isToday = true, alpha = 1f))
        assertEquals(today, dateStyle(c, emptyList(), isToday = true, alpha = 1f))
    }

    @Test
    fun `an outside-month day with an open entry is accent, dimmed like the rest of the day`() {
        val style = dateStyle(c, listOf(entry(CalendarKind.SCHEDULED)), isToday = false, alpha = M.OUTSIDE_ALPHA)
        assertEquals(DateStyle(c.accent.copy(alpha = c.accent.alpha * M.OUTSIDE_ALPHA), bold = true, circle = null), style)
    }
}
