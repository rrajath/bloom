package com.rrajath.grove.ui.agenda.calendar

import com.rrajath.grove.org.OrgTimestamp
import com.rrajath.grove.ui.components.orgInlinePlainText
import com.rrajath.grove.ui.components.textStartsRtl
import java.time.LocalTime

/** Which date on the heading put an entry on a day. */
enum class CalendarKind {
    SCHEDULED,
    DEADLINE,

    /** A bare active timestamp in the heading's body. */
    ACTIVE,
    ;

    /** Untimed entries sort deadlines first, then scheduled, then active timestamps. */
    val untimedRank: Int
        get() = when (this) {
            DEADLINE -> 0
            SCHEDULED -> 1
            ACTIVE -> 2
        }
}

/**
 * The time an all-day entry of a multi-day range shows: the start time on the
 * range's first day, the end time on its last, nothing in between or for an
 * untimed range.
 */
sealed interface AllDayLabel {
    data class StartOnly(val time: LocalTime) : AllDayLabel

    data class EndOnly(val time: LocalTime) : AllDayLabel

    data object None : AllDayLabel
}

/**
 * One heading placed on one calendar day. Timed when [start] is set; a
 * multi-day range is untimed on every day and carries its time in
 * [allDayLabel]. [end] is [LocalTime.MAX] when a same-day range runs past
 * midnight (`23:00-01:00`): it is clamped to the end of that day.
 *
 * [plainTitle] is [title] with its org markup stripped. The projection builds it
 * off the main thread, because pills, cell fitting and TalkBack text all need it
 * and stripping markup on every page turn stalled the Month pager.
 */
data class CalendarEntry(
    val fileName: String,
    val lineIndex: Int,
    val title: String,
    val kind: CalendarKind,
    val isDone: Boolean,
    val isRepeat: Boolean,
    val start: LocalTime?,
    val end: LocalTime?,
    val allDayLabel: AllDayLabel = AllDayLabel.None,
    val plainTitle: String = orgInlinePlainText(OrgTimestamp.stripActive(title)),
) {
    val isTimed: Boolean get() = start != null

    /** Whether [plainTitle] reads right-to-left (first strong character). */
    val titleRtl: Boolean = textStartsRtl(plainTitle)

    /** [title] lowercased once for [ORDER], not once per comparison (the sort's main cost). */
    private val titleKey: String = title.lowercase()

    companion object {
        private fun labelRank(l: AllDayLabel): Int = when (l) {
            is AllDayLabel.StartOnly -> 0
            is AllDayLabel.EndOnly -> 1
            AllDayLabel.None -> 2
        }

        private fun labelTime(l: AllDayLabel): LocalTime = when (l) {
            is AllDayLabel.StartOnly -> l.time
            is AllDayLabel.EndOnly -> l.time
            AllDayLabel.None -> LocalTime.MIN
        }

        /**
         * The one order for a day's entries (grid, all-day tray, day sheet): timed
         * before untimed; timed by start; untimed deadline, scheduled, active; then
         * title case-insensitively and line, with the remaining fields as final
         * tie-breakers so the order is total.
         */
        val ORDER: Comparator<CalendarEntry> = compareBy<CalendarEntry> { !it.isTimed }
            .thenBy(nullsLast()) { it.start }
            .thenBy { if (it.isTimed) 0 else it.kind.untimedRank }
            .thenBy { it.titleKey }
            .thenBy { it.lineIndex }
            .thenBy { it.fileName }
            .thenBy { it.kind.untimedRank }
            .thenBy { it.title }
            .thenBy(nullsLast()) { it.end }
            .thenBy { it.isDone }
            .thenBy { it.isRepeat }
            .thenBy { labelRank(it.allDayLabel) }
            .thenBy { labelTime(it.allDayLabel) }
    }
}
