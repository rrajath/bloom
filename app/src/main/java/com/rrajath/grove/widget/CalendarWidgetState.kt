package com.rrajath.grove.widget

import com.rrajath.grove.settings.AgendaCalendarView
import com.rrajath.grove.ui.agenda.calendar.CalendarRange
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime

/**
 * The four home-screen calendar widgets (mockup `internal/calendar-view/widgets.html`).
 * [view] is the Calendar tab view a tap into the app opens, and sets the paging step.
 * [hasDayList] layouts select a day in the widget and list its items below the grid.
 */
enum class CalendarWidgetLayout(val storageKey: String, val view: AgendaCalendarView, val hasDayList: Boolean) {
    /** W1: a full month of tall cells holding mini pills. */
    MONTH_GRID("month_grid", AgendaCalendarView.MONTH, hasDayList = false),

    /** W2: a compact month of dot cells over the selected day's list. */
    MONTH_AGENDA("month_agenda", AgendaCalendarView.MONTH, hasDayList = true),

    /** W3: a 7-day strip of dot pills over the selected day's list. */
    WEEK_AGENDA("week_agenda", AgendaCalendarView.WEEK, hasDayList = true),

    /** W4: 14 days of mini pills with times. */
    TWO_WEEK_GRID("two_week_grid", AgendaCalendarView.TWO_WEEKS, hasDayList = false),
    ;

    companion object {
        fun fromStorage(raw: String?): CalendarWidgetLayout? = entries.firstOrNull { it.storageKey == raw }
    }
}

/**
 * What one placed widget has stored in its Glance state: the page it was moved
 * to, the day picked in it, and when the user last did either. Every field is
 * null for a widget nobody has touched (or one that snapped back).
 */
data class StoredCalendarWidgetState(
    val anchor: LocalDate? = null,
    val selected: LocalDate? = null,
    val touchedAtMillis: Long? = null,
)

/**
 * The page a widget shows: [anchor]'s range for [layout], with [selected] picked
 * (agenda layouts only), weeks starting on [firstDay].
 */
data class CalendarWidgetPage(
    val layout: CalendarWidgetLayout,
    val anchor: LocalDate,
    val selected: LocalDate,
    val firstDay: DayOfWeek,
    val today: LocalDate,
) {
    /** The Calendar tab's range for this page: its start, rows and in-range rule. */
    val range: CalendarRange = CalendarRange(layout.view, anchor, firstDay)

    /**
     * Every visible day, in week rows of 7. Month layouts show only the weeks
     * that hold a day of the month (4 to 6 rows, the mockup's `getMonthGridDays`),
     * unlike the Calendar tab's fixed 6.
     */
    val days: List<LocalDate> = when (layout.view) {
        AgendaCalendarView.MONTH -> range.weeks.filter { week -> week.any { YearMonth.from(it) == range.month } }.flatten()
        AgendaCalendarView.WEEK, AgendaCalendarView.TWO_WEEKS -> range.days
    }

    val weeks: List<List<LocalDate>> get() = days.chunked(7)

    /**
     * Whether the Today button shows: the range leaves out today (in month
     * layouts, a different month is showing), or an agenda layout has another
     * day selected.
     */
    val showToday: Boolean = !range.isInRange(today) || (layout.hasDayList && selected != today)
}

/** Pure paging, day selection and snap-back rules for the calendar widgets. */
object CalendarWidgetState {

    /** How long a paged or day-picked widget waits after its last tap before showing today again. */
    val SNAP_BACK: Duration = Duration.ofMinutes(5)

    /**
     * The page to draw for [stored] at [now]. Today's page with today selected
     * when nothing is stored, when the last tap was [SNAP_BACK] or more ago (or
     * is in the future, after a clock change), or when it was on an earlier date.
     * Running this on every draw keeps a widget drawn late (after process death,
     * a launcher rebind or a missed snap-back job) from showing a stale page.
     */
    fun resolve(
        stored: StoredCalendarWidgetState,
        now: ZonedDateTime,
        firstDay: DayOfWeek,
        layout: CalendarWidgetLayout,
    ): CalendarWidgetPage {
        val today = now.toLocalDate()
        val anchor = stored.anchor
        val touchedAt = stored.touchedAtMillis
        return if (anchor != null && touchedAt != null && isFresh(touchedAt, now)) {
            CalendarWidgetPage(layout, anchor, stored.selected ?: today, firstDay, today)
        } else {
            CalendarWidgetPage(layout, today, today, firstDay, today)
        }
    }

    private fun isFresh(touchedAtMillis: Long, now: ZonedDateTime): Boolean {
        val elapsed = now.toInstant().toEpochMilli() - touchedAtMillis
        if (elapsed < 0 || elapsed >= SNAP_BACK.toMillis()) return false
        val touchedDay = Instant.ofEpochMilli(touchedAtMillis).atZone(now.zone).toLocalDate()
        return !touchedDay.isBefore(now.toLocalDate())
    }

    /**
     * [page] moved [delta] pages: a month for the month layouts (anchored and
     * selected on the new month's 1st, as the mockup does), a week for the Week
     * strip and two weeks for the 2-week grid (the selection moves with it).
     */
    fun paged(page: CalendarWidgetPage, delta: Int): StoredCalendarWidgetState {
        val steps = delta.toLong()
        return when (page.layout.view) {
            AgendaCalendarView.MONTH -> {
                val first = page.anchor.withDayOfMonth(1).plusMonths(steps)
                StoredCalendarWidgetState(first, first)
            }
            AgendaCalendarView.WEEK, AgendaCalendarView.TWO_WEEKS -> StoredCalendarWidgetState(
                CalendarRange.shift(page.anchor, page.layout.view, steps),
                CalendarRange.shift(page.selected, page.layout.view, steps),
            )
        }
    }

    /** [page] with [day] selected; the visible range stays, even for a dimmed outside-month day. */
    fun selected(page: CalendarWidgetPage, day: LocalDate): StoredCalendarWidgetState =
        StoredCalendarWidgetState(page.anchor, day)

    /** Time from [now] to the next local midnight, when every calendar widget redraws for the new date. */
    fun untilNextMidnight(now: ZonedDateTime): Duration =
        Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay(now.zone))
}
