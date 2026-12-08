package com.rrajath.grove.ui.agenda.calendar

import com.rrajath.grove.settings.AgendaCalendarView
import com.rrajath.grove.settings.AgendaCalendarView.MONTH
import com.rrajath.grove.settings.AgendaCalendarView.TWO_WEEKS
import com.rrajath.grove.settings.AgendaCalendarView.WEEK
import com.rrajath.grove.settings.WeekStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.SATURDAY
import java.time.DayOfWeek.SUNDAY
import java.time.YearMonth

class CalendarRangeTest {

    private fun range(view: AgendaCalendarView, anchor: java.time.LocalDate, first: DayOfWeek) = CalendarRange(view, anchor, first)

    @Test
    fun `first day comes from the Start of week setting, system default from the device`() {
        assertEquals(SUNDAY, CalendarRange.firstDay(WeekStart.SUNDAY, SATURDAY))
        assertEquals(MONDAY, CalendarRange.firstDay(WeekStart.MONDAY, SATURDAY))
        assertEquals(SATURDAY, CalendarRange.firstDay(WeekStart.SYSTEM, SATURDAY))
    }

    @Test
    fun `month is always six rows starting on the first day`() {
        val sunday = range(MONTH, d(12, 9), SUNDAY)
        assertEquals(d(11, 29), sunday.start)
        assertEquals(d(1, 9, 2027), sunday.end)
        assertEquals(6, sunday.weeks.size)
        assertTrue(sunday.weeks.all { it.size == 7 && it.first().dayOfWeek == SUNDAY })

        assertEquals(d(11, 30), range(MONTH, d(12, 9), MONDAY).start)
        // Saturday region default: rows begin on Saturday.
        val saturday = range(MONTH, d(12, 9), CalendarRange.firstDay(WeekStart.SYSTEM, SATURDAY))
        assertEquals(d(11, 28), saturday.start)
        assertTrue(saturday.weeks.all { it.first().dayOfWeek == SATURDAY })
    }

    @Test
    fun `a four-week February still gets six rows`() {
        // Feb 1 2026 is a Sunday and February has 28 days: four rows of its own, two of March.
        val feb = range(MONTH, d(2, 14), SUNDAY)
        assertEquals(d(2, 1), feb.start)
        assertEquals(d(3, 14), feb.end)
        assertEquals(42, feb.days.size)
    }

    @Test
    fun `week view starts on the setting's first day`() {
        // Spec: Sunday start, today Wed Dec 9 -> Sun Dec 6 .. Sat Dec 12.
        val sunday = range(WEEK, d(12, 9), SUNDAY)
        assertEquals(d(12, 6), sunday.start)
        assertEquals(d(12, 12), sunday.end)
        assertEquals(d(12, 7), range(WEEK, d(12, 9), MONDAY).start)
        assertEquals(d(12, 5), range(WEEK, d(12, 9), SATURDAY).start)
    }

    @Test
    fun `two weeks pages by two weeks`() {
        // Spec: Sunday start, Nov 29 .. Dec 12, next -> Dec 13 .. Dec 26.
        val shown = range(TWO_WEEKS, d(12, 1), SUNDAY)
        assertEquals(d(11, 29), shown.start)
        assertEquals(d(12, 12), shown.end)
        val next = shown.shift(1)
        assertEquals(d(12, 13), next.start)
        assertEquals(d(12, 26), next.end)
        assertEquals(d(12, 7), range(TWO_WEEKS, d(12, 9), MONDAY).start)
        assertEquals(d(11, 23), range(TWO_WEEKS, d(12, 9), MONDAY).shift(-1).start)
        assertEquals(d(11, 21), range(TWO_WEEKS, d(12, 9), SATURDAY).shift(-1).start)
    }

    @Test
    fun `paging crosses year boundaries`() {
        val dec = range(MONTH, d(12, 31), SUNDAY)
        val jan = dec.shift(1)
        assertEquals(YearMonth.of(2027, 1), jan.month)
        assertEquals(d(12, 27), jan.start) // Jan 1 2027 is a Friday
        assertEquals(YearMonth.of(2026, 12), jan.shift(-1).month)

        val newYearWeek = range(WEEK, d(1, 1, 2027), MONDAY)
        assertEquals(d(12, 28), newYearWeek.start)
        assertEquals(d(1, 3, 2027), newYearWeek.end)
        assertEquals(d(12, 21), newYearWeek.shift(-1).start)

        val twoWeeks = range(TWO_WEEKS, d(12, 30), SUNDAY).shift(1)
        assertEquals(d(1, 10, 2027), twoWeeks.start)
    }

    @Test
    fun `in-range days exclude the dimmed outside-month days only in Month`() {
        val month = range(MONTH, d(12, 9), SUNDAY)
        assertFalse(month.isInRange(d(11, 30)))
        assertTrue(month.isInRange(d(12, 1)))
        assertFalse(month.isInRange(d(1, 2, 2027)))
        assertTrue(d(11, 30) in month)

        val week = range(WEEK, d(12, 31), SUNDAY)
        assertTrue(week.days.all { week.isInRange(it) })
        assertTrue(week.isInRange(d(1, 2, 2027)))
    }

    @Test
    fun `re-resolving with a new first day keeps the anchor in range`() {
        // Invariant over a year of anchors, every view and every first day.
        val anchors = generateSequence(d(1, 1)) { it.plusDays(1) }.take(366)
        for (view in AgendaCalendarView.entries) for (first in DayOfWeek.entries) for (anchor in anchors) {
            val r = range(view, anchor, first)
            assertTrue("$view $first $anchor", anchor in r)
            assertTrue("$view $first $anchor", r.isInRange(anchor))
            assertEquals(CalendarRange.rowsFor(view) * 7, r.days.size)
            assertEquals(first, r.start.dayOfWeek)
            if (view == MONTH) {
                assertTrue(r.month.atDay(1) in r && r.month.atEndOfMonth() in r)
            }
        }
    }
}
