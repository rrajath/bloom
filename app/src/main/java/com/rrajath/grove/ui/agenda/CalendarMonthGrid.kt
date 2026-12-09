package com.rrajath.grove.ui.agenda

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrajath.grove.R
import com.rrajath.grove.org.LocalDates
import com.rrajath.grove.settings.AgendaCalendarView
import com.rrajath.grove.ui.agenda.calendar.CalendarEntry
import com.rrajath.grove.ui.agenda.calendar.CalendarRange
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.grove
import java.time.LocalDate

/** Mockup `.cal-grid-wrap.full-bleed` / `.day-cell` / `.mini-bars` metrics (Variation B). */
internal object CalendarGridMetrics {
    val GRID_CORNER = 12.dp
    val HAIRLINE = 1.dp
    val CELL_PADDING_TOP = 4.dp
    val CELL_PADDING_HORIZONTAL = 3.dp
    val CELL_PADDING_BOTTOM = 3.dp
    val CELL_GAP = 2.dp
    val DAY_NUMBER = 20.dp
    val DAY_ROW_PADDING = 2.dp
    val PILL_GAP = 2.5.dp
    val MORE_PADDING_VERTICAL = 1.dp
    val MORE_PADDING_HORIZONTAL = 2.dp
    const val OUTSIDE_ALPHA = 0.42f

    val dayNumberStyle = TextStyle(fontFamily = PlexMono, fontWeight = FontWeight.SemiBold, fontSize = 10.5.sp)
    val moreStyle = TextStyle(fontFamily = PlexMono, fontWeight = FontWeight.SemiBold, fontSize = 9.sp)
}

/**
 * How many of a cell's pills fit in [available] height, all in pixels: the
 * most pills whose heights plus [gap]s fit, reserving a "+N more" line
 * ([moreHeight] plus a gap) whenever some are left out. Zero means not even
 * one pill fits next to that line; the cell then shows its entry count.
 */
internal fun fitCount(heights: List<Float>, available: Float, gap: Float, moreHeight: Float): Int =
    fitCount(heights.size, available, gap, moreHeight) { heights[it] }

/**
 * [fitCount] over [count] pills whose heights are asked for in order and only
 * until the cell is full: a busy day can hold dozens of entries, but only the
 * first few can ever fit, so the rest are never measured.
 */
internal inline fun fitCount(count: Int, available: Float, gap: Float, moreHeight: Float, height: (Int) -> Float): Int {
    var used = 0f
    var best = 0
    for (n in 1..count) {
        used += height(n - 1) + if (n > 1) gap else 0f
        if (used > available) break
        val needed = if (n == count) used else used + gap + moreHeight
        if (needed <= available) best = n
    }
    return best
}

/**
 * Line heights for the current density and font scale, measured once per
 * (style, density) rather than per cell: a cell's fit is then arithmetic.
 */
internal class CellLineHeights(
    private val measurer: TextMeasurer,
    private val density: Density,
) {
    private fun height(style: TextStyle, text: String = "Ag"): Float = // i18n: a measuring probe, never shown
        measurer.measure(text, style, density = density).size.height.toFloat()

    val titleLine: Float = height(CalendarPillMetrics.titleStyle)
    val titleTwoLines: Float = height(CalendarPillMetrics.titleStyle, "Ag\nAg") // i18n: a measuring probe, never shown
    val meta: Float = height(CalendarPillMetrics.metaStyle)
    val more: Float = height(CalendarGridMetrics.moreStyle) + with(density) { CalendarGridMetrics.MORE_PADDING_VERTICAL.toPx() * 2 }
    val dayRow: Float = maxOf(
        with(density) { CalendarGridMetrics.DAY_NUMBER.toPx() },
        height(CalendarGridMetrics.dayNumberStyle),
    )

    /** One pill's height: padding, one or two title lines, and the time line when shown. */
    fun pill(lines: Int, withTime: Boolean): Float = with(density) {
        CalendarPillMetrics.PADDING_VERTICAL.toPx() * 2 +
            (if (lines > 1) titleTwoLines else titleLine) +
            (if (withTime) CalendarPillMetrics.TITLE_META_GAP.toPx() + meta else 0f)
    }

    /** The lines [title] takes at [widthPx], up to [maxLines]. */
    fun titleLines(title: String, widthPx: Int, maxLines: Int): Int =
        if (maxLines <= 1 || widthPx <= 0) 1
        else measurer.measure(
            title, CalendarPillMetrics.titleStyle, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
            constraints = Constraints(maxWidth = widthPx), density = density,
        ).lineCount
}

