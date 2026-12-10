package com.rrajath.grove.ui.agenda

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrajath.grove.R
import com.rrajath.grove.org.LocalDates
import com.rrajath.grove.org.uiDateLocale
import com.rrajath.grove.ui.agenda.calendar.CalendarEntry
import com.rrajath.grove.ui.agenda.calendar.CalendarKind
import com.rrajath.grove.ui.agenda.calendar.CalendarRange
import com.rrajath.grove.ui.agenda.calendar.WeekItem
import com.rrajath.grove.ui.agenda.calendar.WeekLayout
import com.rrajath.grove.ui.components.clock.LocalClockNow
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.vault.NoteRef
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.time.temporal.IsoFields

/** Mockup `.tg-*` metrics (`internal/calendar-view/index.html`, the Week time grid). */
internal object CalendarWeekMetrics {
    val GUTTER = 44.dp
    val HOUR = 48.dp
    const val HOURS = 24
    val GRID_HEIGHT = HOUR * HOURS

    val HEADER_PADDING_TOP = 2.dp
    val HEADER_PADDING_BOTTOM = 5.dp
    val DAY_HEADER_PADDING = 2.dp
    val DAY_HEADER_GAP = 2.dp
    val DAY_HEADER_CORNER = 8.dp
    val DAY_NUMBER = 24.dp
    val CORNER_PADDING_BOTTOM = 3.dp

    val ALL_DAY_PADDING = 5.dp
    val ALL_DAY_MIN = 30.dp
    val ALL_DAY_COLUMN_PADDING = 2.dp
    val ALL_DAY_GAP = 2.5.dp
    val ALL_DAY_GUTTER_PADDING_TOP = 2.dp
    const val ALL_DAY_LIMIT = 3

    val HOUR_LABEL_PADDING_END = 6.dp
    val HOUR_LABEL_LIFT = 6.dp

    val BLOCK_CORNER = 5.dp
    val BLOCK_PADDING_VERTICAL = 3.dp
    val BLOCK_PADDING_HORIZONTAL = 4.dp
    val BLOCK_RAIL = 2.5.dp
    val BLOCK_INSET = 1.5.dp
    val BLOCK_BOTTOM_GAP = 2.dp
    val BLOCK_MIN = 24.dp
    val BLOCK_OUTLINE = 1.dp
    const val BLOCK_MAX_LINES = 2

    val NOW_LINE = 1.dp
    val NOW_SEGMENT = 2.dp
    val NOW_DOT = 8.dp
    const val NOW_LINE_ALPHA = 0.35f
    const val TODAY_COLUMN_ALPHA = 0.24f
    const val HALF_HOUR_ALPHA = 0.42f

    /** With no today in view, the grid opens on the working morning. */
    const val DEFAULT_START_HOUR = 7

    val dowStyle = TextStyle(fontFamily = PlexMono, fontSize = 9.5.sp)
    val numberStyle = TextStyle(fontFamily = PlexMono, fontWeight = FontWeight.SemiBold, fontSize = 11.5.sp)
    val cornerStyle = TextStyle(fontFamily = PlexMono, fontSize = 8.5.sp)
    val allDayLabelStyle = TextStyle(fontFamily = PlexMono, fontSize = 8.sp, lineHeight = 9.2.sp)
    /** Content direction: a Latin "2 PM" must not reorder to "PM 2" in an RTL layout. */
    val hourStyle = TextStyle(fontFamily = PlexMono, fontSize = 9.sp, textDirection = TextDirection.Content)
    val overflowStyle = TextStyle(fontFamily = PlexMono, fontWeight = FontWeight.SemiBold, fontSize = 9.sp)

    fun rail(kind: CalendarKind): Dp = CalendarPillMetrics.rail(kind, BLOCK_RAIL)

    /** Minutes from midnight to dp down the grid. */
    fun y(minutes: Int): Dp = HOUR * (minutes / 60f)
}

