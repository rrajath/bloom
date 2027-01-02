package com.rrajath.grove.ui.agenda.calendar

import com.rrajath.grove.org.OrgTimestamp
import com.rrajath.grove.org.firstOccurrenceOnOrAfter
import com.rrajath.grove.org.hourStartsOn
import com.rrajath.grove.org.occursBetween
import com.rrajath.grove.org.repeats
import com.rrajath.grove.search.NoteMeta
import com.rrajath.grove.ui.components.orgInlinePlainText
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/**
 * Places headings on calendar days the way a person writes on a paper
 * calendar: on the SCHEDULED date, the DEADLINE date and every day an active
 * timestamp covers, exactly as stored. Nothing carries over, overdue status
 * changes nothing, and delay cookies are ignored. Repeating stamps add their
 * occurrences from today on (never the missed ones between the stored date and
 * today); done headings show their stored dates only, and only when
 * `showDone` is on.
 *
 * These are deliberately not the list Agenda's rules (`AgendaBuckets`), which
 * carry over, delay and preview repeats differently.
 */
object CalendarProjection {

    /**
     * Every entry on the contiguous [days], grouped by day and sorted with
     * [CalendarEntry.ORDER]. Days without entries are absent from the map.
     *
     * [allHourStarts] picks how an hour repeater (`+4h`) lands on a day: one
     * entry per start (the Week time grid) or a single entry at the day's first
     * start (Month and 2 Weeks).
     */
    fun entries(
        notes: List<NoteMeta>,
        days: List<LocalDate>,
        today: LocalDate,
        showDone: Boolean,
        allHourStarts: Boolean = false,
    ): Map<LocalDate, List<CalendarEntry>> {
        if (days.isEmpty()) return emptyMap()
        return entries(notes, days.first(), days.last(), today, showDone, allHourStarts)
    }

    /** [entries] over [from]..[to] inclusive. */
    fun entries(
        notes: List<NoteMeta>,
        from: LocalDate,
        to: LocalDate,
        today: LocalDate,
        showDone: Boolean,
        allHourStarts: Boolean = false,
    ): Map<LocalDate, List<CalendarEntry>> {
        val byDay = HashMap<LocalDate, MutableList<CalendarEntry>>()
        val window = Window(from, to, today, allHourStarts)
        for (note in notes) {
            if (note.isDoneKeyword && !showDone) continue
            note.scheduledTs?.let { window.project(note, it, CalendarKind.SCHEDULED, byDay) }
            note.deadlineTs?.let { window.project(note, it, CalendarKind.DEADLINE, byDay) }
            note.activeTimestamps.forEach { window.project(note, it, CalendarKind.ACTIVE, byDay) }
        }
        return byDay.mapValues { (_, list) -> dedupe(list).sortedWith(CalendarEntry.ORDER) }
    }

    /** Drops an active-timestamp entry when its heading is already scheduled or due that day, and exact repeats. */
    private fun dedupe(list: List<CalendarEntry>): List<CalendarEntry> {
        val planned = list.asSequence()
            .filter { it.kind != CalendarKind.ACTIVE }
            .mapTo(HashSet()) { it.fileName to it.lineIndex }
        return list.filter { it.kind != CalendarKind.ACTIVE || (it.fileName to it.lineIndex) !in planned }.distinct()
    }

