package com.rrajath.grove.ui.agenda

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rrajath.grove.R
import com.rrajath.grove.data.NoteKey
import com.rrajath.grove.org.OrgClock
import com.rrajath.grove.org.OrgTimestamp
import com.rrajath.grove.org.PlanningKind
import com.rrajath.grove.settings.AgendaGrouping
import com.rrajath.grove.settings.AgendaStateFilter
import com.rrajath.grove.settings.AgendaSwipeAction
import com.rrajath.grove.ui.clock.ClockDialogsHost
import com.rrajath.grove.ui.components.GroveUndoSnackbar
import com.rrajath.grove.ui.components.PlanningDatesScreen
import com.rrajath.grove.ui.components.SwipeAction
import com.rrajath.grove.ui.components.SwipeCommitRow
import com.rrajath.grove.ui.components.annotateOrgInline
import com.rrajath.grove.ui.components.clock.LiveClockPill
import com.rrajath.grove.ui.components.clock.RunningClockMark
import com.rrajath.grove.ui.components.notebookIcon
import com.rrajath.grove.ui.components.orgInlineStartsRtl
import com.rrajath.grove.ui.newbadge.NewAnchors
import com.rrajath.grove.ui.newbadge.NewDot
import com.rrajath.grove.ui.screens.NoteDialog
import com.rrajath.grove.ui.theme.GroveColors
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.util.asString
import com.rrajath.grove.ui.util.backArrowGlyph
import com.rrajath.grove.ui.util.uppercaseForUi
import com.rrajath.grove.ui.vault.NoteRef
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentMapOf
import java.time.LocalDateTime

/**
 * A pending swipe-left/swipe-right date pick, before the user confirms. The
 * Dates screen edits both planning dates at once, so the request carries both:
 * [target] only decides which section it opens focused on.
 */
private data class DatePickerRequest(
    val fileName: String,
    val lineIndex: Int,
    val target: PlanningKind,
    val title: String,
    val scheduled: OrgTimestamp?,
    val deadline: OrgTimestamp?,
    val active: List<OrgTimestamp>,
)

/**
 * The "Agenda A · focus" screen from `design/Grove.dc.html`: today's work
 * first, with an overdue card above it and a levers panel (⇅) that re-buckets
 * the list by date, priority, tag, or file.
 *
 * Rows additionally support the swipe gestures configured in Settings § Agenda
 * (set scheduled date, set deadline, or mark done). A partial swipe opens the
 * side's two cells (the configured action at the edge, Reveal or Add-note
 * beside it); a long swipe commits the configured action. Overdue rows are
 * deliberately not swipeable: they live on the red card, whose own "Move to
 * today" is the bulk equivalent, and the swipe underlay would break the card's
 * fill.
 */
/** How far a swipe on the agenda list's empty space must travel to switch tabs. */
private val TAB_SWIPE_THRESHOLD = 56.dp

