package com.rrajath.grove.widget

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextDecoration
import androidx.glance.unit.ColorProvider
import com.rrajath.grove.R
import com.rrajath.grove.ui.agenda.calendar.CalendarEntry
import com.rrajath.grove.ui.agenda.hasPillTime
import com.rrajath.grove.ui.agenda.pillColors
import com.rrajath.grove.ui.agenda.pillTime
import java.time.LocalDate
import com.rrajath.grove.widget.CalendarWidgetMetrics as M

/**
 * Padding that draws half a gap on each inner side of item [index] of [count]:
 * Glance has no gap, and a Row or Column can't hold Spacers between 7 cells
 * (10 children at most). The outer edges get none, so the grid lines up with the
 * card padding.
 */
private fun GlanceModifier.gapPadding(index: Int, count: Int, half: Float, vertical: Boolean = false): GlanceModifier {
    val before = if (index == 0) 0f else half
    val after = if (index == count - 1) 0f else half
    return if (vertical) padding(top = before.dp, bottom = after.dp) else padding(start = before.dp, end = after.dp)
}

/** W1 Month grid and W4 2-week grid: rows of tall cells holding kind-styled mini pills. */
@Composable
internal fun BarsGrid(ui: CalendarWidgetUi, entries: Map<LocalDate, List<CalendarEntry>>, modifier: GlanceModifier) {
    val context = ui.context
    val measure = remember(ui.scale) { CalendarWidgetTextMeasure(context, ui.scale) }
    val size = LocalSize.current
    val weeks = ui.page.weeks
    val body = M.barsBodyHeight(M.barsRowHeight(size.height.value, weeks.size, measure.lines))
    val twoLine = ui.layout == CalendarWidgetLayout.TWO_WEEK_GRID
    val titleLines = { e: CalendarEntry ->
        measure.titleLines(e.plainTitle, M.pillTextWidth(size.width.value, e.kind), if (twoLine) 2 else 1)
    }
    val timed = { e: CalendarEntry -> twoLine && hasPillTime(e) }
    val pillHeight = { e: CalendarEntry -> M.pillHeight(titleLines(e), timed(e), measure.lines) }
    Column(modifier = modifier.fillMaxWidth()) {
        weeks.forEachIndexed { r, week ->
            Row(modifier = GlanceModifier.fillMaxWidth().defaultWeight().gapPadding(r, weeks.size, M.GRID_HALF_GAP, vertical = true)) {
                week.forEachIndexed { c, day ->
                    val dayEntries = entries[day].orEmpty()
                    BarsCell(
                        ui,
                        GlanceModifier.defaultWeight().fillMaxHeight().gapPadding(c, 7, M.GRID_HALF_GAP),
                        day,
                        dayEntries,
                        shown = M.fit(dayEntries, body, measure.lines, titleLines, timed),
                        twoLine,
                        pillHeight,
                    )
                }
            }
        }
    }
}

@Composable
private fun BarsCell(
    ui: CalendarWidgetUi,
    modifier: GlanceModifier,
    day: LocalDate,
    entries: List<CalendarEntry>,
    shown: Int,
    twoLine: Boolean,
    pillHeight: (CalendarEntry) -> Float,
) {
    val context = ui.context
    val colors = ui.colors
    // Only the Month grid dims the days of the months around it.
    val alpha = if (ui.layout == CalendarWidgetLayout.MONTH_GRID && !ui.page.range.isInRange(day)) M.OUTSIDE_ALPHA else 1f
    val countOnly = shown == 0 && entries.isNotEmpty()
    Box(modifier = modifier) {
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .cornerRadius(M.BARS_RADIUS.dp)
                .background(ColorProvider(colors.bg.dim(alpha)))
                .padding(
                    start = M.CELL_PADDING_SIDE.dp,
                    end = M.CELL_PADDING_SIDE.dp,
                    top = M.CELL_PADDING_TOP.dp,
                    bottom = M.BARS_PADDING_BOTTOM.dp,
                )
                .clickable(actionStartActivity(calendarIntent(context, ui.layout.view, day, sheet = true)))
                .semantics {
                    contentDescription = calendarCellDescription(context, day, day == ui.today, isSelected = false, entries.size)
                },
        ) {
            Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                DateNumber(ui, day, M.BARS_NUMBER, M.BARS_NUMBER_SP, alpha)
                if (countOnly) {
                    Text(
                        entries.size.toString(),
                        modifier = GlanceModifier.defaultWeight().padding(horizontal = M.MORE_PADDING_HORIZONTAL.dp),
                        maxLines = 1,
                        style = ui.text(colors.ink3.dim(alpha), M.MORE_SP, mono = true, align = TextAlign.End),
                    )
                }
            }
            for (i in 0 until shown) {
                MiniPill(ui, entries[i], twoLine, alpha, pillHeight(entries[i]), GlanceModifier.padding(top = M.CELL_GAP.dp))
            }
            if (shown in 1 until entries.size) {
                val more = entries.size - shown
                Text(
                    bidiIsolate(context.resources.getQuantityString(R.plurals.agenda_calendar_more, more, more)),
                    modifier = GlanceModifier.padding(
                        top = M.PILL_GAP.dp,
                        start = M.MORE_PADDING_HORIZONTAL.dp,
                        end = M.MORE_PADDING_HORIZONTAL.dp,
                    ),
                    maxLines = 1,
                    style = ui.text(colors.ink3.dim(alpha), M.MORE_SP, mono = true),
                )
            }
        }
    }
}

