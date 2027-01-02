package com.rrajath.grove.ui.agenda

import android.text.format.DateFormat
import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.AppDispatchers
import com.rrajath.grove.PerfTrace
import com.rrajath.grove.R
import com.rrajath.grove.attach.AttachmentFollow
import com.rrajath.grove.attach.FileRewrite
import com.rrajath.grove.attach.FollowAction
import com.rrajath.grove.attach.rewritesFor
import com.rrajath.grove.clock.ClockFix
import com.rrajath.grove.clock.ClockId
import com.rrajath.grove.clock.ClockResult
import com.rrajath.grove.clock.ClockService
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.data.NoteKey
import com.rrajath.grove.org.CookieRecount
import com.rrajath.grove.traceEmissions
import com.rrajath.grove.ui.agenda.calendar.CalendarEntry
import com.rrajath.grove.ui.agenda.calendar.CalendarKind
import com.rrajath.grove.ui.agenda.calendar.CalendarProjection
import com.rrajath.grove.org.LocalDates
import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.org.OrgHeadline
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.org.OrgMutations
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.org.OrgTimestamp
import com.rrajath.grove.org.PlanningDates
import com.rrajath.grove.org.PlanningKind
import com.rrajath.grove.org.nextRepeatOccurrence
import com.rrajath.grove.org.uiDateLocale
import com.rrajath.grove.search.NoteMeta
import com.rrajath.grove.settings.AgendaCalendarView
import com.rrajath.grove.ui.components.systemFirstDayOfWeek
import com.rrajath.grove.settings.AgendaGrouping
import com.rrajath.grove.settings.AgendaStateFilter
import com.rrajath.grove.settings.AgendaSwipeAction
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.SettingsRepository
import com.rrajath.grove.sync.SyncTrigger
import com.rrajath.grove.ui.clock.ClockAction
import com.rrajath.grove.ui.clock.ClockActions
import com.rrajath.grove.ui.util.UiText
import com.rrajath.grove.ui.util.markedDoneMessage
import com.rrajath.grove.ui.vault.OutlineSnack
import com.rrajath.grove.ui.vault.relocateHeadline
import com.rrajath.grove.vault.restoreUnchanged
import com.rrajath.grove.vault.UndoFile
import com.rrajath.grove.vault.AutoArchive
import com.rrajath.grove.vault.StateChangeResult
import com.rrajath.grove.vault.Vault
import kotlin.math.abs
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit

/** Which theme color one meta chip on an agenda row renders in. */
enum class AgendaMetaTone { NORMAL, MUTED, DANGER, TAG, EVENT }

/**
 * Renders like Read mode's planning chip (`PlanningChip` in `ReadNoteScreen`),
 * minus its pill background: an icon plus colored text instead of plain text.
 * [AgendaMetaIcon.NONE] keeps a meta entry as plain mono text.
 */
enum class AgendaMetaIcon { NONE, CALENDAR, EVENT_DOT }

/** One entry in a row's mono meta strip: the date, a `⚑` deadline, an event day, a time range, `↻` repeater, tags, or the file. */
@Immutable
data class AgendaMeta(val text: UiText, val tone: AgendaMetaTone, val icon: AgendaMetaIcon = AgendaMetaIcon.NONE) {
    /** Text that is data, not copy: a time range, tags, a file name, a repeater. */
    constructor(raw: String, tone: AgendaMetaTone, icon: AgendaMetaIcon = AgendaMetaIcon.NONE) :
        this(UiText.raw(raw), tone, icon)
}

@Immutable
data class AgendaRow(
    val fileName: String,
    val lineIndex: Int,
    val title: String,
    val keyword: String?,
    val isDone: Boolean,
    val priority: String?,
    val meta: ImmutableList<AgendaMeta>,
    /** Prefills the Dates screen for the swipe-to-schedule/deadline actions. */
    val scheduledTs: OrgTimestamp?,
    val deadlineTs: OrgTimestamp?,
    /** Set when a bare active timestamp (an event) is what put this row on this day. */
    val activeTs: OrgTimestamp? = null,
    /** Every active timestamp on the heading, so the Dates screen's ACTIVE tab prefills. */
    val activeTimestamps: ImmutableList<OrgTimestamp> = persistentListOf(),
    /**
     * Set when a future repeat of this SCHEDULED or DEADLINE is what put the row
     * on this day (an Upcoming preview, see [AgendaBuckets.repeatsOn]). The row's
     * actions still run on the heading and its stored stamps.
     */
    val previewKind: PlanningKind? = null,
    /** Closed clocked minutes from the index, for the idle row's quiet logged total. */
    val clockedMinutes: Int = 0,
) {
    /**
     * [title] as the row shows it: without the active stamps a title can carry
     * (`* <2027-01-06 Wed 10:00> Appointment`), which the row's meta already
     * shows. [title] stays the raw heading text that actions relocate by.
     */
    val displayTitle: String = OrgTimestamp.stripActive(title)
}

/**
 * Why a planned row sits on a day other than its stored date: a future repeat
 * of its SCHEDULED/DEADLINE, or a deadline inside its prewarning window
 * (Today's "Due soon").
 */
internal sealed interface RowPlacement {
    data class Repeat(val kind: PlanningKind, val ts: OrgTimestamp) : RowPlacement
    data object DueSoon : RowPlacement

    /**
     * The Calendar's Day Detail sheet: the heading's [entries] on [day], in
     * [CalendarEntry.ORDER]. The row shows the first entry's own time, a
     * deadline marker only when a deadline lands on [day], and its repeater;
     * never a carried-over age or a lateness chip.
     */
    data class CalendarDay(val day: LocalDate, val entries: List<CalendarEntry>) : RowPlacement {
        init {
            require(entries.isNotEmpty()) { "a calendar day row needs at least one entry" }
        }
    }
}

/**
 * A heading with no TODO keyword is an event, not a task: it appears in the
 * agenda only because of a timestamp (a bare active date, SCHEDULED, or
 * DEADLINE) and there is nothing to "complete" — so no checkbox, no Done swipe,
 * and no done circle in the widget. A heading that carries a keyword stays a
 * task even when it also has an active timestamp.
 */
val AgendaRow.isEvent: Boolean get() = keyword == null

/**
 * A keyword-less row's own advanceable repeater, if it has one: SCHEDULED or
 * DEADLINE's repeater when that's what placed the row on this day, or the
 * bare active timestamp's when [AgendaRow.activeTs] is what did (see its own
 * doc). Null for a heading with a keyword (that row's done affordance is the
 * ordinary task checkbox instead) and for a plain event with no repeater at
 * all, which has nothing to advance.
 */
val AgendaRow.repeaterKind: PlanningKind?
    get() = when {
        keyword != null -> null
        activeTs?.repeater != null -> PlanningKind.ACTIVE
        previewKind != null -> previewKind
        scheduledTs?.repeater != null -> PlanningKind.SCHEDULED
        deadlineTs?.repeater != null -> PlanningKind.DEADLINE
        else -> null
    }

/**
 * Whether this row gets a done affordance at all (checkbox + swipe): a real
 * task, or a keyword-less row with a repeater to advance. A plain event
 * ([isEvent] true, [repeaterKind] null) gets neither.
 */
val AgendaRow.hasDoneAffordance: Boolean get() = keyword != null || repeaterKind != null

/** One "Group by" bucket: a stable [key] (list keys), the [label] shown uppercased, its count, and its rows. */
@Immutable
data class AgendaGroup(val key: String, val label: UiText, val count: Int, val rows: ImmutableList<AgendaRow>)

/**
 * The Today/Upcoming/Calendar segmented control. Navigational, so it is not a
 * setting: it lives in the ViewModel's saved state, surviving process death but
 * not a cold start.
 */
enum class AgendaTab { TODAY, UPCOMING, CALENDAR }

