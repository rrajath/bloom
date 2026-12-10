package com.rrajath.grove.ui.search

import com.rrajath.grove.R
import com.rrajath.grove.ui.util.UiText
import com.rrajath.grove.org.OrgTimestamp
import com.rrajath.grove.org.occurrenceCovering
import com.rrajath.grove.org.repeats
import com.rrajath.grove.search.NoteMeta
import com.rrajath.grove.search.QueryMatcher
import com.rrajath.grove.ui.agenda.AgendaBuckets
import java.time.LocalDate
import java.time.LocalTime

/**
 * Search's `ad.N` view (Orgzly's agenda): the matched notes laid out by day
 * instead of by notebook. Pure, so the placement rules are JVM-testable; the
 * ViewModel maps each [Entry] to a result row.
 *
 * Placement follows the Agenda screen's rule for planned headings
 * ([AgendaBuckets.whenDate]): one day per heading, its SCHEDULED date, else
 * its DEADLINE. The one difference is a SCHEDULED date past the window: the
 * heading then lands on its DEADLINE instead, since that is what put it in
 * the window. A missed DEADLINE goes to [OVERDUE_KEY] whatever the SCHEDULED
 * date, and a past SCHEDULED date with no missed deadline is carried onto
 * today, after today's own entries, oldest first (issue #116). Events (bare
 * active timestamps) are separate entries on every window day they cover,
 * and never overdue. Within a day, timed entries come first in time order,
 * then untimed ones, each by title. Days with nothing on them are left out.
 */
internal object SearchAgenda {

    const val OVERDUE_KEY = "overdue"

    /**
     * One placement of a note: its planned day or one day of an event. [event]
     * is the active timestamp that put an event entry on its day; null for a
     * planned heading.
     */
    data class Entry(val note: NoteMeta, val time: LocalTime?, val event: OrgTimestamp? = null)

    data class Day(
        /** [OVERDUE_KEY], or the ISO date: stable across recompositions. */
        val key: String,
        val label: UiText,
        val entries: List<Entry>,
    ) {
        /** The day this section is, or null for the overdue section. */
        val date: LocalDate? get() = if (key == OVERDUE_KEY) null else LocalDate.parse(key)
    }

    fun build(notes: List<NoteMeta>, today: LocalDate, days: Int): List<Day> {
        val horizon = QueryMatcher.agendaHorizon(today, days)
        val overdue = mutableListOf<Pair<LocalDate, Entry>>()
        val carried = mutableListOf<Pair<LocalDate, Entry>>()
        val byDay = sortedMapOf<LocalDate, MutableList<Entry>>()

        for (note in notes) {
            val deadline = note.deadlineDate
            if (deadline != null && deadline.isBefore(today)) {
                overdue += deadline to Entry(note, note.deadlineTime)
            } else {
                planned(note, horizon)?.let { (day, time) ->
                    val entry = Entry(note, time)
                    if (day.isBefore(today)) carried += day to entry
                    else byDay.getOrPut(day) { mutableListOf() } += entry
                }
            }
            for (ts in note.activeTimestamps) {
                var day = maxOf(ts.date, today)
                // A repeating stamp recurs through the whole window; a plain one stops at its own end.
                val last = if (ts.repeats) horizon else minOf(ts.rangeEnd ?: ts.date, horizon)
                while (!day.isAfter(last)) {
                    val start = ts.occurrenceCovering(day)
                    if (start != null) {
                        // A ranged event's time belongs to each occurrence's first day only.
                        byDay.getOrPut(day) { mutableListOf() } += Entry(note, ts.time.takeIf { day == start }, event = ts)
                    }
                    day = day.plusDays(1)
                }
            }
        }

        val out = mutableListOf<Day>()
        if (overdue.isNotEmpty()) {
            val sorted = overdue.sortedWith(
                compareBy<Pair<LocalDate, Entry>> { it.first }.thenBy { it.second.note.title.lowercase() },
            )
            out += Day(OVERDUE_KEY, UiText.res(R.string.agenda_section_overdue), sorted.map { it.second })
        }
        if (carried.isNotEmpty()) byDay.getOrPut(today) { mutableListOf() }
        val carriedSorted = carried.sortedWith(
            compareBy<Pair<LocalDate, Entry>> { it.first }.thenBy { it.second.note.title.lowercase() },
        ).map { it.second }
        byDay.forEach { (day, entries) ->
            val trailing = if (day == today) carriedSorted else emptyList()
            out += Day(day.toString(), label(day, today), entries.sortedWith(BY_TIME) + trailing)
        }
        return out
    }

    /** The planned day and time a heading lands on, or null when it has none in reach. */
    private fun planned(note: NoteMeta, horizon: LocalDate): Pair<LocalDate, LocalTime?>? {
        note.scheduledDate?.takeIf { !it.isAfter(horizon) }?.let { return it to note.scheduledTime }
        note.deadlineDate?.takeIf { !it.isAfter(horizon) }?.let { return it to note.deadlineTime }
        return null
    }

    /** Agenda's day label, with the date added to a near day so the header always names it. */
    private fun label(day: LocalDate, today: LocalDate): UiText {
        val base = AgendaBuckets.dayLabel(day, today)
        return if (AgendaBuckets.dayLabelHasDate(day, today)) base
        else UiText.res(R.string.agenda_day_with_date, base, day.format(AgendaBuckets.SHORT_DATE))
    }

    /** Timed first by time (untimed sort as [LocalTime.MAX]), then by title. */
    private val BY_TIME: Comparator<Entry> =
        compareBy<Entry> { it.time ?: LocalTime.MAX }.thenBy { it.note.title.lowercase() }
}