@Composable
fun AgendaScreen(
    onBack: () -> Unit,
    onOpenNote: (NoteRef) -> Unit,
    onShowInNotebook: (NoteRef) -> Unit = {},
    viewModel: AgendaViewModel = viewModel(factory = AgendaViewModel.Factory),
) {
    val c = MaterialTheme.grove
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snack by viewModel.snack.collectAsStateWithLifecycle()
    val clockStarts by viewModel.clockStarts.collectAsStateWithLifecycle()
    DateTicker(viewModel::onClockChanged)
    // One scroll position per tab: sharing a single state carried Today's
    // offset over to Upcoming. Picked by state.tab, which flips in the same
    // emission as the list contents, so a tab never renders with the other's offset.
    val todayListState = rememberLazyListState()
    val upcomingListState = rememberLazyListState()
    val listState = if (state.tab == AgendaTab.TODAY) todayListState else upcomingListState
    var datePickerRequest by remember { mutableStateOf<DatePickerRequest?>(null) }
    var noteDialogFor by remember { mutableStateOf<AgendaRow?>(null) }

    // The checkbox: a task toggles done, a keyword-less repeating row advances its date.
    val toggleRow: (AgendaRow) -> Unit = { row ->
        if (row.keyword != null) viewModel.toggleDone(row.fileName, row.lineIndex, row.title)
        else viewModel.advanceRepeater(row)
    }

    val openDatePicker: (AgendaRow, PlanningKind) -> Unit = { row, target ->
        datePickerRequest = DatePickerRequest(
            fileName = row.fileName,
            lineIndex = row.lineIndex,
            target = target,
            title = row.title,
            scheduled = row.scheduledTs,
            deadline = row.deadlineTs,
            active = row.activeTimestamps,
        )
    }

    Scaffold(containerColor = c.bg) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            val onCalendarTab = state.tab == AgendaTab.CALENDAR
            // Collected only on this tab: the calendar is never projected while Today or Upcoming shows.
            val calendar = if (onCalendarTab) viewModel.calendarState.collectAsStateWithLifecycle().value else null
            AgendaHeader(
                title = if (onCalendarTab) stringResource(R.string.agenda_header_calendar) else state.headerDay,
                subtitle = if (onCalendarTab) {
                    calendar?.let { pluralStringResource(R.plurals.agenda_header_calendar_items, it.inRangeCount, it.inRangeCount) }.orEmpty()
                } else {
                    pluralStringResource(R.plurals.agenda_header_scheduled, state.todayCount, state.headerDate, state.todayCount)
                },
                leversOpen = state.leversOpen,
                showLevers = !onCalendarTab,
                onBack = onBack,
                onToggleLevers = viewModel::toggleLevers,
            )

            AgendaTabs(
                tab = state.tab,
                onSelect = viewModel::setTab,
                modifier = Modifier.padding(start = 14.dp, top = 11.dp, end = 14.dp, bottom = 14.dp),
            )

            if (state.leversOpen && state.tab != AgendaTab.CALENDAR) {
                LeversPanel(
                    state = state,
                    onGrouping = viewModel::setGrouping,
                    onStateFilter = viewModel::setStateFilter,
                    onShowTags = viewModel::setShowTags,
                    onShowFile = viewModel::setShowFile,
                    onShowTimestamps = viewModel::setShowTimestamps,
                    modifier = Modifier.padding(start = 14.dp, top = 10.dp, end = 14.dp),
                )
            }

            // A horizontal swipe on the list's empty space flips Today ↔ Upcoming. Swipeable
            // rows claim their own drags first (their draggable consumes past touch slop,
            // which cancels this detector), and a vertical scroll cancels it the same way.
            // Calendar is reached only through the tab bar: its own grid pages sideways.
            val currentTab by rememberUpdatedState(state.tab)
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("agenda_body")
                    .then(
                        if (onCalendarTab) Modifier
                        else Modifier.pointerInput(Unit) {
                            val threshold = TAB_SWIPE_THRESHOLD.toPx()
                            var total = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { total = 0f },
                                onHorizontalDrag = { change, dx -> change.consume(); total += dx },
                                onDragEnd = {
                                    val next = when {
                                        total <= -threshold && currentTab == AgendaTab.TODAY -> AgendaTab.UPCOMING
                                        total >= threshold && currentTab == AgendaTab.UPCOMING -> AgendaTab.TODAY
                                        else -> null
                                    }
                                    next?.let(viewModel::setTab)
                                },
                            )
                        },
                    ),
            ) {
                if (onCalendarTab) {
                    calendar?.let { AgendaCalendar(it, viewModel::setCalendar, viewModel::openDaySheet, onOpenNote) }
                } else AgendaList(
                    listState = listState,
                    state = state,
                    onOpenNote = onOpenNote,
                    onToggleDone = toggleRow,
                    onToggleOverdue = viewModel::toggleOverdue,
                    onOpenDatePicker = openDatePicker,
                    onOpenNoteDialog = { row -> noteDialogFor = row },
                    onShowInNotebook = onShowInNotebook,
                    clockStarts = clockStarts,
                    onToggleClock = { row -> viewModel.toggleClock(row.fileName, row.lineIndex, row.title) },
                )

                val nearBottom by remember(listState) {
                    derivedStateOf {
                        val info = listState.layoutInfo
                        val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
                        info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 5
                    }
                }
                // Only Upcoming pages out: Today has no window, and the Calendar has no list.
                LaunchedEffect(nearBottom, state.groups.size, state.tab) {
                    if (nearBottom && state.tab == AgendaTab.UPCOMING) viewModel.loadMoreDays()
                }

                // The sheet is its own dialog window, drawn above every destination. While a
                // note it opened sits on top (or a predictive back previews this screen), the
                // entry is only STARTED: hide the sheet then, or it covers the note and swallows
                // the back gesture. sheetDay is kept, so the sheet returns once this is on top again.
                val entryState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
                if (onCalendarTab && entryState.isAtLeast(Lifecycle.State.RESUMED)) {
                    viewModel.daySheet.collectAsStateWithLifecycle().value?.let { sheet ->
                        CalendarDaySheet(
                            state = sheet,
                            clockStarts = clockStarts,
                            onDismiss = viewModel::closeDaySheet,
                            onOpenNote = onOpenNote,
                            onToggleDone = toggleRow,
                        )
                    }
                }

                GroveUndoSnackbar(
                    snack = snack,
                    onUndo = viewModel::undo,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
                )
            }
        }
    }

    datePickerRequest?.let { req ->
        PlanningDatesScreen(
            title = req.title,
            scheduled = req.scheduled,
            deadline = req.deadline,
            active = req.active,
            focus = req.target,
            onDismiss = { datePickerRequest = null },
            onConfirm = { sched, dead, active ->
                viewModel.setPlanningDates(req.fileName, req.lineIndex, req.title, sched, dead, active)
                datePickerRequest = null
            },
        )
    }

    noteDialogFor?.let { row ->
        NoteDialog(
            title = row.title,
            onDismiss = { noteDialogFor = null },
            onConfirm = { note ->
                viewModel.addNote(row.fileName, row.lineIndex, row.title, note)
                noteDialogFor = null
            },
        )
    }

    ClockDialogsHost(viewModel.clockActions)
}

