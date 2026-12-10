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
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.itemsIndexed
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
import com.rrajath.grove.ui.agenda.pillColors
import com.rrajath.grove.ui.agenda.pillTime
import java.time.LocalDate
import java.util.IdentityHashMap
import kotlin.math.floor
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

/**
 * W1 Month grid and W4 2-week grid: rows of tall cells holding kind-styled pills.
 *
 * Month grid draws each week row as a `LazyColumn` item: Glance gives a layout at
 * most 500 view ids and each list item its own 500 again, and a busy six-week
 * month of railed pills passes 500 in one layout. List items can't weight-fill
 * the list, so each row gets the height [M.barsRowHeight] computes, rounded down
 * to whole pixels so the rows never add up to more than the list (it would scroll).
 */
@Composable
internal fun BarsGrid(ui: CalendarWidgetUi, entries: Map<LocalDate, List<CalendarEntry>>, modifier: GlanceModifier) {
    val context = ui.context
    val measure = remember(ui.scale) { CalendarWidgetTextMeasure(context, ui.scale) }
    val size = LocalSize.current
    val weeks = ui.page.weeks
    val rowHeight = M.barsRowHeight(size.height.value, weeks.size, measure.lines)
    val twoWeek = ui.layout == CalendarWidgetLayout.TWO_WEEK_GRID
    val body = M.barsBodyHeight(rowHeight)
    val width = size.width.value
    val fit = remember(measure, body, width, twoWeek, ui.is24Hour, entries) { BarsFit(ui, measure, body, width, twoWeek) }
    if (twoWeek) {
        Column(modifier = modifier.fillMaxWidth()) {
            weeks.forEachIndexed { r, week ->
                BarsRow(ui, entries, week, fit, GlanceModifier.fillMaxWidth().defaultWeight().gapPadding(r, weeks.size, M.GRID_HALF_GAP, vertical = true))
            }
        }
    } else {
        val density = context.resources.displayMetrics.density
        val rowDp = floor(rowHeight * density) / density
        LazyColumn(modifier = modifier.fillMaxWidth()) {
            itemsIndexed(weeks, itemId = { _, week -> week.first().toEpochDay() }) { r, week ->
                BarsRow(ui, entries, week, fit, GlanceModifier.fillMaxWidth().height(rowDp.dp).gapPadding(r, weeks.size, M.GRID_HALF_GAP, vertical = true))
            }
        }
    }
}

/**
 * How a bars cell's pills are measured and fitted: Month grid pills are railed
 * with a one-line title, 2-week grid pills are one text (time, then title) on up
 * to two lines, at most [M.TWO_WEEK_MAX_PILLS] a cell. Built once per size,
 * scale and entries ([BarsGrid] remembers it), not on every recomposition.
 */
private class BarsFit(ui: CalendarWidgetUi, measure: CalendarWidgetTextMeasure, val body: Float, width: Float, val twoWeek: Boolean) {
    val dateLine = measure.dateLine(M.BARS_NUMBER_SP)
    private val lines = measure.lines
    private val is24Hour = ui.is24Hour
    private val maxPills = if (twoWeek) M.TWO_WEEK_MAX_PILLS else M.MAX_PILLS

    fun text(e: CalendarEntry): String = if (twoWeek) twoWeekPillText(e, is24Hour) else e.plainTitle

    // Each pill is measured once a draw: [shown] and [height] both ask for its lines.
    // Remembered with the page's entries, so the cache never outlives them.
    private val measured = IdentityHashMap<CalendarEntry, Int>()

    private val titleLines = { e: CalendarEntry ->
        measured.getOrPut(e) {
            measure.titleLines(text(e), M.pillTextWidth(width, e.kind, railed = !twoWeek), if (twoWeek) 2 else 1)
        }
    }

    fun height(e: CalendarEntry): Float = M.pillHeight(titleLines(e), lines)

    fun shown(entries: List<CalendarEntry>): Int = M.fit(entries, body, lines, titleLines, maxPills)
}

@Composable
private fun BarsRow(ui: CalendarWidgetUi, entries: Map<LocalDate, List<CalendarEntry>>, week: List<LocalDate>, fit: BarsFit, modifier: GlanceModifier) {
    Row(modifier = modifier) {
        week.forEachIndexed { c, day ->
            val dayEntries = entries[day].orEmpty()
            BarsCell(ui, GlanceModifier.defaultWeight().fillMaxHeight().gapPadding(c, 7, M.GRID_HALF_GAP), day, dayEntries, fit)
        }
    }
}