/**
 * Where a freshly opened Week grid scrolls to, in pixels (vertical to
 * horizontal): one hour before [now] when the week shows [today], else
 * 07:00; and sideways (5 columns only) so today's column leads or follows
 * one column, as far as the scroll range allows (a Saturday in a Monday week
 * lands on the last page, still in view). The horizontal offset counts from
 * the start edge, which is how `horizontalScroll` measures it in RTL too.
 */
internal fun weekInitialScroll(
    days: List<LocalDate>,
    today: LocalDate,
    now: LocalTime,
    columns: Int,
    hourPx: Float,
    columnPx: Float,
): Pair<Int, Int> {
    val todayIndex = days.indexOf(today)
    val minutes = if (todayIndex >= 0) maxOf(0, now.hour * 60 + now.minute - 60) else CalendarWeekMetrics.DEFAULT_START_HOUR * 60
    val vertical = (hourPx * minutes / 60f).toInt()
    val maxHorizontal = (columnPx * (days.size - columns)).coerceAtLeast(0f)
    val horizontal = if (todayIndex > 0 && columns < days.size) {
        (columnPx * (todayIndex - 1)).coerceAtMost(maxHorizontal).toInt()
    } else {
        0
    }
    return vertical to horizontal
}

/**
 * The current time, truncated to the minute and refreshed on each minute
 * boundary; [LocalClockNow] pins it (screenshots, previews) without a ticker.
 */
@Composable
private fun rememberMinuteClock(now: () -> LocalTime): State<LocalTime> {
    LocalClockNow.current?.let { fixed ->
        return remember(fixed) { mutableStateOf(fixed.toLocalTime().truncatedTo(ChronoUnit.MINUTES)) }
    }
    return produceState(now().truncatedTo(ChronoUnit.MINUTES), now) {
        while (true) {
            val current = now()
            val untilNextMinute = 60_000L - (current.second * 1_000L + current.nano / 1_000_000L)
            delay(untilNextMinute.coerceAtLeast(1L))
            value = now().truncatedTo(ChronoUnit.MINUTES)
        }
    }
}

/**
 * The Week view's 24-hour time grid (mockup `renderTimeGridWeek`): a sticky
 * day header with the ISO week number in the corner, a sticky all-day tray
 * (3 pills and "+N more" a day), and the hour grid with filled (ranged) and
 * outlined (single-time) blocks in [WeekLayout] lanes, plus the now line.
 *
 * One vertical scroll moves the gutter and grid together; in the 5-column
 * layout one horizontal [ScrollState] moves header, tray and grid together
 * while the gutter stays pinned. Tapping a block or all-day pill opens its
 * note; a day header, the empty tray, "+N more" or a "+N" block open the day;
 * an empty time slot does nothing.
 */