data class AgendaUiState(
    /** "Wednesday": the big header line. */
    val headerDay: String = "",
    /** "July 29": the mono sub-line, followed by [todayCount]. */
    val headerDate: String = "",
    val todayCount: Int = 0,
    val tab: AgendaTab = AgendaTab.TODAY,
    val leversOpen: Boolean = false,
    val overdueOpen: Boolean = false,
    val overdue: ImmutableList<AgendaRow> = persistentListOf(),
    val groups: ImmutableList<AgendaGroup> = persistentListOf(),
    val grouping: AgendaGrouping = AgendaGrouping.DATE,
    val stateFilter: AgendaStateFilter = AgendaStateFilter.Open,
    /** The vault's active (todo-type) keywords: one "Show" chip each, between Open and Everything. */
    val activeKeywords: ImmutableList<String> = persistentListOf(),
    val showTags: Boolean = true,
    val showFile: Boolean = false,
    val showTimestamps: Boolean = false,
    val swipeLeftAction: AgendaSwipeAction = AgendaSwipeAction.MARK_DONE,
    val swipeRightAction: AgendaSwipeAction = AgendaSwipeAction.SET_SCHEDULED,
) {
    val overdueCount: Int get() = overdue.size
    val isEmpty: Boolean get() = overdue.isEmpty() && groups.isEmpty()
}

/**
 * Projection of [GroveSettings] onto just the fields [AgendaViewModel] reads, so
 * an unrelated preference write does not trigger a full agenda recompute. All
 * `equals`/`hashCode` via `data class`; used only as a `distinctUntilChangedBy` key.
 */
private data class AgendaPrefs(
    val groupingToday: AgendaGrouping,
    val groupingUpcoming: AgendaGrouping,
    val stateFilterToday: AgendaStateFilter,
    val stateFilterUpcoming: AgendaStateFilter,
    val showTags: Boolean,
    val showFile: Boolean,
    val showTimestamps: Boolean,
    val swipeLeft: AgendaSwipeAction,
    val swipeRight: AgendaSwipeAction,
    val deadlineWarningDays: Int,
    val uiDateLocale: com.rrajath.grove.settings.DateLocalePreference,
) {
    constructor(s: GroveSettings) : this(
        s.agendaGroupingToday,
        s.agendaGroupingUpcoming,
        s.agendaStateFilterToday,
        s.agendaStateFilterUpcoming,
        s.agendaShowTags,
        s.agendaShowFile,
        s.agendaShowTimestamps,
        s.agendaSwipeLeftAction,
        s.agendaSwipeRightAction,
        s.agendaDeadlineWarningDays,
        s.uiDateLocale,
    )
}

/**
 * The settings the Day Detail sheet's rows read ([AgendaViewModel.calendarDayRows]
 * and the row builder it calls), so an unrelated preference write does not
 * rebuild the open sheet. Used only as a `distinctUntilChangedBy` key.
 */
private data class DaySheetPrefs(
    val showDone: Boolean,
    val showTags: Boolean,
    val showFile: Boolean,
    val showTimestamps: Boolean,
    val uiDateLocale: com.rrajath.grove.settings.DateLocalePreference,
) {
    constructor(s: GroveSettings) : this(
        s.agendaCalendarShowDone,
        s.agendaShowTags,
        s.agendaShowFile,
        s.agendaShowTimestamps,
        s.uiDateLocale,
    )
}

/**
 * The "Agenda A · focus" screen from `design/Grove.dc.html`: today's work first,
 * an overdue card above it, and a levers panel that re-buckets the same list by
 * date, priority, tag, or file.
 *
 * An item belongs to exactly one day (its SCHEDULED date if it has one, else
 * its DEADLINE), which is what makes the "Group by · Date" buckets disjoint. A
 * heading that has both shows on its scheduled day with a red `⚑ <date>` chip
 * announcing the deadline, rather than appearing twice.
 *
 * Unlike Search, Agenda also owns a mutation path: the row checkbox toggles
 * done, swipe gestures (configured in Settings § Agenda) set SCHEDULED/DEADLINE
 * or mark done, and the overdue card's "Move to today" rewrites every overdue
 * planning date at once. All of them are undoable while the snackbar is up.
 */
