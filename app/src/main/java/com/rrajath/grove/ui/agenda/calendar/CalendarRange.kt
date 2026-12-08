package com.rrajath.grove.ui.agenda.calendar

import com.rrajath.grove.settings.AgendaCalendarView
import com.rrajath.grove.settings.WeekStart
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters

/**
 * The days one calendar view shows around [anchor]: 6 week rows for Month
 * (always 6, so cell heights never jump between months), 2 for 2 Weeks, 1 for
 * Week. Every row starts on [firstDay]. Pure date math: no Compose, no Android.
 */
data class CalendarRange(
    val view: AgendaCalendarView,
    val anchor: LocalDate,
    val firstDay: DayOfWeek,
) {
    /** The first visible day: the [firstDay] on or before the month's 1st (Month) or the anchor (Week, 2 Weeks). */
    val start: LocalDate = when (view) {
        AgendaCalendarView.MONTH -> anchor.withDayOfMonth(1)
        AgendaCalendarView.WEEK, AgendaCalendarView.TWO_WEEKS -> anchor
    }.with(TemporalAdjusters.previousOrSame(firstDay))

    val rows: Int = rowsFor(view)

    /** The last visible day, inclusive. */
    val end: LocalDate = start.plusDays(rows * 7L - 1)

    /** Every visible day in order, [rows] x 7. */
    val days: List<LocalDate> = List(rows * 7) { start.plusDays(it.toLong()) }

    /** The visible days as week rows. */
    val weeks: List<List<LocalDate>> get() = days.chunked(7)

    /** The month a Month range shows; the anchor's month for the other views. */
    val month: YearMonth = YearMonth.from(anchor)

    /** Whether [day] is one of the visible days. */
    operator fun contains(day: LocalDate): Boolean = !day.isBefore(start) && !day.isAfter(end)

    /**
     * Whether [day] counts as part of the range rather than filler: in Month,
     * only the shown month's days (the rest are dimmed); in Week and 2 Weeks,
     * every visible day.
     */
    fun isInRange(day: LocalDate): Boolean = when (view) {
        AgendaCalendarView.MONTH -> YearMonth.from(day) == month
        AgendaCalendarView.WEEK, AgendaCalendarView.TWO_WEEKS -> day in this
    }

    /** The range [steps] pages away (negative pages back), keeping [firstDay]. */
    fun shift(steps: Long): CalendarRange = copy(anchor = shift(anchor, view, steps))

    companion object {
        fun rowsFor(view: AgendaCalendarView): Int = when (view) {
            AgendaCalendarView.MONTH -> 6
            AgendaCalendarView.TWO_WEEKS -> 2
            AgendaCalendarView.WEEK -> 1
        }

        /** [anchor] moved by [steps] pages: a month in Month, two weeks in 2 Weeks, a week in Week. */
        fun shift(anchor: LocalDate, view: AgendaCalendarView, steps: Long): LocalDate = when (view) {
            AgendaCalendarView.MONTH -> anchor.plusMonths(steps)
            AgendaCalendarView.TWO_WEEKS -> anchor.plusWeeks(2 * steps)
            AgendaCalendarView.WEEK -> anchor.plusWeeks(steps)
        }

        /**
         * The first day of the week from Settings › Agenda › Start of week. Callers
         * pass `systemFirstDayOfWeek()` (ui/components/FirstDayOfWeek.kt), the same
         * resolver the Settings screen labels "System default (day)" with, so the
         * calendar and the setting can never disagree.
         */
        fun firstDay(weekStart: WeekStart, systemFirstDay: DayOfWeek): DayOfWeek = weekStart.resolve(systemFirstDay)
    }
}