@Composable
internal fun CalendarWeekGrid(
    range: CalendarRange,
    entries: Map<LocalDate, List<CalendarEntry>>,
    today: LocalDate,
    is24Hour: Boolean,
    columns: Int,
    onOpenDay: (LocalDate) -> Unit,
    onOpenNote: (NoteRef) -> Unit,
    modifier: Modifier = Modifier,
    now: () -> LocalTime = LocalTime::now,
) {
    val c = MaterialTheme.grove
    val density = LocalDensity.current
    val days = range.days
    val todayIndex = days.indexOf(today)
    val clock = rememberMinuteClock(now)
    // One measurer and one set of probe layouts per page, shared by the tray and every time block.
    val measurer = rememberTextMeasurer()
    val lines = remember(measurer, density) { CellLineHeights(measurer, density) }
    BoxWithConstraints(modifier.fillMaxSize().background(c.bg).testTag("calendar_week")) {
        val columnWidth = (maxWidth - CalendarWeekMetrics.GUTTER) / columns
        val scrollsSideways = columns < days.size
        // The clock only seeds the first scroll position; reading it unobserved keeps the
        // minute tick from recomposing the whole page. Only NowLine follows the clock.
        val initialNow = Snapshot.withoutReadObservation { clock.value }
        val (initialV, initialH) = with(density) {
            weekInitialScroll(days, today, initialNow, columns, CalendarWeekMetrics.HOUR.toPx(), columnWidth.toPx())
        }
        val vertical = rememberSaveable(range.start, saver = ScrollState.Saver) { ScrollState(initialV) }
        val horizontal = rememberSaveable(range.start, columns, saver = ScrollState.Saver) { ScrollState(initialH) }
        val sideways = Modifier.horizontalScroll(horizontal, enabled = scrollsSideways)

        Column(Modifier.fillMaxSize()) {
            // Mockup `.tg-sticky-top`: header and all-day tray stay put while the hours scroll.
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(c.bg)
                    .drawBehind { bottomBorder(c.line2) },
            ) {
                WeekHeader(days, today, columnWidth, sideways, onOpenDay)
                AllDayTray(days, entries, lines, columnWidth, is24Hour, sideways, onOpenDay, onOpenNote)
            }
            Row(Modifier.weight(1f).fillMaxWidth().verticalScroll(vertical).testTag("calendar_week_scroll")) {
                HourGutter(is24Hour)
                Box(Modifier.weight(1f).then(sideways).testTag("calendar_week_grid")) {
                    Row {
                        days.forEach { day ->
                            DayColumn(
                                day = day,
                                entries = entries[day].orEmpty(),
                                isToday = day == today,
                                width = columnWidth,
                                titleLine = lines.titleLine,
                                is24Hour = is24Hour,
                                onOpenDay = onOpenDay,
                                onOpenNote = onOpenNote,
                            )
                        }
                    }
                    if (todayIndex >= 0) NowLine(todayIndex, columnWidth, clock, days.size)
                }
            }
        }
    }
}

/** A 1dp line on the start edge (the right in RTL), as the mockup's `border-inline-start`. */
private fun DrawScope.startBorder(color: Color) {
    val line = 1.dp.toPx()
    val x = if (layoutDirection == LayoutDirection.Rtl) size.width - line else 0f
    drawRect(color, topLeft = Offset(x, 0f), size = Size(line, size.height))
}

private fun DrawScope.bottomBorder(color: Color) {
    val line = 1.dp.toPx()
    drawRect(color, topLeft = Offset(0f, size.height - line), size = Size(size.width, line))
}

/** The day's full spoken date, "Wednesday, December 9, 2026". */
private fun fullDate(day: LocalDate): String = LocalDates.format(day, "yMMMMEEEEd", "EEEE, MMMM d, yyyy")

// ---------------------------------------------------------------- header

@Composable
private fun WeekHeader(
    days: List<LocalDate>,
    today: LocalDate,
    columnWidth: Dp,
    sideways: Modifier,
    onOpenDay: (LocalDate) -> Unit,
) {
    val c = MaterialTheme.grove
    // The ISO week holding the middle day: the week's own number whatever day it starts on.
    val week = days[days.size / 2].get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
    val weekDescription = stringResource(R.string.agenda_calendar_week_number_description, week)
    Row(
        Modifier
            .fillMaxWidth()
            .drawBehind { bottomBorder(c.line) }
            .padding(top = CalendarWeekMetrics.HEADER_PADDING_TOP, bottom = CalendarWeekMetrics.HEADER_PADDING_BOTTOM),
        verticalAlignment = Alignment.Bottom,
    ) {
        Box(
            Modifier
                .width(CalendarWeekMetrics.GUTTER)
                .padding(bottom = CalendarWeekMetrics.CORNER_PADDING_BOTTOM)
                .clearAndSetSemantics {
                    contentDescription = weekDescription
                    testTag = "calendar_week_number"
                },
            contentAlignment = Alignment.BottomCenter,
        ) {
            Text(
                stringResource(R.string.agenda_calendar_week_number, week),
                style = CalendarWeekMetrics.cornerStyle,
                color = c.ink3,
                maxLines = 1,
            )
        }
        Row(Modifier.weight(1f).then(sideways)) {
            days.forEach { day -> DayHeader(day, day == today, columnWidth, onOpenDay) }
        }
    }
}