/**
 * One entry as a mini pill: the kind's soft fill with its rail on the start side,
 * a one-line title (W1) or a two-line title with the time under it (W4).
 */
@Composable
private fun MiniPill(
    ui: CalendarWidgetUi,
    entry: CalendarEntry,
    twoLine: Boolean,
    alpha: Float,
    height: Float,
    modifier: GlanceModifier,
) {
    val pc = pillColors(entry, ui.colors)
    val time = if (twoLine) pillTime(entry, ui.is24Hour)?.let(::bidiIsolate) else null
    Box(modifier = modifier.fillMaxWidth()) {
        // The soft fills are translucent, so the rail is its own strip at the start
        // edge (mirrored in RTL), not a background showing through padding. The pill
        // gets the height the cell fit measured: an empty fillMaxHeight strip in a
        // wrap-height row would stretch it to the whole cell.
        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .height(height.dp)
                .cornerRadius(M.PILL_RADIUS.dp)
                .background(ColorProvider(pc.fill.dim(alpha))),
        ) {
            Box(
                modifier = GlanceModifier
                    .width(M.rail(entry.kind).dp)
                    .fillMaxHeight()
                    .background(ColorProvider(pc.rail.dim(alpha))),
            ) {}
            Column(
                modifier = GlanceModifier
                    .defaultWeight()
                    .padding(horizontal = M.PILL_PADDING_HORIZONTAL.dp, vertical = M.PILL_PADDING_VERTICAL.dp),
            ) {
                Text(
                    entry.plainTitle,
                    maxLines = if (twoLine) 2 else 1,
                    style = ui.text(
                        pc.text.dim(alpha),
                        M.PILL_TITLE_SP,
                        decoration = if (entry.isDone) TextDecoration.LineThrough else null,
                    ),
                )
                if (time != null) {
                    Text(
                        time,
                        modifier = GlanceModifier.padding(top = M.PILL_TIME_GAP.dp),
                        maxLines = 1,
                        style = ui.text(pc.text.dim(alpha * M.TIME_ALPHA), M.PILL_TIME_SP, mono = true),
                    )
                }
            }
        }
    }
}

/** Selects [day] in this widget, keeping its range. */
private fun selectDay(ui: CalendarWidgetUi, day: LocalDate) = actionRunCallback<CalendarSelectDayAction>(
    actionParametersOf(
        CalendarWidgetParams.LAYOUT to ui.layout.storageKey,
        CalendarWidgetParams.DATE to day.toString(),
    ),
)

/** W2: a compact month of fixed-height cells with kind dots; a tap selects the day. */
@Composable
internal fun DotGrid(ui: CalendarWidgetUi, entries: Map<LocalDate, List<CalendarEntry>>, modifier: GlanceModifier) {
    val weeks = ui.page.weeks
    Column(modifier = modifier.fillMaxWidth()) {
        weeks.forEachIndexed { r, week ->
            val top = if (r == 0) 0f else M.GRID_HALF_GAP
            val bottom = if (r == weeks.size - 1) 0f else M.GRID_HALF_GAP
            Row(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .height((M.COMPACT_ROW + top + bottom).dp)
                    .padding(top = top.dp, bottom = bottom.dp),
            ) {
                week.forEachIndexed { c, day ->
                    Box(modifier = GlanceModifier.defaultWeight().fillMaxHeight().gapPadding(c, 7, M.GRID_HALF_GAP)) {
                        DotCell(ui, day, entries[day].orEmpty())
                    }
                }
            }
        }
    }
}