@Composable
private fun BarsCell(
    ui: CalendarWidgetUi,
    modifier: GlanceModifier,
    day: LocalDate,
    entries: List<CalendarEntry>,
    fit: BarsFit,
) {
    val context = ui.context
    val colors = ui.colors
    // Only the Month grid dims the days of the months around it.
    val alpha = if (ui.layout == CalendarWidgetLayout.MONTH_GRID && !ui.page.range.isInRange(day)) M.OUTSIDE_ALPHA else 1f
    val shown = fit.shown(entries)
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
            if (countOnly) {
                Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    DateNumber(ui, day, entries, M.BARS_NUMBER, M.BARS_NUMBER_SP, fit.dateLine, alpha)
                    Text(
                        entries.size.toString(),
                        modifier = GlanceModifier.defaultWeight().padding(horizontal = M.MORE_PADDING_HORIZONTAL.dp),
                        maxLines = 1,
                        style = ui.text(colors.ink3.dim(alpha), M.MORE_SP, mono = true, align = TextAlign.End),
                    )
                }
            } else {
                // Start-aligned by the Column: a Row around it would cost a view in every cell.
                DateNumber(ui, day, entries, M.BARS_NUMBER, M.BARS_NUMBER_SP, fit.dateLine, alpha)
            }
            for (i in 0 until shown) {
                val pillModifier = GlanceModifier.padding(top = M.CELL_GAP.dp)
                if (fit.twoWeek) {
                    FlatPill(ui, entries[i], fit.text(entries[i]), fit.height(entries[i]), pillModifier)
                } else {
                    MiniPill(ui, entries[i], alpha, fit.height(entries[i]), pillModifier)
                }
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

/** W1: one entry as a mini pill, the kind's soft fill with its rail on the start side and a one-line title. */
@Composable
private fun MiniPill(
    ui: CalendarWidgetUi,
    entry: CalendarEntry,
    alpha: Float,
    height: Float,
    modifier: GlanceModifier,
) {
    val pc = pillColors(entry, ui.colors)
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
            Text(
                entry.plainTitle,
                modifier = GlanceModifier
                    .defaultWeight()
                    .padding(horizontal = M.PILL_PADDING_HORIZONTAL.dp, vertical = M.PILL_PADDING_VERTICAL.dp),
                maxLines = 1,
                style = ui.text(
                    pc.text.dim(alpha),
                    M.PILL_TITLE_SP,
                    decoration = if (entry.isDone) TextDecoration.LineThrough else null,
                ),
            )
        }
    }
}

/**
 * What a 2-week grid pill reads: the start time in the device's clock format (bidi
 * isolated, so an RTL title keeps it whole), a space, then the title; only the
 * title when untimed. A range shows only its start: the end would crowd out the title.
 */
internal fun twoWeekPillText(entry: CalendarEntry, is24Hour: Boolean): String =
    pillTime(entry.copy(end = null), is24Hour)?.let { "${bidiIsolate(it)} ${entry.plainTitle}" } ?: entry.plainTitle // i18n: a time, a space, a title

/**
 * W4: one entry as one `Text`, on the kind's soft fill in the kind's color, no
 * rail, wrapping to two lines. One text view has one style, so the time takes the
 * title's. Square-cornered below API 31, like the other pills.
 */
@Composable
private fun FlatPill(ui: CalendarWidgetUi, entry: CalendarEntry, text: String, height: Float, modifier: GlanceModifier) {
    val pc = pillColors(entry, ui.colors)
    // The gap above is the wrapper's padding: Glance paints a fill under a view's own padding.
    Box(modifier = modifier.fillMaxWidth()) {
        Text(
            text,
            modifier = GlanceModifier
                .fillMaxWidth()
                .height(height.dp)
                .cornerRadius(M.PILL_RADIUS.dp)
                .background(ColorProvider(pc.fill))
                .padding(horizontal = M.PILL_PADDING_HORIZONTAL.dp, vertical = M.PILL_PADDING_VERTICAL.dp),
            maxLines = 2,
            style = ui.text(pc.text, M.PILL_TITLE_SP, decoration = if (entry.isDone) TextDecoration.LineThrough else null),
        )
    }
}

/** Selects [day] in this widget, keeping its range. */
private fun selectDay(ui: CalendarWidgetUi, day: LocalDate) = actionRunCallback<CalendarSelectDayAction>(
    actionParametersOf(
        CalendarWidgetParams.LAYOUT to ui.layout.storageKey,
        CalendarWidgetParams.DATE to day.toString(),
    ),
)