@Composable
private fun DayHeader(day: LocalDate, isToday: Boolean, width: Dp, onOpenDay: (LocalDate) -> Unit) {
    val c = MaterialTheme.grove
    val dow = remember(day) { LocalDates.format(day, "EEE", "EEE").uppercase(uiDateLocale()) }
    val date = remember(day) { fullDate(day) }
    val description = if (isToday) stringResource(R.string.agenda_calendar_cell_today, date) else date
    Column(
        Modifier
            .width(width)
            .clip(RoundedCornerShape(CalendarWeekMetrics.DAY_HEADER_CORNER))
            .clickable(role = Role.Button) { onOpenDay(day) }
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                testTag = "calendar_week_header_$day"
                onClick { onOpenDay(day); true }
            }
            .padding(vertical = CalendarWeekMetrics.DAY_HEADER_PADDING),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(CalendarWeekMetrics.DAY_HEADER_GAP),
    ) {
        Text(
            dow,
            style = CalendarWeekMetrics.dowStyle.copy(fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal),
            color = if (isToday) c.accent else c.ink3,
            maxLines = 1,
            overflow = TextOverflow.Clip,
        )
        Box(
            Modifier
                .size(CalendarWeekMetrics.DAY_NUMBER)
                .clip(CircleShape)
                .background(if (isToday) c.accent else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                day.dayOfMonth.toString(),
                style = CalendarWeekMetrics.numberStyle,
                color = if (isToday) c.accentInk else c.ink,
                maxLines = 1,
            )
        }
    }
}

// ---------------------------------------------------------------- all-day tray