// ---------------------------------------------------------------- header

/**
 * Back arrow, the headline ("Wednesday" / "July 29 · 6 scheduled", or on the
 * Calendar tab "Calendar" / "12 items"), and the ⇅ levers toggle.
 */
@Composable
private fun AgendaHeader(
    title: String,
    subtitle: String,
    leversOpen: Boolean,
    showLevers: Boolean,
    onBack: () -> Unit,
    onToggleLevers: () -> Unit,
) {
    val c = MaterialTheme.grove
    Row(
        Modifier.fillMaxWidth().padding(start = 6.dp, top = 10.dp, end = 14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier.size(36.dp).clip(CircleShape).clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Text(backArrowGlyph(), fontFamily = PlexSans, fontSize = 20.sp, color = c.ink)
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                fontSize = 21.sp, letterSpacing = (-0.21).sp, color = c.ink,
            )
            Text(
                subtitle,
                fontFamily = PlexMono, fontSize = 12.5.sp, color = c.ink2,
                modifier = Modifier.padding(top = 1.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        if (showLevers) Box(
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(11.dp))
                // Tinted accent while open, so the toggle itself shows the levers
                // panel can be tapped shut again, not just its own panel appearing.
                .background(if (leversOpen) c.accentSoft else c.surface2)
                .clickable(onClick = onToggleLevers),
            contentAlignment = Alignment.Center,
        ) {
            Text("⇅", fontFamily = PlexSans, fontSize = 15.sp, color = if (leversOpen) c.accent else c.ink2)
        }
    }
}

/**
 * Today/Upcoming/Calendar switch. Distinct from the shared `SegmentedControl`: the
 * prototype's agenda tabs raise the active option on a `surface` card rather
 * than filling it with `accent`.
 *
 * The active option is marked by a plain `surface3` fill (one step darker than
 * the bar's own `surface2`) with no outline or shadow, so it reads as
 * "selected" through color contrast alone rather than a border.
 */
@Composable
private fun AgendaTabs(
    tab: AgendaTab,
    onSelect: (AgendaTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = MaterialTheme.grove
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(11.dp))
            .background(c.surface2)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        listOf(
            AgendaTab.TODAY to stringResource(R.string.agenda_tab_today),
            AgendaTab.UPCOMING to stringResource(R.string.agenda_tab_upcoming),
            AgendaTab.CALENDAR to stringResource(R.string.agenda_tab_calendar),
        ).forEach { (value, label) ->
            val active = value == tab
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (active) c.surface3 else Color.Transparent)
                    .clickable { onSelect(value) }
                    .semantics { selected = active }
                    .testTag("agenda_tab_${value.name.lowercase()}")
                    .padding(horizontal = 4.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        label,
                        fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                        fontSize = 12.5.sp, color = if (active) c.ink else c.ink3,
                    )
                    if (value == AgendaTab.CALENDAR) {
                        NewDot(NewAnchors.AGENDA_TAB_CALENDAR, Modifier.padding(start = 4.dp))
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- levers

/** The ⇅ panel: "Group by" chips, "Show" chips, and the two row-density toggles. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LeversPanel(
    state: AgendaUiState,
    onGrouping: (AgendaGrouping) -> Unit,
    onStateFilter: (AgendaStateFilter) -> Unit,
    onShowTags: (Boolean) -> Unit,
    onShowFile: (Boolean) -> Unit,
    onShowTimestamps: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = MaterialTheme.grove
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(15.dp))
            .background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(15.dp))
            .padding(start = 13.dp, top = 12.dp, end = 13.dp, bottom = 13.dp),
    ) {
        LeverLabel(stringResource(R.string.agenda_lever_group_by))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AgendaGrouping.entries.forEach { g ->
                LeverChip(stringResource(g.labelRes), active = g == state.grouping) { onGrouping(g) }
            }
        }

        LeverLabel(stringResource(R.string.agenda_lever_show), modifier = Modifier.padding(top = 14.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Open · <the vault's own todo-type keywords> · Everything
            LeverChip(stringResource(R.string.agenda_filter_open), active = state.stateFilter == AgendaStateFilter.Open) {
                onStateFilter(AgendaStateFilter.Open)
            }
            state.activeKeywords.forEach { keyword ->
                val filter = AgendaStateFilter.Keyword(keyword)
                LeverChip(keyword, active = state.stateFilter == filter) { onStateFilter(filter) }
            }
            LeverChip(stringResource(R.string.agenda_filter_everything), active = state.stateFilter == AgendaStateFilter.All) {
                onStateFilter(AgendaStateFilter.All)
            }
        }

        LeverToggle(stringResource(R.string.agenda_toggle_tags), state.showTags, Modifier.padding(top = 14.dp)) { onShowTags(!state.showTags) }
        LeverToggle(stringResource(R.string.agenda_toggle_source_file), state.showFile, Modifier.padding(top = 11.dp)) { onShowFile(!state.showFile) }
        LeverToggle(stringResource(R.string.agenda_toggle_timestamps), state.showTimestamps, Modifier.padding(top = 11.dp)) {
            onShowTimestamps(!state.showTimestamps)
        }
    }
}

@Composable
private fun LeverLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercaseForUi(),
        fontFamily = PlexSans, fontSize = 10.5.sp, letterSpacing = 0.74.sp,
        color = MaterialTheme.grove.ink3,
        modifier = modifier.padding(bottom = 8.dp),
    )
}

@Composable
private fun LeverChip(label: String, active: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.grove
    Box(
        Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (active) c.accent else Color.Transparent)
            .then(if (active) Modifier else Modifier.border(1.dp, c.line, RoundedCornerShape(9.dp)))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(
            label,
            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 12.sp,
            color = if (active) c.accentInk else c.ink2,
        )
    }
}

@Composable
private fun LeverToggle(label: String, on: Boolean, modifier: Modifier = Modifier, onToggle: () -> Unit) {
    val c = MaterialTheme.grove
    val knobX by animateDpAsState(if (on) 17.5.dp else 2.5.dp, label = "knob")
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontFamily = PlexSans, fontSize = 13.sp, color = c.ink, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier
                .size(width = 36.dp, height = 21.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(if (on) c.accent else c.surface3)
                .clickable(onClick = onToggle),
        ) {
            Box(
                Modifier
                    .offset { IntOffset(knobX.roundToPx(), 2.5.dp.roundToPx()) }
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(c.surface),
            )
        }
    }
}

// ---------------------------------------------------------------- list

@Composable
private fun AgendaList(
    listState: LazyListState,
    state: AgendaUiState,
    onOpenNote: (NoteRef) -> Unit,
    onToggleDone: (AgendaRow) -> Unit,
    onToggleOverdue: () -> Unit,
    onOpenDatePicker: (AgendaRow, PlanningKind) -> Unit,
    onOpenNoteDialog: (AgendaRow) -> Unit,
    onShowInNotebook: (NoteRef) -> Unit,
    clockStarts: ImmutableMap<NoteKey, LocalDateTime> = persistentMapOf(),
    onToggleClock: (AgendaRow) -> Unit = {},
) {
    val c = MaterialTheme.grove
    // At most one row's swipe panel stays open at a time (mirrors the Outline
    // screen's SwipeRevealRow coordination); a row's key matches its `items` key below.
    var openRowKey by remember { mutableStateOf<String?>(null) }
    // Hoisted so every row's "Note" swipe cell shares one call instead of one per row per
    // recomposition.
    val icNote = ImageVector.vectorResource(id = R.drawable.ic_note)
    val icNotebook = notebookIcon()
    val swipeLabels = AgendaSwipeLabels(
        note = stringResource(R.string.agenda_swipe_note),
        reveal = stringResource(R.string.swipe_reveal),
        scheduled = stringResource(R.string.agenda_swipe_scheduled),
        deadline = stringResource(R.string.agenda_swipe_deadline),
        done = stringResource(R.string.swipe_done),
        clockIn = stringResource(R.string.agenda_swipe_clock_in),
        clockOut = stringResource(R.string.agenda_swipe_clock_out),
    )
    LazyColumn(
        state = listState,
        // The benchmark waits on this tag. It sits on the list, not the screen Column: a
        // node carrying only a testTag isn't exposed to UiAutomator, a scrollable one is.
        modifier = Modifier.fillMaxSize().testTag("agenda_list"),
        contentPadding = PaddingValues(start = 14.dp, top = 12.dp, end = 14.dp, bottom = 20.dp),
    ) {
        if (state.isEmpty) {
            item("empty") {
                Column(
                    Modifier.fillMaxWidth().padding(top = 52.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        stringResource(R.string.agenda_empty_title),
                        fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = c.ink,
                    )
                    Text(
                        stringResource(
                            if (state.tab == AgendaTab.TODAY) R.string.agenda_empty_today else R.string.agenda_empty_upcoming,
                        ),
                        fontFamily = PlexSans, fontSize = 12.5.sp, color = c.ink2,
                        modifier = Modifier.padding(top = 7.dp),
                    )
                }
            }
        }

        if (state.overdue.isNotEmpty()) {
            item("overdue") {
                OverdueCard(
                    state = state,
                    clockStarts = clockStarts,
                    onToggle = onToggleOverdue,
                    onOpenNote = onOpenNote,
                    onToggleDone = onToggleDone,
                )
            }
        }

        state.groups.forEach { group ->
            item("head-${group.key}") { GroupHeader(group.label.asString(), group.count) }
            items(group.rows, key = { "${group.key}-${it.fileName}@${it.lineIndex}-${it.activeTs}" }) { row ->
                val rowKey = "${group.key}-${row.fileName}@${row.lineIndex}-${row.activeTs}"
                // Add-note rides along beside whichever side is configured as Mark
                // Done, and Reveal beside a date action: partial swipe reveals both,
                // full swipe still commits the configured action. On an event (a
                // heading with no TODO keyword) the Done side is dropped and that
                // side offers Add-note alone instead.
                val clockStart = clockStarts[NoteKey(row.fileName, row.lineIndex)]
                val isClocking = clockStart != null
                // SwipeCommitRow names its slots by edge, not gesture: swiping left
                // drags the card left (offset < 0) to reveal rightAction, and swiping
                // right drags the card right (offset > 0) to reveal leftAction.
                val (swipeLeftPrimary, swipeLeftSecondary) = remember(row, state.swipeLeftAction, c, swipeLabels, isClocking) {
                    agendaSwipeActions(
                        state.swipeLeftAction, row, c, swipeLabels, icNote, icNotebook, onOpenDatePicker, onToggleDone,
                        onOpenNoteDialog, onShowInNotebook, isClocking, onToggleClock,
                    )
                }
                val (swipeRightPrimary, swipeRightSecondary) = remember(row, state.swipeRightAction, c, swipeLabels, isClocking) {
                    agendaSwipeActions(
                        state.swipeRightAction, row, c, swipeLabels, icNote, icNotebook, onOpenDatePicker, onToggleDone,
                        onOpenNoteDialog, onShowInNotebook, isClocking, onToggleClock,
                    )
                }
                // derivedStateOf: openRowKey changes on every open/close, but only the
                // previously- and newly-open row's forceClose value actually flips.
                val forceCloseRow by remember(rowKey) { derivedStateOf { openRowKey != rowKey } }
                SwipeCommitRow(
                    leftAction = swipeRightPrimary,
                    rightAction = swipeLeftPrimary,
                    leftSecondaryAction = swipeRightSecondary,
                    rightSecondaryAction = swipeLeftSecondary,
                    forceClose = forceCloseRow,
                    onOpenChanged = { open ->
                        if (open) openRowKey = rowKey
                        else if (openRowKey == rowKey) openRowKey = null
                    },
                    onTap = { onOpenNote(NoteRef(row.fileName, row.lineIndex)) },
                    shape = RoundedCornerShape(12.dp),
                ) {
                    AgendaRowContent(row, onToggleDone = { onToggleDone(row) }, clockStart = clockStart)
                }
            }
            item("gap-${group.key}") { Spacer(Modifier.height(14.dp)) }
        }
    }
}

/** Uppercased bucket label, its mono count, and a hairline running to the right edge.
 *  Also heads the day sections of Search's `ad.N` view. */
@Composable
internal fun GroupHeader(label: String, count: Int) {
    val c = MaterialTheme.grove
    Row(
        Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label.uppercaseForUi(),
            fontFamily = PlexSans, fontWeight = FontWeight.Bold,
            fontSize = 11.sp, letterSpacing = 0.77.sp, color = c.ink2,
        )
        Spacer(Modifier.width(8.dp))
        Text(count.toString(), fontFamily = PlexMono, fontSize = 11.sp, color = c.ink3)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f).height(1.dp).background(c.line))
    }
}

