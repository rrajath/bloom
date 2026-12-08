package com.rrajath.grove.ui.agenda

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrajath.grove.R
import com.rrajath.grove.org.LocalDates
import com.rrajath.grove.settings.AgendaCalendarView
import com.rrajath.grove.ui.agenda.calendar.CalendarRange
import com.rrajath.grove.ui.components.WeekdayHeaderRow
import com.rrajath.grove.ui.newbadge.MarkNewFeatureSeen
import com.rrajath.grove.ui.newbadge.NewAnchors
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.vault.NoteRef
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** Pages either side of the start page: ~830 years of months, far past any real paging. */
private const val CENTER_PAGE = 10_000
private const val PAGE_COUNT = CENTER_PAGE * 2 + 1

/** Window width from which Week always fits all 7 columns. */
private const val WIDE_WINDOW_DP = 600

/** Whether the Today button is highlighted (today is outside the visible range); read by tests. */
internal val TodayHighlighted = SemanticsPropertyKey<Boolean>("TodayHighlighted") // i18n: a semantics key name, never shown
private var SemanticsPropertyReceiver.todayHighlighted by TodayHighlighted

/**
 * The Calendar tab body: the toolbar (previous / range title / next, Today,
 * Week | 2 Weeks | Month) and the paged view. Month and 2 Weeks draw the
 * weekday header from Settings › Agenda › Start of week above their grid;
 * Week draws its own dated day header inside the time grid.
 */
@Composable
internal fun AgendaCalendar(
    state: CalendarUiState,
    onCalendar: (LocalDate, AgendaCalendarView) -> Unit,
    onOpenDay: (LocalDate) -> Unit,
    onOpenNote: (NoteRef) -> Unit,
) {
    val is24Hour = DateFormat.is24HourFormat(LocalContext.current)
    val wide = LocalConfiguration.current.screenWidthDp >= WIDE_WINDOW_DP
    val weekColumns = if (wide) 7 else state.weekColumns.count
    val week = state.view == AgendaCalendarView.WEEK
    // 5-column Week scrolls its day columns sideways, so a drag can't also page.
    val swipePages = !week || weekColumns == 7
    // Leaving the tab after a visit retires the Calendar NEW dot everywhere.
    MarkNewFeatureSeen(NewAnchors.AGENDA_TAB_CALENDAR)
    Column(Modifier.fillMaxSize()) {
        CalendarToolbar(state, onCalendar)
        if (!week) WeekdayHeaderRow(state.range.firstDay, Modifier.fillMaxWidth().padding(horizontal = 10.dp))
        CalendarPager(
            state = state,
            userScrollEnabled = swipePages,
            onAnchor = { onCalendar(it, state.view) },
            modifier = Modifier
                .weight(1f)
                .then(if (week) Modifier else Modifier.padding(start = 10.dp, end = 10.dp, bottom = 10.dp)),
        ) { range ->
            if (week) {
                CalendarWeekGrid(range, state.entriesFor(range), state.today, is24Hour, weekColumns, onOpenDay, onOpenNote)
            } else {
                CalendarMonthGrid(range, state.entriesFor(range), state.today, is24Hour, onOpenDay)
            }
        }
    }
}

// ---------------------------------------------------------------- toolbar

/** The localized range title: "December 2026" in Month, "Dec 6 – Dec 12" in Week and 2 Weeks. */
@Composable
internal fun calendarTitle(range: CalendarRange): String =
    if (range.view == AgendaCalendarView.MONTH) {
        remember(range.month) { LocalDates.format(range.month, "yMMMM", "MMMM yyyy") }
    } else {
        val (first, last) = remember(range.start, range.end) {
            LocalDates.format(range.start, "MMMd", "MMM d") to LocalDates.format(range.end, "MMMd", "MMM d")
        }
        stringResource(R.string.agenda_calendar_range, first, last)
    }

/** Mockup `.cal-toolbar`: row 1 is previous / title / next on the start side and Today on the end; row 2 the view control. */
@Composable
private fun CalendarToolbar(state: CalendarUiState, onCalendar: (LocalDate, AgendaCalendarView) -> Unit) {
    val c = MaterialTheme.grove
    val range = state.range
    val view = state.view
    val (previous, next) = when (view) {
        AgendaCalendarView.MONTH -> R.string.agenda_calendar_previous_month to R.string.agenda_calendar_next_month
        AgendaCalendarView.TWO_WEEKS -> R.string.agenda_calendar_previous_two_weeks to R.string.agenda_calendar_next_two_weeks
        AgendaCalendarView.WEEK -> R.string.agenda_calendar_previous_week to R.string.agenda_calendar_next_week
    }
    Column(
        Modifier.fillMaxWidth().padding(start = 14.dp, top = 2.dp, end = 14.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                NavArrow(Icons.Rounded.ChevronLeft, stringResource(previous), "calendar_previous") {
                    onCalendar(CalendarRange.shift(state.anchor, view, -1), view)
                }
                Text(
                    calendarTitle(range),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.ink,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .padding(horizontal = 4.dp)
                        .testTag("calendar_title")
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
                NavArrow(Icons.Rounded.ChevronRight, stringResource(next), "calendar_next") {
                    onCalendar(CalendarRange.shift(state.anchor, view, 1), view)
                }
            }
            Spacer(Modifier.width(6.dp))
            TodayButton(highlight = !range.isInRange(state.today)) { onCalendar(state.today, view) }
        }
        ViewSegments(view) { onCalendar(state.anchor, it) }
    }
}