/**
 * The Month (6 rows) and 2-Week (2 rows) grid, also the interim body of the
 * Week view until its time grid lands: full-bleed hairline cells filling the
 * height without a vertical scroll, outside-month days dimmed, only today's
 * number circled. Month pills take one line; 2 Weeks and Week take two plus
 * the time. A cell shows as many pills as fit and "+N more", or only its
 * count when none fit; tapping a cell or its "+N more" opens [onOpenDay].
 */
@Composable
internal fun CalendarMonthGrid(
    range: CalendarRange,
    entries: Map<LocalDate, List<CalendarEntry>>,
    today: LocalDate,
    is24Hour: Boolean,
    onOpenDay: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = MaterialTheme.grove
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val lines = remember(measurer, density) { CellLineHeights(measurer, density) }
    val month = range.view == AgendaCalendarView.MONTH
    val maxLines = if (month) 1 else 2
    val shape = RoundedCornerShape(CalendarGridMetrics.GRID_CORNER)
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .clip(shape)
            .background(c.line)
            .border(CalendarGridMetrics.HAIRLINE, c.line, shape)
            .padding(CalendarGridMetrics.HAIRLINE),
    ) {
        val rows = range.weeks
        val hairline = CalendarGridMetrics.HAIRLINE
        val cellHeight = (maxHeight - hairline * (rows.size - 1)) / rows.size
        val cellWidth = (maxWidth - hairline * 6) / 7
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(hairline)) {
            rows.forEach { week ->
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(hairline)) {
                    week.forEach { day ->
                        DayCell(
                            day = day,
                            entries = entries[day].orEmpty(),
                            isToday = day == today,
                            inRange = range.isInRange(day),
                            cellHeight = cellHeight,
                            cellWidth = cellWidth,
                            maxLines = maxLines,
                            showTime = !month,
                            is24Hour = is24Hour,
                            lines = lines,
                            onOpenDay = onOpenDay,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(
    day: LocalDate,
    entries: List<CalendarEntry>,
    isToday: Boolean,
    inRange: Boolean,
    cellHeight: Dp,
    cellWidth: Dp,
    maxLines: Int,
    showTime: Boolean,
    is24Hour: Boolean,
    lines: CellLineHeights,
    onOpenDay: (LocalDate) -> Unit,
    modifier: Modifier,
) {
    val c = MaterialTheme.grove
    val density = LocalDensity.current
    val shown = remember(entries, cellHeight, cellWidth, lines, maxLines, showTime) {
        with(density) {
            val m = CalendarGridMetrics
            val available = cellHeight.toPx() - m.CELL_PADDING_TOP.toPx() - m.CELL_PADDING_BOTTOM.toPx() -
                lines.dayRow - m.CELL_GAP.toPx()
            val textWidth = (
                cellWidth - m.CELL_PADDING_HORIZONTAL * 2 - CalendarPillMetrics.DEADLINE_RAIL -
                    CalendarPillMetrics.PADDING_HORIZONTAL * 2
                ).roundToPx()
            fitCount(entries.size, available, m.PILL_GAP.toPx(), lines.more) { i ->
                val e = entries[i]
                val titleLines = lines.titleLines(e.plainTitle, textWidth, maxLines)
                lines.pill(titleLines, showTime && hasPillTime(e))
            }
        }
    }
    val countOnly = shown == 0 && entries.isNotEmpty()

    val dateText = remember(day) { LocalDates.format(day, "yMMMMEEEEd", "EEEE, MMMM d, yyyy") }
    val dateDescription = if (isToday) stringResource(R.string.agenda_calendar_cell_today, dateText) else dateText
    val header = if (entries.isEmpty()) dateDescription
    else pluralStringResource(R.plurals.agenda_calendar_cell_items, entries.size, dateDescription, entries.size)
    val res = LocalResources.current

    Column(
        modifier
            .background(if (inRange) c.surface else Color.Transparent)
            // One merged node per cell: TalkBack reads the composed description
            // (date, today, count, each entry) rather than the pills' text.
            .clickable(role = Role.Button) { onOpenDay(day) }
            .semantics {
                testTag = "calendar_cell_$day"
                // Built here, not in composition. On a phone this still runs on every page
                // turn (node reuse invalidates semantics whenever an accessibility consumer is
                // active), so each description must stay cheap: see CalendarEntryDescriber.
                contentDescription = buildList {
                    add(header)
                    entries.forEach { e -> add(calendarEntryDescription(res, e, pillTime(e, is24Hour))) }
                }.joinToString(", ") // i18n: list separator between already-localized parts.
            }
            .clipToBounds()
            .padding(
                start = CalendarGridMetrics.CELL_PADDING_HORIZONTAL,
                top = CalendarGridMetrics.CELL_PADDING_TOP,
                end = CalendarGridMetrics.CELL_PADDING_HORIZONTAL,
                bottom = CalendarGridMetrics.CELL_PADDING_BOTTOM,
            )
            .alpha(if (inRange) 1f else CalendarGridMetrics.OUTSIDE_ALPHA),
        verticalArrangement = Arrangement.spacedBy(CalendarGridMetrics.CELL_GAP),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = CalendarGridMetrics.DAY_ROW_PADDING),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .sizeIn(minWidth = CalendarGridMetrics.DAY_NUMBER, minHeight = CalendarGridMetrics.DAY_NUMBER)
                    .clip(CircleShape)
                    .background(if (isToday) c.accent else Color.Transparent),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    day.dayOfMonth.toString(),
                    style = CalendarGridMetrics.dayNumberStyle,
                    color = if (isToday) c.accentInk else c.ink,
                    maxLines = 1,
                )
            }
            if (countOnly) {
                Text(
                    entries.size.toString(),
                    style = CalendarGridMetrics.moreStyle,
                    color = c.ink3,
                    maxLines = 1,
                    modifier = Modifier
                        .padding(horizontal = CalendarGridMetrics.MORE_PADDING_HORIZONTAL)
                        .testTag("calendar_count"),
                )
            }
        }
        if (shown > 0) {
            // Natural height, never squeezed by the cell: fitCount already decided what fits.
            Column(
                Modifier.wrapContentHeight(Alignment.Top, unbounded = true),
                verticalArrangement = Arrangement.spacedBy(CalendarGridMetrics.PILL_GAP),
            ) {
                // Only the shown pills' times are formatted; TalkBack's are built in semantics.
                val times = remember(entries, shown, showTime, is24Hour) {
                    List(shown) { if (showTime) pillTime(entries[it], is24Hour) else null }
                }
                for (i in 0 until shown) {
                    CalendarPill(entries[i], times[i], maxLines, describe = false)
                }
                if (shown < entries.size) {
                    Text(
                        pluralStringResource(R.plurals.agenda_calendar_more, entries.size - shown, entries.size - shown),
                        style = CalendarGridMetrics.moreStyle,
                        color = c.ink3,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(
                                horizontal = CalendarGridMetrics.MORE_PADDING_HORIZONTAL,
                                vertical = CalendarGridMetrics.MORE_PADDING_VERTICAL,
                            )
                            .testTag("calendar_more"),
                    )
                }
            }
        }
    }
}