    private class Window(
        val from: LocalDate,
        val to: LocalDate,
        val today: LocalDate,
        val allHourStarts: Boolean,
    ) {
        /** One markup-stripped title per heading, shared by all its occurrences. */
        private val plainTitles = HashMap<String, String>()

        fun project(note: NoteMeta, ts: OrgTimestamp, kind: CalendarKind, out: MutableMap<LocalDate, MutableList<CalendarEntry>>) {
            if (!ts.active) return
            val span = ts.rangeEnd?.let { ChronoUnit.DAYS.between(ts.date, it).coerceAtLeast(0) } ?: 0L
            // Cheap pre-filter: any occurrence starting early enough to reach the window,
            // stored or projected. Widened by the span because an hour repeater's
            // occurrenceCovering only looks at start days, not the days a range covers.
            if (!ts.occursBetween(from.minusDays(span), to)) return
            val done = note.isDoneKeyword
            occurrence(note, ts, kind, ts.date, span, isRepeat = false, out)
            if (!ts.repeats || done) return
            // Only occurrences starting today or later, never the missed ones in between.
            val lower = maxOf(today, ts.date.plusDays(1), from.minusDays(span))
            var start = ts.firstOccurrenceOnOrAfter(lower)
            while (start != null && !start.isAfter(to)) {
                occurrence(note, ts, kind, start, span, isRepeat = true, out)
                start = ts.firstOccurrenceOnOrAfter(start.plusDays(1))
            }
        }

        private fun occurrence(
            note: NoteMeta,
            ts: OrgTimestamp,
            kind: CalendarKind,
            start: LocalDate,
            span: Long,
            isRepeat: Boolean,
            out: MutableMap<LocalDate, MutableList<CalendarEntry>>,
        ) {
            fun entry(startTime: LocalTime?, end: LocalTime?, label: AllDayLabel, repeat: Boolean) = CalendarEntry(
                fileName = note.fileName,
                lineIndex = note.lineIndex,
                title = note.title,
                kind = kind,
                isDone = note.isDoneKeyword,
                isRepeat = repeat,
                start = startTime,
                end = end,
                allDayLabel = label,
                plainTitle = plainTitles.getOrPut(note.title) { orgInlinePlainText(OrgTimestamp.stripActive(note.title)) },
            )

            if (span > 0) {
                val last = start.plusDays(span)
                var day = maxOf(start, from)
                val stop = minOf(last, to)
                while (!day.isAfter(stop)) {
                    val label = when {
                        day == start && ts.time != null -> AllDayLabel.StartOnly(ts.time)
                        day == last && ts.endTime != null -> AllDayLabel.EndOnly(ts.endTime)
                        else -> AllDayLabel.None
                    }
                    out.getOrPut(day) { ArrayList() } += entry(null, null, label, isRepeat)
                    day = day.plusDays(1)
                }
                return
            }
            if (start.isBefore(from) || start.isAfter(to)) return
            for ((i, time) in startsOn(ts, start, isRepeat, note.isDoneKeyword).withIndex()) {
                out.getOrPut(start) { ArrayList() } += entry(time, endFor(ts, time), AllDayLabel.None, isRepeat || i > 0)
            }
        }

        /**
         * The start times one occurrence on [day] contributes. A plain stamp has
         * its own time (null when untimed). An hour repeater has its hourly starts
         * on that day ([hourStartsOn]): all of them for the Week grid, else the
         * first. On the stored day the later starts are occurrences too, so they
         * only show when that day is today or later and the heading is open.
         */
        private fun startsOn(ts: OrgTimestamp, day: LocalDate, isRepeat: Boolean, done: Boolean): List<LocalTime?> {
            val hourly = ts.repeats && ts.repeater?.unit == 'h'
            if (!hourly) return listOf(ts.time)
            val starts = ts.hourStartsOn(day)
            if (!isRepeat) {
                val showAll = allHourStarts && !done && !day.isBefore(today)
                return if (showAll && starts.isNotEmpty()) starts else listOf(ts.time)
            }
            if (starts.isEmpty()) return emptyList()
            return if (allHourStarts) starts else listOf(starts.first())
        }

        /**
         * The end time for an occurrence starting at [start]: the stamp's own
         * duration moved to that start, clamped to the end of the day when it would
         * run past midnight (an inverted same-day range such as `23:00-01:00`).
         */
        private fun endFor(ts: OrgTimestamp, start: LocalTime?): LocalTime? {
            val storedStart = ts.time ?: return null
            val storedEnd = ts.endTime ?: return null
            if (start == null) return null
            if (storedEnd.isBefore(storedStart)) return LocalTime.MAX
            val minutes = Duration.between(storedStart, storedEnd).toMinutes()
            val endOfDay = Duration.between(start, LocalTime.MAX).toMinutes()
            return if (minutes > endOfDay) LocalTime.MAX else start.plusMinutes(minutes)
        }
    }
}
