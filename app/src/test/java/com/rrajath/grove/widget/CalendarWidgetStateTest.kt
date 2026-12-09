package com.rrajath.grove.widget

import com.rrajath.grove.settings.WeekStart
import com.rrajath.grove.ui.agenda.calendar.CalendarRange
import com.rrajath.grove.widget.CalendarWidgetLayout.MONTH_AGENDA
import com.rrajath.grove.widget.CalendarWidgetLayout.MONTH_GRID
import com.rrajath.grove.widget.CalendarWidgetLayout.TWO_WEEK_GRID
import com.rrajath.grove.widget.CalendarWidgetLayout.WEEK_AGENDA
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime

/** Spec `calendar-widgets`: paging steps, Today button, snap back to today, week start. */
class CalendarWidgetStateTest {

    private val zone = ZoneId.of("America/Los_Angeles")
    private val today = LocalDate.of(2026, 12, 8) // a Tuesday

    private fun at(time: String, day: LocalDate = today) = ZonedDateTime.of(day, LocalTime.parse(time), zone)
    private fun millis(t: ZonedDateTime) = t.toInstant().toEpochMilli()

    /** The page a widget shows at [now] after it stored [stored]. */
    private fun page(
        layout: CalendarWidgetLayout,
        stored: StoredCalendarWidgetState = StoredCalendarWidgetState(),
        now: ZonedDateTime = at("09:00"),
        firstDay: DayOfWeek = DayOfWeek.SUNDAY,
    ) = CalendarWidgetState.resolve(stored, now, firstDay, layout)

    /** Stores what a tap produced at [now], as the actions do. */
    private fun StoredCalendarWidgetState.touched(now: ZonedDateTime) = copy(touchedAtMillis = millis(now))

    // Widget paging steps

    @Test
    fun nextMonth() {
        val next = CalendarWidgetState.paged(page(MONTH_GRID), +1).touched(at("09:00"))
        assertEquals(YearMonth.of(2027, 1), page(MONTH_GRID, next, at("09:00")).range.month)
    }

    @Test
    fun twoWeeksBack() {
        val shown = page(TWO_WEEK_GRID)
        assertEquals(LocalDate.of(2026, 12, 6), shown.days.first())
        assertEquals(LocalDate.of(2026, 12, 19), shown.days.last())
        val back = page(TWO_WEEK_GRID, CalendarWidgetState.paged(shown, -1).touched(at("09:00")))
        assertEquals(LocalDate.of(2026, 11, 22), back.days.first())
        assertEquals(LocalDate.of(2026, 12, 5), back.days.last())
    }

    @Test
    fun eachLayoutPagesByItsOwnStep() {
        fun firstDayAfterNext(layout: CalendarWidgetLayout) =
            page(layout, CalendarWidgetState.paged(page(layout), +1).touched(at("09:00"))).days.first()
        assertEquals(LocalDate.of(2026, 12, 27), firstDayAfterNext(MONTH_GRID)) // January 2027's grid
        assertEquals(LocalDate.of(2026, 12, 27), firstDayAfterNext(MONTH_AGENDA))
        assertEquals(LocalDate.of(2026, 12, 13), firstDayAfterNext(WEEK_AGENDA))
        assertEquals(LocalDate.of(2026, 12, 20), firstDayAfterNext(TWO_WEEK_GRID))
    }

    @Test
    fun weekStripSelectionMovesWithThePage() {
        val picked = CalendarWidgetState.selected(page(WEEK_AGENDA), LocalDate.of(2026, 12, 10))
        val next = CalendarWidgetState.paged(page(WEEK_AGENDA, picked.touched(at("09:00"))), +1)
        assertEquals(LocalDate.of(2026, 12, 17), next.selected)
    }

    @Test
    fun monthGridShowsOnlyTheWeeksHoldingTheMonth() {
        // February 2026 starts on a Sunday and has 28 days: exactly 4 rows with a Sunday start.
        val feb = page(MONTH_GRID, StoredCalendarWidgetState(LocalDate.of(2026, 2, 1), null, millis(at("09:00"))))
        assertEquals(4, feb.weeks.size)
        // December 2026 needs 5 rows (Nov 29 .. Jan 2); the Calendar tab always draws 6.
        assertEquals(5, page(MONTH_GRID).weeks.size)
        assertEquals(LocalDate.of(2026, 11, 29), page(MONTH_GRID).days.first())
        assertEquals(LocalDate.of(2027, 1, 2), page(MONTH_GRID).days.last())
        assertEquals(6, CalendarRange.rowsFor(MONTH_GRID.view))
        // May 2026 starts on a Friday and has 31 days: 6 rows.
        val may = page(MONTH_GRID, StoredCalendarWidgetState(LocalDate.of(2026, 5, 1), null, millis(at("09:00"))))
        assertEquals(6, may.weeks.size)
    }

    // Widget Today button

    @Test
    fun todayHiddenOnTheCurrentRange() {
        CalendarWidgetLayout.entries.forEach { assertFalse("$it", page(it).showToday) }
    }

    @Test
    fun todayShownWhenPagedAway() {
        CalendarWidgetLayout.entries.forEach { layout ->
            val away = page(layout, CalendarWidgetState.paged(page(layout), +1).touched(at("09:00")))
            assertTrue("$layout", away.showToday)
        }
    }