@Composable
private fun AllDayTray(
    days: List<LocalDate>,
    entries: Map<LocalDate, List<CalendarEntry>>,
    lines: CellLineHeights,
    columnWidth: Dp,
    is24Hour: Boolean,
    sideways: Modifier,
    onOpenDay: (LocalDate) -> Unit,
    onOpenNote: (NoteRef) -> Unit,
) {
    val c = MaterialTheme.grove
    val density = LocalDensity.current
    val untimed = remember(days, entries) { days.associateWith { day -> entries[day].orEmpty().filter { !it.isTimed } } }
    // Every column takes the tallest column's height, computed rather than
    // measured intrinsically, so each column's whole area stays tappable.
    val trayHeight = remember(untimed, lines, is24Hour) {
        val gap = with(density) { CalendarWeekMetrics.ALL_DAY_GAP.toPx() }
        val tallest = untimed.values.maxOfOrNull { list ->
            val shown = list.take(CalendarWeekMetrics.ALL_DAY_LIMIT)
            var h = shown.fold(0f) { sum, e -> sum + lines.pill(1, pillTime(e, is24Hour) != null) } +
                gap * (shown.size - 1).coerceAtLeast(0)
            if (list.size > shown.size) h += gap + lines.more
            h
        } ?: 0f
        with(density) { maxOf(tallest.toDp(), CalendarWeekMetrics.ALL_DAY_MIN - CalendarWeekMetrics.ALL_DAY_PADDING * 2) }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .background(c.surface)
            .padding(vertical = CalendarWeekMetrics.ALL_DAY_PADDING),
    ) {
        Box(
            Modifier
                .width(CalendarWeekMetrics.GUTTER)
                .padding(top = CalendarWeekMetrics.ALL_DAY_GUTTER_PADDING_TOP),
            contentAlignment = Alignment.TopCenter,
        ) {
            Text(
                stringResource(R.string.agenda_calendar_all_day).uppercase(uiDateLocale()),
                style = CalendarWeekMetrics.allDayLabelStyle,
                color = c.ink3,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        Row(Modifier.weight(1f).then(sideways)) {
            days.forEach { day ->
                AllDayColumn(day, untimed.getValue(day), columnWidth, trayHeight, is24Hour, onOpenDay, onOpenNote)
            }
        }
    }
}

@Composable
private fun AllDayColumn(
    day: LocalDate,
    entries: List<CalendarEntry>,
    width: Dp,
    height: Dp,
    is24Hour: Boolean,
    onOpenDay: (LocalDate) -> Unit,
    onOpenNote: (NoteRef) -> Unit,
) {
    val c = MaterialTheme.grove
    val shown = entries.take(CalendarWeekMetrics.ALL_DAY_LIMIT)
    val extra = entries.size - shown.size
    val date = remember(day) { fullDate(day) }
    Column(
        Modifier
            .width(width)
            .height(height)
            .drawBehind { startBorder(c.line) }
            // The empty area opens the day; pills and "+N more" claim their own taps first.
            .clickable(role = Role.Button) { onOpenDay(day) }
            .semantics {
                testTag = "calendar_allday_$day"
                contentDescription = date
            }
            .padding(horizontal = CalendarWeekMetrics.ALL_DAY_COLUMN_PADDING),
        verticalArrangement = Arrangement.spacedBy(CalendarWeekMetrics.ALL_DAY_GAP),
    ) {
        shown.forEach { entry ->
            CalendarPill(
                entry,
                pillTime(entry, is24Hour),
                maxLines = 1,
                modifier = Modifier.clickable(role = Role.Button) { onOpenNote(NoteRef(entry.fileName, entry.lineIndex)) },
            )
        }
        if (extra > 0) {
            Text(
                pluralStringResource(R.plurals.agenda_calendar_more, extra, extra),
                style = CalendarGridMetrics.moreStyle,
                color = c.ink3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clickable(role = Role.Button) { onOpenDay(day) }
                    .padding(
                        horizontal = CalendarGridMetrics.MORE_PADDING_HORIZONTAL,
                        vertical = CalendarGridMetrics.MORE_PADDING_VERTICAL,
                    )
                    .testTag("calendar_allday_more_$day"),
            )
        }
    }
}

// ---------------------------------------------------------------- hours

/** Mockup `.tg-hours`: one label per hour, lifted to sit on its line; midnight's is hidden. */
@Composable
private fun HourGutter(is24Hour: Boolean) {
    val c = MaterialTheme.grove
    val labels = remember(is24Hour) {
        (0 until CalendarWeekMetrics.HOURS).map { hour ->
            val time = LocalTime.of(hour, 0)
            if (is24Hour) LocalDates.format(time, "HHmm", "HH:mm") else LocalDates.format(time, "ha", "h a")
        }
    }
    Column(
        Modifier
            .width(CalendarWeekMetrics.GUTTER)
            .height(CalendarWeekMetrics.GRID_HEIGHT)
            .background(c.bg)
            .testTag("calendar_hours"),
    ) {
        labels.forEachIndexed { hour, label ->
            Box(Modifier.fillMaxWidth().height(CalendarWeekMetrics.HOUR)) {
                if (hour > 0) {
                    Text(
                        label,
                        style = CalendarWeekMetrics.hourStyle,
                        color = c.ink3,
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        modifier = Modifier
                            .fillMaxWidth()
                            .offset(y = -CalendarWeekMetrics.HOUR_LABEL_LIFT)
                            .padding(end = CalendarWeekMetrics.HOUR_LABEL_PADDING_END)
                            .clearAndSetSemantics { testTag = "calendar_hour_$hour" },
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------- day columns

@Composable
private fun DayColumn(
    day: LocalDate,
    entries: List<CalendarEntry>,
    isToday: Boolean,
    width: Dp,
    /** One title line's height in px, from the grid's shared [CellLineHeights]. */
    titleLine: Float,
    is24Hour: Boolean,
    onOpenDay: (LocalDate) -> Unit,
    onOpenNote: (NoteRef) -> Unit,
) {
    val c = MaterialTheme.grove
    val items = remember(entries) {
        WeekLayout.lay(entries).sortedWith(compareBy<WeekItem> { it.top }.thenBy { it.lane })
    }
    val todayTint = c.accentSoft.copy(alpha = c.accentSoft.alpha * CalendarWeekMetrics.TODAY_COLUMN_ALPHA)
    Box(
        Modifier
            .width(width)
            .height(CalendarWeekMetrics.GRID_HEIGHT)
            .background(if (isToday) todayTint else Color.Transparent)
            .drawBehind {
                startBorder(c.line)
                val hour = CalendarWeekMetrics.HOUR.toPx()
                val line = 1.dp.toPx()
                val half = c.line.copy(alpha = c.line.alpha * CalendarWeekMetrics.HALF_HOUR_ALPHA)
                for (h in 0 until CalendarWeekMetrics.HOURS) {
                    drawRect(c.line, topLeft = Offset(0f, h * hour), size = Size(size.width, line))
                    drawRect(half, topLeft = Offset(0f, h * hour + hour / 2 - line / 2), size = Size(size.width, line))
                }
            }
            // One traversal group per day: its blocks are read in time order before the next day's.
            .semantics {
                isTraversalGroup = true
                testTag = "calendar_week_column_$day"
            },
    ) {
        items.forEachIndexed { index, item ->
            val laneWidth = width / item.laneCount
            val height = maxOf(
                CalendarWeekMetrics.BLOCK_MIN,
                CalendarWeekMetrics.y(item.bottom - item.top) - CalendarWeekMetrics.BLOCK_BOTTOM_GAP,
            )
            // offset() mirrors in RTL, so lane 0 hugs the start edge either way.
            val placement = Modifier
                .offset(x = laneWidth * item.lane + CalendarWeekMetrics.BLOCK_INSET, y = CalendarWeekMetrics.y(item.top))
                .size(width = laneWidth - CalendarWeekMetrics.BLOCK_INSET * 2, height = height)
                .semantics { traversalIndex = index.toFloat() }
            when (item) {
                is WeekItem.Block -> TimeBlock(item, height, titleLine, is24Hour, placement) {
                    onOpenNote(NoteRef(item.entry.fileName, item.entry.lineIndex))
                }
                is WeekItem.Overflow -> OverflowBlock(item.count, placement) { onOpenDay(day) }
            }
        }
    }
}

/**
 * Mockup `.tg-event`: a ranged entry fills its duration with the kind tint;
 * a single-time one (`.point-in-time`) is an hour-tall outline. Both carry
 * the start-edge rail, 3dp for deadlines.
 */
@Composable
private fun TimeBlock(
    item: WeekItem.Block,
    height: Dp,
    titleLine: Float,
    is24Hour: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val c = MaterialTheme.grove
    val entry = item.entry
    val colors = pillColors(entry, c)
    val density = LocalDensity.current
    val title = entry.plainTitle
    val titleRtl = entry.titleRtl
    val time = remember(entry, is24Hour) { pillTime(entry, is24Hour) }
    val description = calendarEntryDescription(entry, time)
    val rail = CalendarWeekMetrics.rail(entry.kind)
    val shape = RoundedCornerShape(CalendarWeekMetrics.BLOCK_CORNER)
    // As many title lines (up to 2) as the block holds, so none is cut mid-line.
    val maxLines = with(density) {
        ((height - CalendarWeekMetrics.BLOCK_PADDING_VERTICAL * 2).toPx() / titleLine).toInt()
    }.coerceIn(1, CalendarWeekMetrics.BLOCK_MAX_LINES)
    val align = if (LocalLayoutDirection.current == LayoutDirection.Rtl) TextAlign.Right else TextAlign.Left
    Box(
        modifier
            .clip(shape)
            .then(
                if (item.isRanged) Modifier.background(colors.fill)
                else Modifier.border(CalendarWeekMetrics.BLOCK_OUTLINE, colors.rail, shape),
            )
            .drawBehind {
                val w = rail.toPx()
                val x = if (layoutDirection == LayoutDirection.Rtl) size.width - w else 0f
                drawRect(colors.rail, topLeft = Offset(x, 0f), size = Size(w, size.height))
            }
            .clickable(onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                testTag = "calendar_block"
                onClick { onClick(); true }
            }
            .clipToBounds()
            .padding(
                start = rail + CalendarWeekMetrics.BLOCK_PADDING_HORIZONTAL,
                end = CalendarWeekMetrics.BLOCK_PADDING_HORIZONTAL,
                top = CalendarWeekMetrics.BLOCK_PADDING_VERTICAL,
                bottom = CalendarWeekMetrics.BLOCK_PADDING_VERTICAL,
            ),
    ) {
        Text(
            title,
            style = CalendarPillMetrics.titleStyle.copy(
                textDirection = if (titleRtl) TextDirection.Rtl else TextDirection.Ltr,
            ),
            color = colors.text,
            textDecoration = if (entry.isDone) TextDecoration.LineThrough else null,
            textAlign = align,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** The "+N" block for overlapping entries past the third lane; it opens the day. */
@Composable
private fun OverflowBlock(count: Int, modifier: Modifier, onClick: () -> Unit) {
    val c = MaterialTheme.grove
    val description = pluralStringResource(R.plurals.agenda_calendar_more, count, count)
    Box(
        modifier
            .clip(RoundedCornerShape(CalendarWeekMetrics.BLOCK_CORNER))
            .background(c.surface2)
            .clickable(onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                testTag = "calendar_block_overflow"
                onClick { onClick(); true }
            },
        contentAlignment = Alignment.TopCenter,
    ) {
        Text(
            stringResource(R.string.agenda_calendar_overflow, count),
            style = CalendarWeekMetrics.overflowStyle,
            color = c.ink2,
            maxLines = 1,
            modifier = Modifier.padding(top = CalendarWeekMetrics.BLOCK_PADDING_VERTICAL),
        )
    }
}

/**
 * Mockup `.tg-now-line` / `.tg-now-seg`: a faint accent line across the week
 * at the current minute, and on today's column a solid segment with a dot on
 * its start edge.
 */
@Composable
private fun NowLine(todayIndex: Int, columnWidth: Dp, clock: State<LocalTime>, dayCount: Int) {
    val c = MaterialTheme.grove
    val now = clock.value
    val top = CalendarWeekMetrics.y(now.hour * 60 + now.minute)
    Box(
        Modifier
            .offset(y = top - CalendarWeekMetrics.NOW_LINE / 2)
            .width(columnWidth * dayCount)
            .height(CalendarWeekMetrics.NOW_LINE)
            .background(c.accent.copy(alpha = CalendarWeekMetrics.NOW_LINE_ALPHA)),
    )
    Box(
        Modifier
            .offset(x = columnWidth * todayIndex, y = top - CalendarWeekMetrics.NOW_SEGMENT / 2)
            .width(columnWidth)
            .height(CalendarWeekMetrics.NOW_SEGMENT)
            .background(c.accent)
            .testTag("calendar_now_line"),
    )
    Box(
        Modifier
            .offset(x = columnWidth * todayIndex - CalendarWeekMetrics.NOW_DOT / 2, y = top - CalendarWeekMetrics.NOW_DOT / 2)
            .size(CalendarWeekMetrics.NOW_DOT)
            .clip(CircleShape)
            .background(c.accent),
    )
}