class AgendaViewModel(
    private val settingsRepository: SettingsRepository,
    private val keywordsFlow: StateFlow<OrgKeywords>,
    private val database: GroveDatabase,
    private val vaultFlow: StateFlow<Vault?>,
    private val sync: SyncTrigger,
    private val dispatchers: AppDispatchers,
    private val clockService: ClockService,
    private val attachFollow: AttachmentFollow = AttachmentFollow.None,
    /** Holds the selected tab and the calendar's visible date across process death. */
    private val handle: SavedStateHandle = SavedStateHandle(),
    /** The current date; replaced in tests to cross midnight. */
    private val clock: () -> LocalDate = LocalDate::now,
    /** The device's 12/24-hour setting, read on each rebuild. */
    private val is24Hour: () -> Boolean = { true },
) : ViewModel() {

    /**
     * A calendar link from a home-screen widget, taken once per back-stack entry
     * (see [takeCalendarLink]). Taken before [_state] so the first state is
     * already on the Calendar tab; the rest is applied at the end of construction.
     */
    private val calendarLink: CalendarLink? = takeCalendarLink()

    // Restored before the first emission, so a process-death return opens on
    // the tab it left rather than flashing Today first.
    private val _state = MutableStateFlow(AgendaUiState(tab = savedTab()))
    val state: StateFlow<AgendaUiState> = _state

    /**
     * The planned-notes index, shared by the list Agenda and the calendar.
     * Each emission is numbered, so the calendar's cache keys on a counter
     * instead of comparing thousands of notes. See [plannedSnapshots].
     */
    private val notes = plannedSnapshots(
        database.indexDao().plannedNotes().traceEmissions(PerfTrace.AGENDA_NOTES),
        dispatchers.default,
        viewModelScope,
    )

    /** Today's date; moved by [onClockChanged] (midnight, time and timezone changes, resume). */
    private val today = MutableStateFlow(clock())
    private var lastIs24Hour = is24Hour()

    private val calendarBuilder = CalendarStateBuilder()

    /** How many calendar ranges were projected rather than served from the cache; for tests. */
    internal val calendarProjections: Int get() = calendarBuilder.projections

    /** How many calendar states were built, cache hits included; for tests. */
    internal val calendarBuilds: Int get() = calendarBuilder.builds

    /**
     * The Calendar tab's state, apart from the list Agenda's: paging never
     * rebuilds Today/Upcoming, and their levers never rebuild this. Null until
     * the first notes and settings arrive. Only computed while collected.
     */
    val calendarState: StateFlow<CalendarUiState?> = combine(
        notes,
        keywordsFlow,
        settingsRepository.settings.map { CalendarPrefs(it) }.distinctUntilChanged(),
        combine(handle.getStateFlow<String?>(KEY_ANCHOR, null), handle.getStateFlow<String?>(KEY_VIEW, null), ::Pair),
        today,
    ) { snapshot, kw, calendarPrefs, (savedAnchor, savedView), today ->
        // No saved date means "follow today": a cold start, or a rollover before the user paged.
        val anchor = savedAnchor?.let(LocalDate::parse) ?: today
        // The view this screen last set wins over the setting until the setting's write lands,
        // so a calendar link never draws a frame in the previous view.
        val prefs = savedView?.let { AgendaCalendarView.fromStorage(it) }?.let { calendarPrefs.copy(view = it) } ?: calendarPrefs
        calendarBuilder.build(snapshot, kw, prefs, anchor, today, systemFirstDayOfWeek())
    }
        .flowOn(dispatchers.default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Each open clock's start, by index key: the running row's ticking badge. */
    val clockStarts: StateFlow<ImmutableMap<NoteKey, LocalDateTime>> = clockService.running
        .map { clocks -> clocks.associate { NoteKey(it.fileName, it.lineIndex) to it.start }.toImmutableMap() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), persistentMapOf())

    /** The switch and resolve dialogs a row's clock-in waits on; shown by `ClockDialogsHost`. */
    val clockActions = ClockActions()

    /** Undo snackbar for the mutating actions (design spec: ~4.2s with an UNDO action). */
    private val _snack = MutableStateFlow<OutlineSnack?>(null)
    val snack: StateFlow<OutlineSnack?> = _snack

    private var matched: List<NoteMeta> = emptyList()
    private var windowDays = INITIAL_WINDOW_DAYS

    @Volatile
    private var prefs: GroveSettings = GroveSettings()

    @Volatile
    private var keywords: OrgKeywords = OrgKeywords.DEFAULT

    // View state; the levers themselves persist via settings. The tab is in
    // saved state (process death keeps it), the panels are session-only.
    private val tab: AgendaTab get() = savedTab()
    private var leversOpen = false
    private var overdueOpen = false

    private fun savedTab(): AgendaTab =
        handle.get<String>(KEY_TAB)?.let { name -> AgendaTab.entries.firstOrNull { it.name == name } } ?: AgendaTab.TODAY

    @Volatile
    private var loadingMore = false

    private var eventId = 0L

    /** Every file one action touched, before and after: "Move to today" spans several. */
    private var undoSnapshot: List<UndoFile> = emptyList()

    init {
        // Combined into one collector so a settings write, a keywords change,
        // and a Room `plannedNotes` emission arriving close together each
        // update this ViewModel's fields and call buildState() exactly once,
        // in order — not as three independently launched recompute()
        // coroutines racing to write `_state.value` last (PERFORMANCE_AUDIT
        // 2026-09-16 F2). Gated on the handful of settings fields the agenda
        // actually reads: without that, any DataStore write re-buckets the
        // whole agenda — expanding a folder in Notebooks, pinning a notebook,
        // a colour change, a dismissed NEW badge. Mirrors `TreeInputs` in
        // VaultViewModels. Only rows with a SCHEDULED, a DEADLINE, or a bare
        // active timestamp: the agenda places notes purely by those dates, so
        // a note with none of them can never surface here and there is no
        // reason to hold one in memory.
        viewModelScope.launch(dispatchers.default) {
            combine(
                settingsRepository.settings.distinctUntilChangedBy { AgendaPrefs(it) },
                keywordsFlow,
                notes.map { it.notes },
            ) { settings, kw, notes -> Triple(settings, kw, notes) }
                .collect { (settings, kw, notes) ->
                    prefs = settings
                    keywords = kw
                    matched = notes
                    _state.value = buildState()
                }
        }
    }

    // --- view state ---

    fun setTab(next: AgendaTab) {
        handle[KEY_TAB] = next.name
        recompute()
    }

    /** Moves the calendar to [anchor] and, when it changed, persists [view]. Neither rebuilds the list Agenda. */
    fun setCalendar(anchor: LocalDate, view: AgendaCalendarView) {
        handle[KEY_ANCHOR] = anchor.toString()
        handle[KEY_VIEW] = view.storageKey
        // Read the stored view, not [prefs]: the list Agenda's copy skips calendar-only setting changes.
        persist { if (it.current().agendaCalendarView != view) it.setAgendaCalendarView(view) }
    }

    /**
     * The day the Day Detail sheet is open on, or null when it is closed. Only
     * the date is kept: the sheet re-derives its rows from [calendarState] on
     * every emission, so it never shows a stale copy.
     */
    val sheetDay: StateFlow<LocalDate?> = handle.getStateFlow<String?>(KEY_SHEET_DAY, null)
        .map { it?.let(LocalDate::parse) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, handle.get<String>(KEY_SHEET_DAY)?.let(LocalDate::parse))

    /** Opens the Day Detail sheet on [day]: a Month or 2-Week cell, a "+N more", a Week day header. */
    fun openDaySheet(day: LocalDate) {
        handle[KEY_SHEET_DAY] = day.toString()
    }

    fun closeDaySheet() {
        handle[KEY_SHEET_DAY] = null
    }

    /**
     * The open Day Detail sheet, rebuilt from the live index on every notes,
     * settings or date change, so a toggle or an external edit shows without
     * reopening. Null while the sheet is closed.
     */
    val daySheet: StateFlow<CalendarDaySheetState?> = combine(
        sheetDay,
        notes,
        settingsRepository.settings.distinctUntilChangedBy { DaySheetPrefs(it) },
        today,
    ) { day, snapshot, settings, today ->
        day?.let { CalendarDaySheetState(it, calendarDayRows(snapshot.notes, it, today, settings, is24Hour()).toImmutableList()) }
    }
        .flowOn(dispatchers.default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * The date ticker: called on midnight, time and timezone broadcasts and on
     * every resume. Moves [today] (the calendar's highlight and repeats follow)
     * and rebuilds the list when the date or the 12/24-hour setting changed.
     */
    fun onClockChanged() {
        val now = clock()
        val h24 = is24Hour()
        val changed = now != today.value || h24 != lastIs24Hour
        today.value = now
        lastIs24Hour = h24
        if (changed) recompute()
    }

    fun toggleLevers() {
        leversOpen = !leversOpen
        recompute()
    }

    fun toggleOverdue() {
        overdueOpen = !overdueOpen
        recompute()
    }

    /** Writes whichever tab is currently showing, so Today and Upcoming keep independent choices. */
    fun setGrouping(grouping: AgendaGrouping) = persist {
        if (tab == AgendaTab.TODAY) it.setAgendaGroupingToday(grouping) else it.setAgendaGroupingUpcoming(grouping)
    }

    fun setStateFilter(filter: AgendaStateFilter) = persist {
        if (tab == AgendaTab.TODAY) it.setAgendaStateFilterToday(filter) else it.setAgendaStateFilterUpcoming(filter)
    }

    fun setShowTags(show: Boolean) = persist { it.setAgendaShowTags(show) }

    fun setShowFile(show: Boolean) = persist { it.setAgendaShowFile(show) }

    fun setShowTimestamps(show: Boolean) = persist { it.setAgendaShowTimestamps(show) }

    private fun persist(block: suspend (com.rrajath.grove.settings.SettingsRepository) -> Unit) {
        viewModelScope.launch { block(settingsRepository) }
    }

    /** Grows the future-day window on scroll; overdue and today never repage. */
    fun loadMoreDays() {
        if (tab != AgendaTab.UPCOMING || loadingMore || windowDays >= MAX_WINDOW_DAYS) return
        loadingMore = true
        windowDays = (windowDays + PAGE_SIZE).coerceAtMost(MAX_WINDOW_DAYS)
        viewModelScope.launch(dispatchers.default) {
            _state.value = buildState()
            loadingMore = false
        }
    }

    private fun recompute() {
        viewModelScope.launch(dispatchers.default) { _state.value = buildState() }
    }

    // --- list construction ---

    /**
     * A persisted keyword filter can outlive the keyword itself (the user
     * edited todoKeywords); fall back rather than showing an empty list with
     * no chip selected.
     */
    private fun resolveFilter(raw: AgendaStateFilter, active: List<String>): AgendaStateFilter =
        raw.takeUnless { it is AgendaStateFilter.Keyword && it.name !in active } ?: AgendaStateFilter.Open

    /** What Today lists under [filter]: its own planned rows, carried-over rows, and today's events. */
    private class TodaySlice(val visible: List<NoteMeta>, val plannable: List<NoteMeta>, today: LocalDate) {
        val planned = AgendaBuckets.plannedToday(plannable, today)

        // Past SCHEDULED, deadline not missed: rolls onto today after today's own rows.
        val carried = AgendaBuckets.carriedOver(plannable, today)
        val events = AgendaBuckets.activeEventsOn(visible, today)
        val count get() = planned.size + carried.size + events.size
    }

    private fun todaySlice(filter: AgendaStateFilter, today: LocalDate): TodaySlice {
        val visible = matched.filter { AgendaBuckets.keep(it, filter) }
        // A SCHEDULED delay cookie keeps the plan off the agenda for now; the
        // heading's events and deadline prewarning still count.
        return TodaySlice(visible, visible.filterNot { AgendaBuckets.delayed(it, today) }, today)
    }

    private fun buildState(): AgendaUiState {
        val today = clock()
        val p = prefs
        val active = keywords.active
        val is24 = is24Hour()
        val headerDay = today.dayOfWeek.getDisplayName(TextStyle.FULL, uiDateLocale())
        val headerDate = today.format(HEADER_DATE)
        val todayFilter = resolveFilter(p.agendaStateFilterToday, active)

        // The Calendar tab draws from calendarState; the list Agenda only owes
        // it the header, whose count is always Today's under Today's own
        // filter, so it never jumps when switching tabs.
        if (tab == AgendaTab.CALENDAR) {
            return AgendaUiState(
                headerDay = headerDay,
                headerDate = headerDate,
                todayCount = todaySlice(todayFilter, today).count,
                tab = tab,
                leversOpen = leversOpen,
                overdueOpen = overdueOpen,
                grouping = p.agendaGroupingToday,
                stateFilter = todayFilter,
                activeKeywords = active.toImmutableList(),
                showTags = p.agendaShowTags,
                showFile = p.agendaShowFile,
                showTimestamps = p.agendaShowTimestamps,
                swipeLeftAction = p.agendaSwipeLeftAction,
                swipeRightAction = p.agendaSwipeRightAction,
            )
        }

        val isTodayTab = tab == AgendaTab.TODAY
        // Each tab keeps its own grouping and state filter (Settings § Agenda
        // levers), so changing one on Today never re-buckets or re-filters
        // Upcoming, and vice versa.
        val grouping = if (isTodayTab) p.agendaGroupingToday else p.agendaGroupingUpcoming
        val filter = if (isTodayTab) todayFilter else resolveFilter(p.agendaStateFilterUpcoming, active)
        val slice = todaySlice(filter, today)
        val visible = slice.visible
        val plannable = slice.plannable

        val todayItems = slice.planned
        val carriedItems = slice.carried
        val overdueItems = AgendaBuckets.overdue(plannable, today)
        val futureItems = AgendaBuckets.upcoming(plannable, today, windowDays)
        // Events (bare active timestamps) dated today, for the Today tab and the count.
        val todayEvents = slice.events
        // Deadlines coming up, minus headings already on today's list or in
        // the overdue card: one row per heading per day.
        val onTodayKeys = (todayItems + carriedItems + overdueItems + todayEvents.map { it.first })
            .map { it.fileName to it.lineIndex }.toSet()
        val dueSoonItems = AgendaBuckets.dueSoon(visible, today, p.agendaDeadlineWarningDays)
            .filter { (it.fileName to it.lineIndex) !in onTodayKeys }

        val list = if (isTodayTab) todayItems + carriedItems else futureItems
        // Date grouping already puts the day in the section header; every other
        // grouping mixes days together, so the rows have to carry it themselves.
        val showDate = grouping != AgendaGrouping.DATE && !isTodayTab

        // Events only weave into the Date grouping (both tabs); Priority/Tag/File
        // are deliberate slices and stay planned-rows-only.
        val dueSoonGroup = if (isTodayTab && dueSoonItems.isNotEmpty()) {
            listOf(
                AgendaGroup(
                    DUE_SOON_KEY,
                    UiText.res(R.string.agenda_section_due_soon),
                    dueSoonItems.size,
                    dueSoonItems.map { row(it, today, showDate = false, p = p, placement = RowPlacement.DueSoon, is24Hour = is24) }
                        .toImmutableList(),
                ),
            )
        } else {
            emptyList()
        }
        val groups = dueSoonGroup + if (grouping == AgendaGrouping.DATE) {
            dateGroups(visible, plannable, if (isTodayTab) todayItems else list, carriedItems, today, isTodayTab, windowDays, p, is24)
        } else {
            AgendaBuckets.group(list, today, grouping, isTodayTab)
                .map { b ->
                    AgendaGroup(
                        b.key, b.label, b.notes.size,
                        b.notes.map { row(it, today, showDate, p, is24Hour = is24) }.toImmutableList(),
                    )
                }
        }

        return AgendaUiState(
            headerDay = headerDay,
            headerDate = headerDate,
            // Always Today's count under Today's filter, whichever tab is showing.
            todayCount = if (isTodayTab) slice.count else todaySlice(todayFilter, today).count,
            tab = tab,
            leversOpen = leversOpen,
            overdueOpen = overdueOpen,
            overdue = overdueItems.map { row(it, today, showDate = true, p = p, is24Hour = is24) }.toImmutableList(),
            groups = groups.toImmutableList(),
            grouping = grouping,
            stateFilter = filter,
            activeKeywords = active.toImmutableList(),
            showTags = p.agendaShowTags,
            showFile = p.agendaShowFile,
            showTimestamps = p.agendaShowTimestamps,
            swipeLeftAction = p.agendaSwipeLeftAction,
            swipeRightAction = p.agendaSwipeRightAction,
        )
    }

    /** One row's worth of "something on this day": a planned heading or a bare-timestamp event. */
    private sealed interface DayEntry {
        val meta: NoteMeta

        data class Planned(override val meta: NoteMeta) : DayEntry
        data class Event(override val meta: NoteMeta, val ts: OrgTimestamp) : DayEntry
        data class Repeat(override val meta: NoteMeta, val kind: PlanningKind, val ts: OrgTimestamp) : DayEntry

        /** Untimed entries sort last within a day, matching [AgendaBuckets.BY_TIME]. */
        fun sortTime(): LocalTime = when (this) {
            is Planned -> (if (meta.scheduledDate != null) meta.scheduledTime else meta.deadlineTime) ?: LocalTime.MAX
            is Event -> ts.time ?: LocalTime.MAX
            is Repeat -> ts.time ?: LocalTime.MAX
        }
    }

    /**
     * The "Group by · Date" buckets with bare-timestamp events woven in. Planned
     * headings keep their one-day-each rule; each event contributes one row per
     * day it covers, sorted into that day's bucket by time. A heading that is
     * both scheduled/deadlined and carries an active date lands twice only when
     * those dates differ — on the same day it is one plan, not a plan plus an
     * event, so the active-timestamp occurrence for that day is dropped.
     *
     * Upcoming also previews each later repeat of a repeating SCHEDULED or
     * DEADLINE ([AgendaBuckets.repeatsOn]) from [plannable], the headings whose
     * plan isn't held back by a delay cookie. A preview takes the heading's one
     * row for that day, so an event of the same heading on that day is dropped.
     *
     * On Today, [carried] (past SCHEDULED, see [AgendaBuckets.carriedOver])
     * gets its own "Carried over" section below the day's own time-sorted rows,
     * already oldest first; a carried heading also suppresses its own event
     * occurrence today.
     */
    private fun dateGroups(
        visible: List<NoteMeta>,
        plannable: List<NoteMeta>,
        planned: List<NoteMeta>,
        carried: List<NoteMeta>,
        today: LocalDate,
        isTodayTab: Boolean,
        windowDays: Int,
        p: GroveSettings,
        is24: Boolean,
    ): List<AgendaGroup> {
        fun bucket(
            key: String,
            label: UiText,
            day: LocalDate,
            entries: List<DayEntry>,
            trailing: List<NoteMeta> = emptyList(),
        ): AgendaGroup {
            val sorted = entries.sortedWith(
                compareBy<DayEntry> { it.sortTime() }.thenBy { it.meta.title.lowercase() },
            ) + trailing.map { DayEntry.Planned(it) }
            val rows = sorted.map { e ->
                when (e) {
                    is DayEntry.Planned -> row(e.meta, today, showDate = false, p = p, is24Hour = is24)
                    is DayEntry.Event ->
                        row(e.meta, today, showDate = false, p = p, activeTs = e.ts, eventDay = day, is24Hour = is24)
                    is DayEntry.Repeat -> row(
                        e.meta, today, showDate = false, p = p, placement = RowPlacement.Repeat(e.kind, e.ts), is24Hour = is24,
                    )
                }
            }
            return AgendaGroup(key, label, rows.size, rows.toImmutableList())
        }

        /** Drops event occurrences whose heading is already planned for this same day. */
        fun eventsNotAlreadyPlanned(
            events: List<Pair<NoteMeta, OrgTimestamp>>,
            dayPlanned: List<NoteMeta>,
        ): List<Pair<NoteMeta, OrgTimestamp>> {
            val plannedKeys = dayPlanned.map { it.fileName to it.lineIndex }.toSet()
            return events.filter { (m, _) -> (m.fileName to m.lineIndex) !in plannedKeys }
        }

        if (isTodayTab) {
            val events = eventsNotAlreadyPlanned(AgendaBuckets.activeEventsOn(visible, today), planned + carried)
            val entries = planned.map { DayEntry.Planned(it) } + events.map { DayEntry.Event(it.first, it.second) }
            val todaySection = if (entries.isEmpty()) emptyList() else listOf(
                bucket(
                    AgendaBuckets.SCHEDULED_TODAY_KEY,
                    UiText.res(R.string.agenda_section_scheduled_today),
                    today,
                    entries,
                ),
            )
            // Past SCHEDULED, still open, deadline not missed: its own section below the day's rows.
            val carriedSection = if (carried.isEmpty()) emptyList() else listOf(
                bucket(CARRIED_OVER_KEY, UiText.res(R.string.agenda_section_carried_over), today, emptyList(), trailing = carried),
            )
            return todaySection + carriedSection
        }

        val horizon = today.plusDays((windowDays - 1).coerceAtLeast(0).toLong())
        val plannedByDay = planned.groupBy { AgendaBuckets.whenDate(it)!! }
        val days = generateSequence(today.plusDays(1)) { it.plusDays(1) }.takeWhile { !it.isAfter(horizon) }.toList()
        val repeatsByDay = days
            .associateWith { day -> AgendaBuckets.repeatsOn(plannable, day, today) }
            .filterValues { it.isNotEmpty() }
        val eventsByDay = days
            .associateWith { day ->
                eventsNotAlreadyPlanned(
                    AgendaBuckets.activeEventsOn(visible, day),
                    plannedByDay[day].orEmpty() + repeatsByDay[day].orEmpty().map { it.meta },
                )
            }
            .filterValues { it.isNotEmpty() }
        return (plannedByDay.keys + repeatsByDay.keys + eventsByDay.keys).toSortedSet().map { day ->
            val entries = plannedByDay[day].orEmpty().map { DayEntry.Planned(it) } +
                repeatsByDay[day].orEmpty().map { DayEntry.Repeat(it.meta, it.kind, it.ts) } +
                eventsByDay[day].orEmpty().map { DayEntry.Event(it.first, it.second) }
            bucket(day.toString(), AgendaBuckets.dayLabel(day, today), day, entries)
        }
    }

    // --- swipe-to-act mutations ---

    fun setScheduled(fileName: String, lineIndex: Int, title: String, ts: OrgTimestamp?) =
        mutatePlanning(fileName, lineIndex, title) { doc, h -> OrgMutations.setScheduled(doc, h, ts) }

    fun setDeadline(fileName: String, lineIndex: Int, title: String, ts: OrgTimestamp?) =
        mutatePlanning(fileName, lineIndex, title) { doc, h -> OrgMutations.setDeadline(doc, h, ts) }

    /** Planning dates + the dedicated active line in one edit: what the Dates screen commits. */
    fun setPlanningDates(
        fileName: String,
        lineIndex: Int,
        title: String,
        dates: PlanningDates,
    ) = mutatePlanning(fileName, lineIndex, title) { doc, h ->
        OrgMutations.setPlanningAndActiveTimestamps(doc, h, dates)
    }

    /**
     * The heading the row at [lineIndex] titled [title] stands for in [doc], read
     * under the write lock. Rows come from the index, which can lag the file
     * (a sync since the last index pass): when the row's heading can't be
     * found for sure, nothing is written, a snackbar says so, and the file is
     * reindexed so the list catches up.
     */
    private fun rowHeadline(fileName: String, doc: OrgDocument, lineIndex: Int, title: String): OrgHeadline? =
        doc.relocateHeadline(lineIndex, title) ?: run {
            sync.requestReindex(fileName, doc.text, "agenda row out of date")
            showSnack(UiText.res(R.string.row_changed_not_applied), undoable = false)
            null
        }

    private fun mutatePlanning(fileName: String, lineIndex: Int, title: String, block: (OrgDocument, OrgHeadline) -> String) {
        viewModelScope.launch {
            val vault = vaultFlow.value ?: return@launch
            vault.withWriteLock {
                val doc = vault.open(fileName) ?: return@launch
                val headline = rowHeadline(fileName, doc, lineIndex, title) ?: return@launch
                val newText = withContext(dispatchers.default) { block(doc, headline) }
                vault.save(fileName, newText)
                sync.requestReindex(fileName, newText, "agenda planning edit")
            }
        }
    }

    /**
     * Swipe-to-done: sets the heading to the first configured done-type keyword
     * (never hardcoded "DONE", so a custom `todoKeywords` config is respected),
     * via org "mark done" semantics (`OrgMutations.markDone`: repeater advance
     * if the planning date repeats, else a CLOSED stamp).
     */
    fun markDone(fileName: String, lineIndex: Int, title: String) = toggleDone(fileName, lineIndex, title)

    /**
     * The row checkbox. Marks an open heading done, and reopens a done one,
     * reachable whenever the "Everything" filter is showing completed rows.
     */
    fun toggleDone(fileName: String, lineIndex: Int, title: String) {
        viewModelScope.launch {
            val vault = vaultFlow.value ?: return@launch
            vault.withWriteLock {
                val doc = vault.open(fileName) ?: return@launch
                val headline = rowHeadline(fileName, doc, lineIndex, title) ?: return@launch
                // A keyword-less heading is a bare-timestamp event: nothing to complete,
                // and marking it done would fabricate a DONE keyword it never had.
                if (headline.keyword == null) return@launch
                if (headline.keyword in doc.keywords.done) {
                    val newText = withContext(dispatchers.default) {
                        CookieRecount.recount(doc, OrgMutations.reopen(doc, headline, doc.keywords.active.firstOrNull()))
                    }
                    undoSnapshot = listOf(UndoFile(fileName, doc.text, newText))
                    vault.save(fileName, newText)
                    sync.requestReindex(fileName, newText, "agenda toggle done")
                    showSnack(UiText.res(R.string.agenda_snack_reopened))
                    return@launch
                }
                val doneKeyword = doc.keywords.done.firstOrNull() ?: return@launch
                val settings = settingsRepository.settings.first()
                when (
                    val result = AutoArchive.apply(vault, settings, doc, fileName, headline, doneKeyword, LocalDateTime.now())
                ) {
                    is StateChangeResult.Plain -> {
                        undoSnapshot = listOf(UndoFile(fileName, doc.text, result.text))
                        vault.save(fileName, result.text)
                        sync.requestReindex(fileName, result.text, "agenda toggle done")
                        val next = result.doc.headlines.firstOrNull { it.lineIndex == headline.lineIndex }
                            ?.let { nextRepeatOccurrence(headline, it) }
                        showSnack(markedDoneMessage(next, LocalDate.now()))
                    }
                    is StateChangeResult.Archived -> {
                        undoSnapshot = if (result.sourceFile == result.destFile) {
                            listOf(UndoFile(result.sourceFile, doc.text, result.sourceText))
                        } else {
                            listOf(
                                UndoFile(fileName, doc.text, result.sourceText),
                                UndoFile(result.destFile, result.destTextBefore, result.destText),
                            )
                        }
                        vault.save(fileName, result.sourceText)
                        sync.requestReindex(fileName, result.sourceText, "agenda toggle done")
                        if (result.destFile != fileName) {
                            vault.save(result.destFile, result.destText)
                            sync.requestReindex(result.destFile, result.destText, "agenda toggle done")
                            attachFollow.filesRewritten(
                                listOf(
                                    FileRewrite(fileName, doc.text, result.sourceText),
                                    FileRewrite(result.destFile, result.destTextBefore, result.destText),
                                ),
                                FollowAction.Archived,
                            )
                        }
                        showSnack(UiText.res(R.string.snack_marked_done_refiled, result.label))
                    }
                }
            }
        }
    }

    /**
     * The done affordance on a keyword-less row with a repeater ([AgendaRow.repeaterKind]
     * non-null): advances only that row's own timestamp to its next occurrence, the
     * same clean mutation the notification's Complete action uses for this case --
     * no keyword, LOGBOOK, or LAST_REPEAT is touched, and [AutoArchive] never runs
     * since there's no keyword to archive on.
     */
    fun advanceRepeater(row: AgendaRow) {
        viewModelScope.launch {
            val vault = vaultFlow.value ?: return@launch
            vault.withWriteLock {
                val doc = vault.open(row.fileName) ?: return@launch
                val headline = rowHeadline(row.fileName, doc, row.lineIndex, row.title) ?: return@launch
                val kind = row.repeaterKind
                val newText = withContext(dispatchers.default) {
                    when (kind) {
                        PlanningKind.SCHEDULED, PlanningKind.DEADLINE ->
                            OrgMutations.advanceRepeatingPlanning(doc, headline, kind, LocalDateTime.now())
                        PlanningKind.ACTIVE ->
                            row.activeTs?.date?.let { OrgMutations.advanceActiveTimestamp(doc, headline, it, LocalDateTime.now()) }
                        null -> null
                    }
                } ?: return@launch
                undoSnapshot = listOf(UndoFile(row.fileName, doc.text, newText))
                vault.save(row.fileName, newText)
                sync.requestReindex(row.fileName, newText, "agenda advance repeater")
                val next = OrgParser.parse(newText, doc.keywords).headlines
                    .firstOrNull { it.lineIndex == headline.lineIndex }
                    ?.let { nextRepeatOccurrence(headline, it) }
                showSnack(markedDoneMessage(next, LocalDate.now()))
            }
        }
    }

    /**
     * Swipe panel's "Clock" action, the agenda's `I` / `O`: clock out the row's
     * heading when its clock runs, else clock in on it, closing whatever runs
     * elsewhere once the switch or resolve dialog ([clockActions]) is answered:
     * [fixes] and [switchConfirmed] carry those answers. [title] names the row there.
     */
    fun toggleClock(
        fileName: String,
        lineIndex: Int,
        title: String = "",
        fixes: Map<ClockId, ClockFix> = emptyMap(),
        switchConfirmed: Boolean = false,
    ) {
        viewModelScope.launch {
            // Not running.value: on a cold start that is still the empty seed.
            val open = clockService.openClocks().firstOrNull { it.fileName == fileName && it.lineIndex == lineIndex }
            val result = if (open != null) {
                clockService.clockOut(open)
            } else {
                clockService.clockIn(fileName, lineIndex, fixes = fixes, switchConfirmed = switchConfirmed)
            }
            if (clockActions.offer(result, title) { f, confirmed -> toggleClock(fileName, lineIndex, title, f, confirmed) }) return@launch
            if (result is ClockResult.Done) {
                undoSnapshot = ClockActions.undoFiles(result)
            }
            val minutes = if (open != null) {
                (result as? ClockResult.Done)?.writes
                    ?.firstOrNull { it.fileName == fileName }
                    ?.let { ClockActions.loggedMinutes(it.doc, open.start) }
            } else {
                null
            }
            // A NotFound row went stale; the next index pass redraws the agenda.
            ClockActions.message(if (open != null) ClockAction.OUT else ClockAction.IN, result, minutes)
                ?.let { showSnack(it, undoable = result is ClockResult.Done) }
        }
    }

    /** Swipe panel's "Note" action: org's C-c C-z, logged into the LOGBOOK drawer. */
    fun addNote(fileName: String, lineIndex: Int, title: String, note: String) {
        if (note.isBlank()) return
        viewModelScope.launch {
            val vault = vaultFlow.value ?: return@launch
            vault.withWriteLock {
                val doc = vault.open(fileName) ?: return@launch
                val headline = rowHeadline(fileName, doc, lineIndex, title) ?: return@launch
                val newText = withContext(dispatchers.default) {
                    val now = LocalDateTime.now()
                    val stamp = OrgTimestamp(
                        now.toLocalDate(),
                        time = now.toLocalTime().withSecond(0).withNano(0),
                        active = false,
                    )
                    OrgMutations.appendLogbookNote(doc, headline, note.trim(), stamp)
                }
                vault.save(fileName, newText)
                sync.requestReindex(fileName, newText, "agenda note added")
                showSnack(UiText.res(R.string.agenda_snack_note_added), undoable = false)
            }
        }
    }

    fun undo() {
        val snaps = undoSnapshot
        if (snaps.isEmpty()) return
        undoSnapshot = emptyList()
        _snack.value = null
        viewModelScope.launch {
            val vault = vaultFlow.value ?: return@launch
            vault.withWriteLock {
                val rewrites = vault.rewritesFor(snaps.map { it.fileName to it.before })
                // Refused when a file changed since the action: restoring would drop that change.
                if (!vault.restoreUnchanged(snaps)) return@launch showSnack(UiText.res(R.string.undo_file_changed), undoable = false)
                snaps.forEach { sync.requestReindex(it.fileName, it.before, "agenda undo") }
                attachFollow.filesRewritten(rewrites, FollowAction.Undone)
            }
        }
    }

    /**
     * Reads a calendar link's arguments (`Routes.AGENDA_CALENDAR`), which the
     * NavHost puts in [handle], at most once for this back-stack entry: the
     * applied flag lives in [handle] too, so a configuration change or process
     * death doesn't reopen a Day Detail sheet the user already closed. Selects
     * the Calendar tab and the sheet's day right away; [init] then applies the link
     * through the same calls a tap would make, which also persists the view.
     */
    private fun takeCalendarLink(): CalendarLink? {
        if (handle.get<Boolean>(KEY_LINK_APPLIED) == true) return null
        val link = CalendarLink.parse(
            handle.get<Any?>(CalendarLink.ARG_VIEW)?.toString(),
            handle.get<Any?>(CalendarLink.ARG_DATE)?.toString(),
            handle.get<Any?>(CalendarLink.ARG_SHEET)?.toString(),
        ) ?: return null
        handle[KEY_LINK_APPLIED] = true
        // What setTab, setCalendar and openDaySheet write, written here too so the
        // first state and the sheet's first value already show the link.
        handle[KEY_TAB] = AgendaTab.CALENDAR.name
        if (link.sheet) handle[KEY_SHEET_DAY] = link.date.toString()
        return link
    }

    // Last in the class body, so everything setTab and setCalendar touch exists.
    init {
        calendarLink?.let { link ->
            setTab(AgendaTab.CALENDAR)
            setCalendar(link.date, link.view)
            if (link.sheet) openDaySheet(link.date)
        }
    }

    private fun showSnack(message: UiText, undoable: Boolean = true) {
        val s = OutlineSnack(message, ++eventId, undoable)
        _snack.value = s
        viewModelScope.launch {
            delay(4200)
            if (_snack.value?.id == s.id) _snack.value = null
        }
    }

    companion object {
        val Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <V : ViewModel> create(modelClass: Class<V>, extras: CreationExtras): V {
                val app = extras[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as GroveApplication
                return AgendaViewModel(
                    app.settingsRepository, app.keywords, app.database, app.vault, app.syncManager, app.dispatchers,
                    app.clockService,
                    attachFollow = app.attachmentFollow,
                    handle = extras.createSavedStateHandle(),
                    is24Hour = { DateFormat.is24HourFormat(app) },
                ) as V
            }
        }

        private const val KEY_TAB = "agenda.tab"
        private const val KEY_ANCHOR = "agenda.calendarAnchor"
        private const val KEY_SHEET_DAY = "agenda.calendarSheetDay"
        private const val KEY_VIEW = "agenda.calendarView"
        private const val KEY_LINK_APPLIED = "agenda.calendarLinkApplied"

        /** Today's prewarned-deadline section, shown above the day's own rows. */
        const val DUE_SOON_KEY = "due-soon"

        /** Today's past-SCHEDULED, still-open headings, shown below the day's own rows (Date grouping only). */
        const val CARRIED_OVER_KEY = "carried-over"

        private const val INITIAL_WINDOW_DAYS = 14
        private const val PAGE_SIZE = 14

        // Safety cap: stops loadMoreDays() from growing forever if the user
        // scrolls through a long stretch with nothing scheduled.
        private const val MAX_WINDOW_DAYS = 366

        private val HEADER_DATE: DateTimeFormatter get() = LocalDates.formatter("MMMMd", "MMMM d")

        /**
         * Builds one agenda row from a matched [NoteMeta]. Pure (no instance
         * state), so it lives here for direct unit testing.
         *
         * When [activeTs] is set the row is an *event* placed on that bare
         * active timestamp: it renders its own time range and repeater, and
         * never the overdue / `⚑` deadline styling. It also gets a violet `●`
         * day chip *unless* [eventDay] is set — a non-null [eventDay] means the
         * caller is rendering the row under a day section whose header already
         * names the day, so the chip would just repeat it. `p.agendaShowTimestamps`
         * overrides that suppression, and separately adds the SCHEDULED date chip
         * on non-event rows even when the day is already implied — both stay
         * alongside the DEADLINE indicators, which always show regardless.
         * [scheduledTs]/[deadlineTs] on the row still carry the heading's real
         * planning so swipe-to-schedule prefills correctly.
         */
        /** A deadline chip: the `⚑` flag before [text]. */
        private fun flagged(text: UiText): UiText = UiText.res(R.string.agenda_meta_flagged, text)

        private val CalendarKind.planningKind: PlanningKind
            get() = when (this) {
                CalendarKind.SCHEDULED -> PlanningKind.SCHEDULED
                CalendarKind.DEADLINE -> PlanningKind.DEADLINE
                CalendarKind.ACTIVE -> PlanningKind.ACTIVE
            }

        /** The active timestamp that covers [day]: a range or date holding it, else a repeating one started by then. */
        private fun activeStampOn(m: NoteMeta, day: LocalDate): OrgTimestamp? =
            m.activeTimestamps.firstOrNull { ts -> !day.isBefore(ts.date) && !day.isAfter(ts.rangeEnd ?: ts.date) }
                ?: m.activeTimestamps.firstOrNull { ts -> ts.repeater != null && !day.isBefore(ts.date) }

        /**
         * The Day Detail sheet's rows for [day]: the calendar's own placement
         * ([CalendarProjection]) grouped to one row per heading, in the order
         * of each heading's first entry, built with [RowPlacement.CalendarDay].
         * A caller that has already placed [day] (the calendar widget's page) passes
         * that day's [entries] so the day isn't projected a second time.
         */
        internal fun calendarDayRows(
            notes: List<NoteMeta>,
            day: LocalDate,
            today: LocalDate,
            p: GroveSettings,
            is24Hour: Boolean,
            entries: List<CalendarEntry> =
                CalendarProjection.entries(notes, listOf(day), today, p.agendaCalendarShowDone)[day].orEmpty(),
        ): List<AgendaRow> {
            if (entries.isEmpty()) return emptyList()
            val byHeading = LinkedHashMap<NoteKey, MutableList<CalendarEntry>>()
            for (e in entries) byHeading.getOrPut(NoteKey(e.fileName, e.lineIndex)) { ArrayList() } += e
            val metas = notes.asSequence()
                .filter { NoteKey(it.fileName, it.lineIndex) in byHeading }
                .associateBy { NoteKey(it.fileName, it.lineIndex) }
            return byHeading.mapNotNull { (key, list) ->
                metas[key]?.let {
                    row(it, today, showDate = false, p = p, placement = RowPlacement.CalendarDay(day, list), is24Hour = is24Hour)
                }
            }
        }

        internal fun row(
            m: NoteMeta,
            today: LocalDate,
            showDate: Boolean,
            p: GroveSettings,
            activeTs: OrgTimestamp? = null,
            eventDay: LocalDate? = null,
            placement: RowPlacement? = null,
            /** The device's clock format: `14:05` or `2:05 PM`. */
            is24Hour: Boolean = true,
        ): AgendaRow {
            val clock = LocalDates.clock(is24Hour)
            fun OrgTimestamp.timeRange(start: LocalTime): String =
                start.format(clock) + (endTime?.let { "–${it.format(clock)}" } ?: "")
            val scheduledTs = m.scheduledTs
            val deadlineTs = m.deadlineTs
            val allActive = m.activeTimestamps.toImmutableList()

            if (activeTs != null) {
                val meta = buildList {
                    // Omitted under a day section (eventDay set): the section
                    // header already names the day. agendaShowTimestamps
                    // overrides that suppression, per-row.
                    if (eventDay == null || p.agendaShowTimestamps) {
                        add(
                            AgendaMeta(
                                // eventDay is the day this occurrence is shown under, which for a
                                // ranged timestamp differs from activeTs.date (the range's start).
                                AgendaBuckets.dayLabel(eventDay ?: activeTs.date, today),
                                AgendaMetaTone.EVENT,
                                icon = AgendaMetaIcon.EVENT_DOT,
                            ),
                        )
                    }
                    activeTs.time?.let { start -> add(AgendaMeta(activeTs.timeRange(start), AgendaMetaTone.NORMAL)) }
                    activeTs.repeater?.let { add(AgendaMeta("↻ $it", AgendaMetaTone.MUTED)) }
                    if (p.agendaShowTags) {
                        m.inheritedTags.takeIf { it.isNotEmpty() }
                            ?.let { add(AgendaMeta(it.joinToString(":", ":", ":"), AgendaMetaTone.TAG)) }
                    }
                    if (p.agendaShowFile) add(AgendaMeta(m.fileName, AgendaMetaTone.MUTED))
                }
                return AgendaRow(
                    fileName = m.fileName,
                    lineIndex = m.lineIndex,
                    title = m.title,
                    keyword = m.keyword,
                    isDone = m.isDoneKeyword,
                    priority = m.priority,
                    meta = meta.toImmutableList(),
                    scheduledTs = scheduledTs,
                    deadlineTs = deadlineTs,
                    activeTs = activeTs,
                    activeTimestamps = allActive,
                    clockedMinutes = m.clockedMinutes,
                )
            }

            fun MutableList<AgendaMeta>.addTimeRange(ts: OrgTimestamp) {
                ts.time?.let { start -> add(AgendaMeta(ts.timeRange(start), AgendaMetaTone.NORMAL)) }
            }

            fun MutableList<AgendaMeta>.addTagsAndFile() {
                if (p.agendaShowTags) {
                    m.inheritedTags.takeIf { it.isNotEmpty() }
                        ?.let { add(AgendaMeta(it.joinToString(":", ":", ":"), AgendaMetaTone.TAG)) }
                }
                if (p.agendaShowFile) add(AgendaMeta(m.fileName, AgendaMetaTone.MUTED))
            }

            if (placement != null) {
                val meta = buildList {
                    when (placement) {
                        // A future repeat under its day section: the same chips a
                        // planned row gets on that day, from the projected stamp.
                        is RowPlacement.Repeat -> {
                            val isDeadline = placement.kind == PlanningKind.DEADLINE
                            if (showDate || p.agendaShowTimestamps) {
                                val label = AgendaBuckets.dayLabel(placement.ts.date, today)
                                add(
                                    if (isDeadline) AgendaMeta(flagged(label), AgendaMetaTone.DANGER)
                                    else AgendaMeta(label, AgendaMetaTone.NORMAL, icon = AgendaMetaIcon.CALENDAR),
                                )
                            } else if (isDeadline) {
                                add(AgendaMeta(flagged(UiText.res(R.string.agenda_meta_due)), AgendaMetaTone.DANGER))
                            }
                            addTimeRange(placement.ts)
                            placement.ts.repeater?.let { add(AgendaMeta("↻ $it", AgendaMetaTone.MUTED)) }
                        }
                        // A physical-calendar day: the date as written, no ageing.
                        is RowPlacement.CalendarDay -> {
                            val kinds = placement.entries.mapTo(HashSet()) { it.kind }
                            if (CalendarKind.DEADLINE in kinds) {
                                add(AgendaMeta(flagged(UiText.res(R.string.agenda_meta_due)), AgendaMetaTone.DANGER))
                            }
                            pillTime(placement.entries.first(), is24Hour)?.let { add(AgendaMeta(it, AgendaMetaTone.NORMAL)) }
                            placement.entries.firstNotNullOfOrNull { e ->
                                when (e.kind) {
                                    CalendarKind.SCHEDULED -> scheduledTs?.repeater
                                    CalendarKind.DEADLINE -> deadlineTs?.repeater
                                    CalendarKind.ACTIVE -> activeStampOn(m, placement.day)?.repeater
                                }
                            }?.let { add(AgendaMeta("↻ $it", AgendaMetaTone.MUTED)) }
                        }
                        // A deadline inside its prewarning window: when it falls and how far off.
                        RowPlacement.DueSoon -> {
                            val dl = deadlineTs ?: return@buildList
                            val left = ChronoUnit.DAYS.between(today, dl.date)
                            val inDays = UiText.plural(R.plurals.agenda_meta_in_days, left.toInt())
                            val text = UiText.res(R.string.agenda_meta_due_soon, dl.date.format(AgendaBuckets.SHORT_DATE), inDays)
                            add(AgendaMeta(flagged(text), AgendaMetaTone.DANGER))
                            addTimeRange(dl)
                            dl.repeater?.let { add(AgendaMeta("↻ $it", AgendaMetaTone.MUTED)) }
                        }
                    }
                    addTagsAndFile()
                }
                return AgendaRow(
                    fileName = m.fileName,
                    lineIndex = m.lineIndex,
                    title = m.title,
                    keyword = m.keyword,
                    isDone = m.isDoneKeyword,
                    priority = m.priority,
                    meta = meta.toImmutableList(),
                    scheduledTs = scheduledTs,
                    deadlineTs = deadlineTs,
                    activeTimestamps = allActive,
                    // An event row (only active stamps put it here) carries its stamp, so a
                    // keyword-less repeating event's checkbox advances the right one.
                    activeTs = (placement as? RowPlacement.CalendarDay)
                        ?.takeIf { day -> day.entries.all { it.kind == CalendarKind.ACTIVE } }
                        ?.let { activeStampOn(m, it.day) },
                    previewKind = when (placement) {
                        is RowPlacement.Repeat -> placement.kind
                        is RowPlacement.CalendarDay -> placement.entries.firstOrNull { it.isRepeat }?.kind?.planningKind
                        RowPlacement.DueSoon -> null
                    },
                    clockedMinutes = m.clockedMinutes,
                )
            }

            // Issue #116: a missed DEADLINE is overdue (red "late"), whatever the
            // SCHEDULED date; a past SCHEDULED with no missed deadline is carried
            // onto today with a calm "Nd ago" chip, since it only marks when the
            // work was meant to start.
            val deadlineMissed = deadlineTs != null && deadlineTs.date.isBefore(today)
            val carried = !deadlineMissed && scheduledTs != null && scheduledTs.date.isBefore(today)
            // The timestamp that decides which day the row lands on.
            val anchor = if (deadlineMissed) deadlineTs else scheduledTs ?: deadlineTs
            val anchorDate = anchor?.date
            // Deadline-only: the row's own date *is* the deadline, so it reads red.
            val deadlineOnly = deadlineTs != null && scheduledTs == null

            val meta = buildList {
                when {
                    deadlineMissed -> {
                        val dl = deadlineTs!!
                        val lateText = UiText.plural(R.plurals.agenda_meta_days_late, ChronoUnit.DAYS.between(dl.date, today).toInt())
                        add(AgendaMeta(flagged(UiText.res(R.string.agenda_meta_late, dl.date.format(AgendaBuckets.SHORT_DATE), lateText)), AgendaMetaTone.DANGER))
                        // The plan rides along, quietly: it no longer decides where the row goes.
                        scheduledTs?.let {
                            add(AgendaMeta(UiText.raw(it.date.format(AgendaBuckets.SHORT_DATE)), AgendaMetaTone.MUTED, icon = AgendaMetaIcon.CALENDAR))
                        }
                    }
                    carried -> {
                        // Always shown, even under Today's own section: how long ago
                        // the work was meant to start is the row's whole point.
                        val ago = UiText.plural(R.plurals.agenda_meta_days_ago, ChronoUnit.DAYS.between(scheduledTs!!.date, today).toInt())
                        add(AgendaMeta(ago, AgendaMetaTone.NORMAL, icon = AgendaMetaIcon.CALENDAR))
                    }
                    // agendaShowTimestamps adds the SCHEDULED date chip even under
                    // Date grouping (where the day section already names the day) —
                    // but never for a deadline-only row, whose "⚑ due" already covers it.
                    (showDate || (p.agendaShowTimestamps && scheduledTs != null)) && anchorDate != null -> {
                        val dateText = AgendaBuckets.dayLabel(anchorDate, today)
                        add(
                            if (deadlineOnly) AgendaMeta(flagged(dateText), AgendaMetaTone.DANGER)
                            else AgendaMeta(dateText, AgendaMetaTone.NORMAL, icon = AgendaMetaIcon.CALENDAR),
                        )
                    }
                    deadlineOnly -> add(AgendaMeta(flagged(UiText.res(R.string.agenda_meta_due)), AgendaMetaTone.DANGER))
                }
                anchor?.time?.let { start -> add(AgendaMeta(anchor.timeRange(start), AgendaMetaTone.NORMAL)) }
                if (carried && deadlineTs != null) {
                    // How close the real promise is: "⚑ due" today, else "⚑ Nov 26 · in 3d".
                    val left = ChronoUnit.DAYS.between(today, deadlineTs.date)
                    val text = if (left == 0L) {
                        UiText.res(R.string.agenda_meta_due)
                    } else {
                        UiText.res(
                            R.string.agenda_meta_due_soon,
                            deadlineTs.date.format(AgendaBuckets.SHORT_DATE),
                            UiText.plural(R.plurals.agenda_meta_in_days, left.toInt()),
                        )
                    }
                    add(AgendaMeta(flagged(text), AgendaMetaTone.DANGER))
                } else if (!deadlineMissed && deadlineTs != null && scheduledTs != null) {
                    add(AgendaMeta("⚑ ${deadlineTs.date.format(AgendaBuckets.SHORT_DATE)}", AgendaMetaTone.DANGER))
                }
                (scheduledTs?.repeater ?: deadlineTs?.repeater)?.let {
                    add(AgendaMeta("↻ $it", AgendaMetaTone.MUTED))
                }
                if (p.agendaShowTags) {
                    // Own tags + ancestor tags, per org-mode tag inheritance (see
                    // OrgDocument.inheritedTags): a sub-heading's row must show its
                    // parents' tags too, not just its own.
                    m.inheritedTags.takeIf { it.isNotEmpty() }
                        ?.let { add(AgendaMeta(it.joinToString(":", ":", ":"), AgendaMetaTone.TAG)) }
                }
                if (p.agendaShowFile) add(AgendaMeta(m.fileName, AgendaMetaTone.MUTED))
            }

            return AgendaRow(
                fileName = m.fileName,
                lineIndex = m.lineIndex,
                title = m.title,
                keyword = m.keyword,
                isDone = m.isDoneKeyword,
                priority = m.priority,
                meta = meta.toImmutableList(),
                scheduledTs = scheduledTs,
                deadlineTs = deadlineTs,
                activeTimestamps = allActive,
                clockedMinutes = m.clockedMinutes,
            )
        }
    }
}