/**
 * W2: a compact month of fixed-height cells; a tap selects the day. A day is one
 * tappable date, marked by [dateStyle], with no dots: an unselected day is the
 * date `Text` itself, the grid's gap its own padding. Only the selected day keeps
 * a gap wrapper, so its fill stays off the gap.
 */
@Composable
internal fun DotGrid(ui: CalendarWidgetUi, entries: Map<LocalDate, List<CalendarEntry>>, modifier: GlanceModifier) {
    val measure = remember(ui.scale) { CalendarWidgetTextMeasure(ui.context, ui.scale) }
    val line = measure.dateLine(M.DOT_NUMBER_SP)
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
                    DotCell(ui, day, entries[day].orEmpty(), line, GlanceModifier.defaultWeight().fillMaxHeight().gapPadding(c, 7, M.GRID_HALF_GAP))
                }
            }
        }
    }
}

@Composable
private fun DotCell(ui: CalendarWidgetUi, day: LocalDate, entries: List<CalendarEntry>, line: Float, cell: GlanceModifier) {
    val colors = ui.colors
    val selected = day == ui.page.selected
    val isToday = day == ui.today
    val alpha = if (ui.page.range.isInRange(day)) 1f else M.OUTSIDE_ALPHA
    val tap = GlanceModifier
        .clickable(selectDay(ui, day))
        .semantics { contentDescription = calendarCellDescription(ui.context, day, isToday, selected, entries.size) }
    when {
        selected -> Box(modifier = cell) {
            // The rounded fill is a drawable so it stays round on API 23 to 30; no outline.
            Box(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .shape(R.drawable.widget_fill_r8, colors.accentSoft.dim(alpha), colors.surface)
                    .then(tap),
                contentAlignment = Alignment.Center,
            ) {
                DateNumber(ui, day, entries, M.DOT_NUMBER, M.DOT_NUMBER_SP, line, alpha)
            }
        }
        isToday -> Box(modifier = cell.then(tap), contentAlignment = Alignment.Center) {
            DateNumber(ui, day, entries, M.DOT_NUMBER, M.DOT_NUMBER_SP, line, alpha)
        }
        else -> Text(
            day.dayOfMonth.toString(),
            // A Text can't center itself down its height, so its top padding does (the cell is COMPACT_ROW tall).
            modifier = cell.then(tap).padding(top = centerPad(M.COMPACT_ROW, line).dp),
            maxLines = 1,
            style = ui.dateText(dateStyle(colors, entries, isToday = false, alpha), M.DOT_NUMBER_SP, align = TextAlign.Center),
        )
    }
}

/** W3: seven day pills with the weekday letter and the date; a tap selects the day. */
@Composable
internal fun WeekStrip(ui: CalendarWidgetUi, entries: Map<LocalDate, List<CalendarEntry>>, modifier: GlanceModifier) {
    val measure = remember(ui.scale) { CalendarWidgetTextMeasure(ui.context, ui.scale) }
    val line = measure.dateLine(M.DOT_NUMBER_SP)
    val days = ui.page.days
    Row(modifier = modifier.fillMaxWidth()) {
        days.forEachIndexed { i, day ->
            // Glance paints a fill under a view's own padding, so the gap is a wrapper's.
            Box(modifier = GlanceModifier.defaultWeight().gapPadding(i, days.size, M.STRIP_HALF_GAP)) {
                DayPill(ui, day, entries[day].orEmpty(), line)
            }
        }
    }
}

/** One tappable column: the weekday letter over the date, on the soft accent fill when selected (no outline). */
@Composable
private fun DayPill(ui: CalendarWidgetUi, day: LocalDate, entries: List<CalendarEntry>, line: Float) {
    val colors = ui.colors
    val selected = day == ui.page.selected
    Column(
        modifier = GlanceModifier
            .fillMaxWidth()
            .cornerRadius(M.STRIP_RADIUS.dp)
            .background(ColorProvider(if (selected) colors.accentSoft else colors.bg))
            .clickable(selectDay(ui, day))
            .semantics {
                contentDescription = calendarCellDescription(ui.context, day, day == ui.today, selected, entries.size)
            }
            .padding(horizontal = M.STRIP_PADDING_SIDE.dp, vertical = M.STRIP_PADDING_VERTICAL.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            weekdayLetter(ui, day.dayOfWeek),
            modifier = GlanceModifier.padding(bottom = M.STRIP_GAP.dp),
            maxLines = 1,
            style = ui.text(colors.ink3, M.WEEKDAY_SP, mono = true),
        )
        DateNumber(ui, day, entries, M.DOT_NUMBER, M.DOT_NUMBER_SP, line, 1f)
    }
}
