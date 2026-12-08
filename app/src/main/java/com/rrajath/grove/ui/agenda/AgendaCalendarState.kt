package com.rrajath.grove.ui.agenda

import androidx.compose.runtime.Immutable
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.search.NoteMeta
import com.rrajath.grove.settings.AgendaCalendarView
import com.rrajath.grove.settings.AgendaCalendarWeekColumns
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.WeekStart
import com.rrajath.grove.ui.agenda.calendar.CalendarEntry
import com.rrajath.grove.ui.agenda.calendar.CalendarProjection
import com.rrajath.grove.ui.agenda.calendar.CalendarRange
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import java.time.DayOfWeek
import java.time.LocalDate

/** What the Calendar tab draws: the visible range, today, and each day's entries. */
@Immutable
data class CalendarUiState(
    val range: CalendarRange,
    val today: LocalDate,
    val weekColumns: AgendaCalendarWeekColumns,
    val showDone: Boolean,
    /** Entries per visible day, already ordered by [CalendarEntry.ORDER]; empty days are absent. */
    val entries: ImmutableMap<LocalDate, ImmutableList<CalendarEntry>>,
) {
    val view: AgendaCalendarView get() = range.view
    val anchor: LocalDate get() = range.anchor
}

/**
 * The only settings the Calendar tab reads. Mapped from every settings emission
 * and passed through `distinctUntilChanged`, so a Today/Upcoming lever or any
 * unrelated preference never rebuilds the calendar.
 */
internal data class CalendarPrefs(
    val view: AgendaCalendarView,
    val weekStart: WeekStart,
    val showDone: Boolean,
    val weekColumns: AgendaCalendarWeekColumns,
) {
    constructor(s: GroveSettings) : this(
        s.agendaCalendarView, s.weekStart, s.agendaCalendarShowDone, s.agendaCalendarWeekColumns,
    )
}

/** One emission of the planned-notes index, numbered so a cache can key on it without comparing lists. */
internal class NotesSnapshot(val version: Long, val notes: List<NoteMeta>)

/**
 * Builds [CalendarUiState]s and keeps the last [capacity] projected ranges, so
 * paging back, or switching Month → Week → Month, reuses work. A new notes
 * emission or keyword set drops everything: those are the inputs a cached
 * range can't see.
 */
internal class CalendarStateBuilder(private val capacity: Int = 12) {

    private data class Key(
        val view: AgendaCalendarView,
        val start: LocalDate,
        val end: LocalDate,
        val today: LocalDate,
        val showDone: Boolean,
        val notesVersion: Long,
    )

    private val cache = object : LinkedHashMap<Key, ImmutableMap<LocalDate, ImmutableList<CalendarEntry>>>(16, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<Key, ImmutableMap<LocalDate, ImmutableList<CalendarEntry>>>,
        ): Boolean = size > capacity
    }
    private var keywords: OrgKeywords? = null
    private var notesVersion = -1L

    /** How many ranges were actually projected (cache misses); read by tests. */
    var projections = 0
        private set

    /** How many states were built, cache hits included; read by tests. */
    var builds = 0
        private set

    @Synchronized
    fun build(
        notes: NotesSnapshot,
        kw: OrgKeywords,
        prefs: CalendarPrefs,
        anchor: LocalDate,
        today: LocalDate,
        systemFirstDay: DayOfWeek,
    ): CalendarUiState {
        builds++
        if (kw != keywords || notes.version != notesVersion) {
            cache.clear()
            keywords = kw
            notesVersion = notes.version
        }
        val range = CalendarRange(prefs.view, anchor, CalendarRange.firstDay(prefs.weekStart, systemFirstDay))
        val key = Key(range.view, range.start, range.end, today, prefs.showDone, notes.version)
        val entries = cache.getOrPut(key) {
            projections++
            CalendarProjection.entries(
                notes.notes, range.days, today, prefs.showDone,
                // The Week time grid draws every start of an hour repeater; the grids draw one pill a day.
                allHourStarts = range.view == AgendaCalendarView.WEEK,
            ).mapValues { (_, list) -> list.toImmutableList() }.toImmutableMap()
        }
        return CalendarUiState(range, today, prefs.weekColumns, prefs.showDone, entries)
    }
}