/** Mockup `.nav-arrow`: a 28dp outlined square; the chevron flips in RTL, where previous sits on the right. */
@Composable
private fun NavArrow(icon: ImageVector, description: String, tag: String, onClick: () -> Unit) {
    val c = MaterialTheme.grove
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier
            .size(28.dp)
            .clip(shape)
            .background(c.surface)
            .border(1.dp, c.line, shape)
            .clickable(onClick = onClick)
            .clearAndSetSemantics {
                testTag = tag
                contentDescription = description
                role = Role.Button
                onClick { onClick(); true }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon, contentDescription = null, tint = c.ink,
            modifier = Modifier.size(16.dp).graphicsLayer { if (rtl) scaleX = -1f },
        )
    }
}

/** Mockup `.today-btn`, tinted accent (`.highlight`) while today is off screen. */
@Composable
private fun TodayButton(highlight: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.grove
    val shape = RoundedCornerShape(8.dp)
    val description = stringResource(R.string.agenda_calendar_today_description)
    Box(
        Modifier
            .clip(shape)
            .background(if (highlight) c.accentSoft else c.surface)
            .border(1.dp, if (highlight) c.accent else c.line2, shape)
            .clickable(onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                testTag = "calendar_today"
                todayHighlighted = highlight
                onClick { onClick(); true }
            }
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(
            stringResource(R.string.agenda_calendar_today),
            fontFamily = PlexMono, fontWeight = FontWeight.SemiBold, fontSize = 10.5.sp,
            color = if (highlight) c.accent else c.ink2,
        )
    }
}

/** Mockup `.gran-seg`: Week | 2 Weeks | Month, the active one filled with the accent. */
@Composable
private fun ViewSegments(view: AgendaCalendarView, onSelect: (AgendaCalendarView) -> Unit) {
    val c = MaterialTheme.grove
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(c.surface2)
            .padding(2.5.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        listOf(AgendaCalendarView.WEEK, AgendaCalendarView.TWO_WEEKS, AgendaCalendarView.MONTH).forEach { option ->
            val active = option == view
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (active) c.accent else Color.Transparent)
                    .clickable { onSelect(option) }
                    .semantics {
                        role = Role.Tab
                        selected = active
                    }
                    .testTag("calendar_view_${option.name.lowercase()}")
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(option.labelRes),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 11.sp,
                    color = if (active) c.accentInk else c.ink2,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// ---------------------------------------------------------------- paging

/**
 * Pages from [base] to [range] when [range] lies on [base]'s page grid, else
 * null. Months and Weeks always line up; 2 Weeks only at an even number of
 * weeks, since its range starts at whatever week holds the anchor.
 */
internal fun pageSteps(base: CalendarRange, range: CalendarRange): Long? {
    if (base.view != range.view || base.firstDay != range.firstDay) return null
    return when (range.view) {
        AgendaCalendarView.MONTH -> ChronoUnit.MONTHS.between(YearMonth.from(base.anchor), YearMonth.from(range.anchor))
        AgendaCalendarView.WEEK -> ChronoUnit.DAYS.between(base.start, range.start) / 7
        AgendaCalendarView.TWO_WEEKS -> ChronoUnit.DAYS.between(base.start, range.start).takeIf { it % 14 == 0L }?.div(14)
    }
}

/**
 * A [HorizontalPager] over the visible range and its neighbors. Pages are
 * counted from a base range; settling on a page moves the anchor there, and
 * an anchor moved elsewhere (the toolbar, Today, a rollover) jumps the pager
 * to its page, or re-bases it when that range is off the base's page grid.
 */
@Composable
private fun CalendarPager(
    state: CalendarUiState,
    userScrollEnabled: Boolean,
    onAnchor: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
    page: @Composable (CalendarRange) -> Unit,
) {
    val range = state.range
    // A plain holder, not state: re-basing is idempotent and must take effect in this same composition.
    val baseHolder = remember(range.view, range.firstDay) { arrayOf(range) }
    var steps = pageSteps(baseHolder[0], range)
    if (steps == null || abs(steps) >= CENTER_PAGE) {
        baseHolder[0] = range
        steps = 0
    }
    val base = baseHolder[0]
    val target = CENTER_PAGE + steps.toInt()
    key(base) {
        val pagerState = rememberPagerState(initialPage = target) { PAGE_COUNT }
        LaunchedEffect(target) {
            if (pagerState.currentPage != target) pagerState.scrollToPage(target)
        }
        val currentRange by rememberUpdatedState(range)
        val report by rememberUpdatedState(onAnchor)
        LaunchedEffect(pagerState) {
            snapshotFlow { pagerState.settledPage }.collect { settled ->
                val settledRange = base.shift((settled - CENTER_PAGE).toLong())
                if (settledRange.start != currentRange.start) report(settledRange.anchor)
            }
        }
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = userScrollEnabled,
            modifier = modifier.testTag("calendar_pager"),
            key = { it },
        ) { index ->
            page(base.shift((index - CENTER_PAGE).toLong()))
        }
    }
}