    @Test
    fun todayShownForASelectedPastDayAndTappingItSelectsToday() {
        val yesterday = today.minusDays(1)
        val picked = page(WEEK_AGENDA, CalendarWidgetState.selected(page(WEEK_AGENDA), yesterday).touched(at("09:00")))
        assertEquals(yesterday, picked.selected)
        assertTrue(picked.showToday)
        // The Today action clears the widget's state.
        val afterToday = page(WEEK_AGENDA, StoredCalendarWidgetState())
        assertEquals(today, afterToday.selected)
        assertTrue(today in afterToday.range)
        assertFalse(afterToday.showToday)
    }

    @Test
    fun gridLayoutsIgnoreTheSelectionForTheTodayButton() {
        val picked = StoredCalendarWidgetState(today, today.minusDays(1), millis(at("09:00")))
        assertFalse(page(MONTH_GRID, picked).showToday)
        assertTrue(page(MONTH_AGENDA, picked).showToday)
    }

    @Test
    fun monthTodayButtonFollowsTheMonthNotTheGridsFillerDays() {
        // January 2027's grid starts on Dec 27, but it's still January: Today shows on Dec 30.
        val dec30 = LocalDate.of(2026, 12, 30)
        val jan = StoredCalendarWidgetState(LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 1), millis(at("09:00", dec30)))
        val shown = page(MONTH_GRID, jan, at("09:00", dec30))
        assertTrue(dec30 in shown.days)
        assertTrue(shown.showToday)
    }

    // Snap back to today

    @Test
    fun snapBackAfterIdle() {
        val paged = StoredCalendarWidgetState(LocalDate.of(2027, 2, 1), LocalDate.of(2027, 2, 1), millis(at("09:00")))
        assertEquals(YearMonth.of(2027, 2), page(MONTH_GRID, paged, at("09:04:59")).range.month)
        val snapped = page(MONTH_GRID, paged, at("09:05"))
        assertEquals(YearMonth.of(2026, 12), snapped.range.month)
        assertEquals(today, snapped.selected)
    }

    @Test
    fun tappingRestartsTheWait() {
        val first = CalendarWidgetState.paged(page(MONTH_GRID, now = at("09:00")), +1).touched(at("09:00"))
        val second = CalendarWidgetState.paged(page(MONTH_GRID, first, at("09:04")), +1).touched(at("09:04"))
        assertEquals(YearMonth.of(2027, 2), page(MONTH_GRID, second, at("09:06")).range.month)
        assertEquals(YearMonth.of(2026, 12), page(MONTH_GRID, second, at("09:09")).range.month)
    }

    @Test
    fun midnight() {
        // Dec 8 (today) selected in the current week, then the date changes.
        val selectedLate = StoredCalendarWidgetState(today, today, millis(at("23:58")))
        val afterMidnight = page(WEEK_AGENDA, selectedLate, at("00:01", today.plusDays(1)))
        assertEquals(LocalDate.of(2026, 12, 9), afterMidnight.today)
        assertEquals(LocalDate.of(2026, 12, 9), afterMidnight.selected)
        assertFalse(afterMidnight.showToday)
    }

    @Test
    fun aTapStampedInTheFutureSnapsBack() {
        val clockWentBack = StoredCalendarWidgetState(LocalDate.of(2027, 2, 1), null, millis(at("09:10")))
        assertEquals(YearMonth.of(2026, 12), page(MONTH_GRID, clockWentBack, at("09:00")).range.month)
    }

    @Test
    fun nextMidnightIsWhenTheDateChanges() {
        assertEquals(Duration.ofMinutes(2), CalendarWidgetState.untilNextMidnight(at("23:58")))
        assertEquals(Duration.ofHours(24), CalendarWidgetState.untilNextMidnight(at("00:00")))
    }

    // Widget week start

    private fun firstDayFor(weekStart: WeekStart, system: DayOfWeek = DayOfWeek.SUNDAY) =
        CalendarRange.firstDay(weekStart, system)

    @Test
    fun sundayStart() {
        val first = firstDayFor(WeekStart.SUNDAY, system = DayOfWeek.MONDAY)
        CalendarWidgetLayout.entries.forEach { layout ->
            page(layout, firstDay = first).weeks.forEach { assertEquals("$layout", DayOfWeek.SUNDAY, it.first().dayOfWeek) }
        }
    }

    @Test
    fun mondayStart() {
        val first = firstDayFor(WeekStart.MONDAY)
        CalendarWidgetLayout.entries.forEach { layout ->
            page(layout, firstDay = first).weeks.forEach { assertEquals("$layout", DayOfWeek.MONDAY, it.first().dayOfWeek) }
        }
        assertEquals(DayOfWeek.MONDAY, WeekStart.weekdays(first).first())
    }

    @Test
    fun systemDefaultInASaturdayRegion() {
        val first = firstDayFor(WeekStart.SYSTEM, system = DayOfWeek.SATURDAY)
        CalendarWidgetLayout.entries.forEach { layout ->
            page(layout, firstDay = first).weeks.forEach { assertEquals("$layout", DayOfWeek.SATURDAY, it.first().dayOfWeek) }
        }
        // The week strip still contains today.
        assertTrue(today in page(WEEK_AGENDA, firstDay = first).days)
    }

    @Test
    fun settingChangedRedrawsRowsOnTheNewDay() {
        val sunday = page(TWO_WEEK_GRID, firstDay = firstDayFor(WeekStart.SUNDAY))
        val monday = page(TWO_WEEK_GRID, firstDay = firstDayFor(WeekStart.MONDAY))
        assertEquals(LocalDate.of(2026, 12, 6), sunday.days.first())
        assertEquals(LocalDate.of(2026, 12, 7), monday.days.first())
    }
}