@Composable
private fun DotCell(ui: CalendarWidgetUi, day: LocalDate, entries: List<CalendarEntry>) {
    val colors = ui.colors
    val selected = day == ui.page.selected
    val alpha = if (ui.page.range.isInRange(day)) 1f else M.OUTSIDE_ALPHA
    val base = GlanceModifier.fillMaxSize()
    Box(
        modifier = (if (selected) base.shape(R.drawable.widget_fill_r8, colors.accentSoft.dim(alpha), colors.surface) else base)
            .clickable(selectDay(ui, day))
            .semantics {
                contentDescription = calendarCellDescription(ui.context, day, day == ui.today, selected, entries.size)
            },
    ) {
        val inner = GlanceModifier.fillMaxSize()
        Box(
            modifier = (if (selected) inner.shape(R.drawable.widget_stroke_r8, colors.accent.dim(alpha), colors.surface) else inner)
                .padding(top = M.CELL_PADDING_TOP.dp, start = M.CELL_PADDING_SIDE.dp, end = M.CELL_PADDING_SIDE.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                DateNumber(ui, day, M.DOT_NUMBER, M.DOT_NUMBER_SP, alpha)
                if (entries.isNotEmpty()) {
                    Box(modifier = GlanceModifier.padding(top = M.CELL_GAP.dp)) {
                        Dots(dotColors(colors, entries), alpha, if (selected) colors.accentSoft.flattenOver(colors.surface) else colors.surface)
                    }
                }
            }
        }
    }
}

/** W3: seven day pills with the weekday letter, date and kind dots; a tap selects the day. */
@Composable
internal fun WeekStrip(ui: CalendarWidgetUi, entries: Map<LocalDate, List<CalendarEntry>>, modifier: GlanceModifier) {
    val days = ui.page.days
    // A CSS grid row is as tall as its tallest pill: when any day has dots, every pill keeps their line.
    val dotLine = days.any { entries[it].orEmpty().isNotEmpty() }
    Row(modifier = modifier.fillMaxWidth()) {
        days.forEachIndexed { i, day ->
            Box(modifier = GlanceModifier.defaultWeight().gapPadding(i, days.size, M.STRIP_HALF_GAP)) {
                DayPill(ui, day, entries[day].orEmpty(), dotLine)
            }
        }
    }
}

@Composable
private fun DayPill(ui: CalendarWidgetUi, day: LocalDate, entries: List<CalendarEntry>, dotLine: Boolean) {
    val colors = ui.colors
    val selected = day == ui.page.selected
    Box(
        modifier = GlanceModifier
            .fillMaxWidth()
            .cornerRadius(M.STRIP_RADIUS.dp)
            .background(ColorProvider(if (selected) colors.accentSoft else colors.bg))
            .clickable(selectDay(ui, day))
            .semantics {
                contentDescription = calendarCellDescription(ui.context, day, day == ui.today, selected, entries.size)
            },
    ) {
        val inner = GlanceModifier.fillMaxWidth()
        Column(
            modifier = (if (selected) inner.shape(R.drawable.widget_stroke_r11, colors.accent, colors.surface) else inner)
                .padding(horizontal = M.STRIP_PADDING_SIDE.dp, vertical = M.STRIP_PADDING_VERTICAL.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                weekdayLetter(ui, day.dayOfWeek),
                maxLines = 1,
                style = ui.text(colors.ink3, M.WEEKDAY_SP, mono = true),
            )
            Box(modifier = GlanceModifier.padding(top = M.STRIP_GAP.dp)) {
                DateNumber(ui, day, M.DOT_NUMBER, M.DOT_NUMBER_SP, 1f)
            }
            if (dotLine) {
                // Height on the inner box: Glance counts padding inside a set height.
                Box(modifier = GlanceModifier.padding(top = M.STRIP_GAP.dp)) {
                    Box(modifier = GlanceModifier.height(M.DOT.dp)) {
                        Dots(dotColors(colors, entries), 1f, if (selected) colors.accentSoft.flattenOver(colors.bg) else colors.bg)
                    }
                }
            }
        }
    }
}