/**
 * The red collapsible card above the day's list: tasks whose DEADLINE has
 * passed. No bulk reschedule: a missed deadline is a promise to someone else
 * and needs a decision per task (issue #116).
 */
@Composable
private fun OverdueCard(
    state: AgendaUiState,
    clockStarts: ImmutableMap<NoteKey, LocalDateTime>,
    onToggle: () -> Unit,
    onOpenNote: (NoteRef) -> Unit,
    onToggleDone: (AgendaRow) -> Unit,
) {
    val c = MaterialTheme.grove
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 14.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(c.redSoft)
            .border(1.dp, c.red, RoundedCornerShape(15.dp))
            .padding(start = 12.dp, top = 11.dp, end = 12.dp, bottom = 12.dp),
    ) {
        Row(
            // Keeps the header the height it had beside the retired "Move to today" pill.
            Modifier.fillMaxWidth().heightIn(min = 27.dp).clickable(onClick = onToggle),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(if (state.overdueOpen) "▾" else "▸", fontFamily = PlexSans, fontSize = 12.sp, color = c.red)
            Spacer(Modifier.width(9.dp))
            Text(
                pluralStringResource(R.plurals.agenda_overdue_count, state.overdueCount, state.overdueCount),
                fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, color = c.ink,
                modifier = Modifier.weight(1f),
            )
        }
        if (state.overdueOpen) {
            Spacer(Modifier.height(4.dp))
            state.overdue.forEach { row ->
                Box(Modifier.clickable { onOpenNote(NoteRef(row.fileName, row.lineIndex)) }) {
                    AgendaRowContent(
                        row,
                        onToggleDone = { onToggleDone(row) },
                        clockStart = clockStarts[NoteKey(row.fileName, row.lineIndex)],
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------- row

/**
 * Circular priority-tinted checkbox, TODO-state chip + title, the mono meta
 * strip, and the right-hand priority badge.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AgendaRowContent(row: AgendaRow, onToggleDone: () -> Unit, clockStart: LocalDateTime? = null) {
    val c = MaterialTheme.grove
    val clocking = clockStart != null
    val titleText = remember(row.title, c) { annotateOrgInline(row.title, c) }
    // An RTL title mirrors the row, like Outline rows: checkbox and state chip on
    // the right, priority on the left. Swipe actions stay physical.
    val titleRtl = remember(row.title) { orgInlineStartsRtl(row.title) }
    CompositionLocalProvider(LocalLayoutDirection provides if (titleRtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
    Row(
        Modifier
            .fillMaxWidth()
            // The running clock's row: the prototype's `.agenda-card.clocked`,
            // `greenSoft` at 35% with a `green` 55% hairline.
            .then(
                if (clocking) {
                    Modifier
                        .background(c.greenSoft.copy(alpha = c.greenSoft.alpha * 0.35f), AgendaRowShape)
                        .border(1.dp, c.green.copy(alpha = 0.55f), AgendaRowShape)
                } else {
                    Modifier
                },
            )
            // The prototype fades a completed row wholesale, checkbox and meta included.
            .alpha(if (row.isDone) 0.55f else 1f)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        // A plain event (a heading with no TODO keyword and no repeater to
        // advance) is not a task: no checkbox, but keep the indent so its
        // title lines up with the tasks beside it. A keyword-less row with a
        // repeater ([AgendaRow.repeaterKind] set) still gets the checkbox --
        // it just advances the date instead of setting a DONE keyword.
        if (!row.hasDoneAffordance) {
            Spacer(Modifier.width(20.dp))
        } else {
            AgendaCheckbox(isDone = row.isDone, priority = row.priority, onClick = onToggleDone)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Top) {
                row.keyword?.let { keyword ->
                    StateChip(keyword, row.isDone, Modifier.padding(top = 2.dp))
                    Spacer(Modifier.width(7.dp))
                }
                Text(
                    titleText,
                    style = TextStyle(textDirection = TextDirection.Content),
                    fontFamily = PlexSans, fontWeight = FontWeight.Medium,
                    fontSize = 14.sp, lineHeight = 1.35.em,
                    color = if (row.isDone) c.ink3 else c.ink,
                    textDecoration = if (row.isDone) TextDecoration.LineThrough else null,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            if (row.meta.isNotEmpty() || clocking || row.clockedMinutes > 0) {
                FlowRow(
                    Modifier.padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    row.meta.forEach { meta ->
                        if (meta.icon == AgendaMetaIcon.NONE) {
                            Text(meta.text.asString(), fontFamily = PlexMono, fontSize = 11.5.sp, color = c.metaColor(meta.tone))
                        } else {
                            MetaIconChip(meta)
                        }
                    }
                    // Running: the live session badge (ticks in its own leaf).
                    // Idle: a quiet logged total from the index, nothing ticking.
                    if (clockStart != null) {
                        LiveClockPill(
                            clockStart,
                            description = stringResource(R.string.clock_clocked_in),
                            testTag = "agenda_clock_badge",
                        )
                    } else if (row.clockedMinutes > 0) {
                        LoggedClockMeta(row.clockedMinutes)
                    }
                }
            }
        }
        row.priority?.let { p ->
            Spacer(Modifier.width(10.dp))
            Box(
                Modifier.size(17.dp).clip(RoundedCornerShape(5.dp)).background(c.surface2),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    p,
                    fontFamily = PlexMono, fontWeight = FontWeight.Bold, fontSize = 10.sp,
                    color = c.agendaPriorityColor(p),
                )
            }
        }
    }
    }
}

/**
 * A meta entry that carries an [AgendaMetaIcon]: the same icon + colored-text
 * pairing as Read mode's `PlanningChip` (`ReadNoteScreen`), minus its pill
 * background — blue calendar for a scheduled date, violet dot for a bare
 * active-timestamp day. A [AgendaMetaTone.MUTED] calendar (the scheduled date
 * riding along on an overdue row) drops to `ink2`.
 */
@Composable
private fun MetaIconChip(meta: AgendaMeta) {
    val c = MaterialTheme.grove
    val tint = when (meta.icon) {
        AgendaMetaIcon.CALENDAR -> if (meta.tone == AgendaMetaTone.MUTED) c.ink2 else c.blue
        AgendaMetaIcon.EVENT_DOT -> c.violet
        AgendaMetaIcon.NONE -> c.metaColor(meta.tone)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        Icon(
            if (meta.icon == AgendaMetaIcon.EVENT_DOT) Icons.Filled.Circle else Icons.Outlined.CalendarMonth,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(if (meta.icon == AgendaMetaIcon.EVENT_DOT) 7.dp else 11.5.dp),
        )
        Text(meta.text.asString(), fontFamily = PlexMono, fontSize = 11.5.sp, color = tint)
    }
}

/** The running row's tint and hairline follow the `SwipeCommitRow`'s 12dp card shape. */
private val AgendaRowShape = RoundedCornerShape(12.dp)

/**
 * An idle row's clocked total (`1:20`), muted like the other meta: a timer mark
 * and the mono figure, the prototype's `◷ 1:20` with the mark as an icon.
 */
@Composable
private fun LoggedClockMeta(minutes: Int) {
    val c = MaterialTheme.grove
    val description = stringResource(R.string.agenda_clock_logged, OrgClock.hmm(minutes))
    Row(
        Modifier.semantics(mergeDescendants = true) { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        RunningClockMark(11.5.dp, c.ink3)
        Text(OrgClock.hmm(minutes), fontFamily = PlexMono, fontSize = 11.5.sp, color = c.ink3)
    }
}

/** Ring tinted by priority, filled green with a ✓ once done. */
@Composable
private fun AgendaCheckbox(isDone: Boolean, priority: String?, onClick: () -> Unit) {
    val c = MaterialTheme.grove
    val ring = when {
        isDone -> c.green
        priority != null -> c.agendaPriorityColor(priority)
        else -> c.line2
    }
    Box(
        Modifier
            .testTag("agenda_checkbox")
            .padding(top = 1.dp)
            .size(20.dp)
            .clip(CircleShape)
            .background(if (isDone) c.green else Color.Transparent)
            .border(1.5.dp, ring, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (isDone) {
            Icon(Icons.Default.Check, contentDescription = null, tint = c.surface, modifier = Modifier.size(12.dp))
        }
    }
}

@Composable
private fun StateChip(keyword: String, isDone: Boolean, modifier: Modifier = Modifier) {
    val c = MaterialTheme.grove
    val fg = when {
        isDone -> c.green
        keyword == "NEXT" -> c.green
        keyword == "WAITING" -> c.ink3
        else -> c.synTodo
    }
    val bg = when {
        isDone -> c.greenSoft
        keyword == "NEXT" -> c.greenSoft
        keyword == "WAITING" -> c.surface2
        else -> c.amberSoft
    }
    Box(
        modifier
            .clip(RoundedCornerShape(4.dp))
            .background(bg)
            .padding(horizontal = 5.dp, vertical = 2.dp),
    ) {
        Text(
            keyword,
            fontFamily = PlexMono, fontWeight = FontWeight.Bold,
            fontSize = 9.5.sp, letterSpacing = 0.48.sp, color = fg,
        )
    }
}

/**
 * Agenda priority scale from the prototype (`agPColor`). Deliberately not the
 * shared `GroveColors.priorityColor`, which paints C green; that reads as
 * "done" next to this screen's green checkboxes.
 */
internal fun GroveColors.agendaPriorityColor(priority: String): Color = when (priority.uppercase()) {
    "A" -> red
    "B" -> amber
    "C" -> blue
    else -> ink3
}

internal fun GroveColors.metaColor(tone: AgendaMetaTone): Color = when (tone) {
    AgendaMetaTone.NORMAL -> ink2
    AgendaMetaTone.MUTED -> ink3
    AgendaMetaTone.DANGER -> red
    AgendaMetaTone.TAG -> synTag
    AgendaMetaTone.EVENT -> violet
}

/**
 * The (primary, secondary) swipe actions for one direction, given its configured
 * [AgendaSwipeAction].
 *
 * - `SET_SCHEDULED` / `SET_DEADLINE`: the date action primary with a "Reveal"
 *   secondary (the heading in its notebook's outline, as in Search); partial
 *   swipe reveals both, full swipe opens the date picker.
 * - `MARK_DONE` on a task: "Done" primary with an "Add note" secondary riding
 *   alongside (partial swipe reveals both, full swipe commits Done).
 * - `MARK_DONE` on a keyword-less row with a repeater ([AgendaRow.repeaterKind]
 *   set): same "Done" cell as a task, but it advances the date instead of
 *   setting a DONE keyword (see [AgendaViewModel.advanceRepeater]).
 * - `MARK_DONE` on a plain event ([AgendaRow.hasDoneAffordance] false — a
 *   heading with no TODO keyword and no repeater to advance): there is
 *   nothing to complete, so the Done cell is dropped and the side becomes a
 *   plain swipe-to-commit "Add note".
 * - `CLOCK`: "Clock" primary, or "Out" while [clocking], with "Add note"
 *   alongside, the way org's agenda clocks a task from its line.
 */
/** Swipe-cell labels, resolved once per composition so [agendaSwipeActions] can stay non-composable. */
@Immutable
private data class AgendaSwipeLabels(
    val note: String,
    val reveal: String,
    val scheduled: String,
    val deadline: String,
    val done: String,
    val clockIn: String,
    val clockOut: String,
)

private fun agendaSwipeActions(
    kind: AgendaSwipeAction,
    row: AgendaRow,
    c: GroveColors,
    labels: AgendaSwipeLabels,
    icNote: ImageVector,
    icNotebook: ImageVector,
    onOpenDatePicker: (AgendaRow, PlanningKind) -> Unit,
    onToggleDone: (AgendaRow) -> Unit,
    onOpenNoteDialog: (AgendaRow) -> Unit,
    onShowInNotebook: (NoteRef) -> Unit,
    clocking: Boolean,
    onToggleClock: (AgendaRow) -> Unit,
): Pair<SwipeAction?, SwipeAction?> {
    val note = SwipeAction(
        label = labels.note,
        fg = c.blue,
        bg = c.blueSoft,
        icon = icNote,
    ) { onOpenNoteDialog(row) }
    // Same cell as Search's Reveal: the heading in its notebook's outline.
    val reveal = SwipeAction(label = labels.reveal, fg = c.accent, bg = c.accentSoft, icon = icNotebook) {
        onShowInNotebook(NoteRef(row.fileName, row.lineIndex))
    }
    return when (kind) {
        AgendaSwipeAction.SET_SCHEDULED ->
            SwipeAction(label = labels.scheduled, fg = c.blue, bg = c.blueSoft, icon = Icons.Outlined.CalendarMonth) {
                onOpenDatePicker(row, PlanningKind.SCHEDULED)
            } to reveal
        AgendaSwipeAction.SET_DEADLINE ->
            SwipeAction(label = labels.deadline, fg = c.red, bg = c.redSoft, icon = Icons.Filled.Flag) {
                onOpenDatePicker(row, PlanningKind.DEADLINE)
            } to reveal
        AgendaSwipeAction.MARK_DONE ->
            if (!row.hasDoneAffordance) {
                note to null
            } else {
                SwipeAction(label = labels.done, fg = c.green, bg = c.greenSoft, icon = Icons.Default.Check) {
                    onToggleDone(row)
                } to note
            }
        AgendaSwipeAction.CLOCK ->
            SwipeAction(
                label = if (clocking) labels.clockOut else labels.clockIn,
                fg = c.green,
                bg = c.greenSoft,
                icon = if (clocking) Icons.Filled.Stop else Icons.Outlined.Timer,
            ) { onToggleClock(row) } to note
    }
}
