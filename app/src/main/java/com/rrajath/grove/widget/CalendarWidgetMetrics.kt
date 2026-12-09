package com.rrajath.grove.widget

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.util.TypedValue
import com.rrajath.grove.ui.agenda.calendar.CalendarEntry
import com.rrajath.grove.ui.agenda.calendar.CalendarKind
import com.rrajath.grove.ui.agenda.fitCount

/**
 * Sizes of the calendar widgets, in dp, from mockup `internal/calendar-view/widgets.html`
 * (`internal-docs/DESIGN_SYSTEM.md` › Calendar widgets). Glance has no gap or
 * `spacedBy`, and a Row or Column holds at most 10 children, so the 2dp grid gaps
 * are drawn as 1dp of padding on each inner side of a cell (none on the grid's
 * outer edges, which line up with the card padding).
 */
internal object CalendarWidgetMetrics {
    const val CARD_RADIUS = 24f
    const val CARD_PADDING_TOP = 12f
    const val CARD_PADDING_SIDE = 12f
    const val CARD_PADDING_BOTTOM = 11f
    const val SECTION_GAP = 8f

    const val HEADER_HEIGHT = 24f
    const val HEADER_GAP = 6f
    const val ACTION_GAP = 4f
    const val ICON = 22f
    const val ICON_RADIUS = 7f
    const val BUTTON = 24f
    const val ARROW = 14f
    const val TODAY_PADDING = 6f

    /** Half the 2dp gap between grid cells and rows, padded around every cell. */
    const val GRID_HALF_GAP = 1f

    /** Half the Week strip's 3dp gap between day pills. */
    const val STRIP_HALF_GAP = 1.5f

    const val COMPACT_ROW = 34f
    const val DOT_NUMBER = 19f
    const val BARS_NUMBER = 17f
    const val DOT = 5f
    const val DOT_GAP = 2.5f
    const val MAX_DOTS = 4

    const val CELL_PADDING_TOP = 2.5f
    const val CELL_PADDING_SIDE = 2f
    const val BARS_PADDING_BOTTOM = 2f
    const val CELL_GAP = 2f
    const val BARS_RADIUS = 6f
    const val DOT_CELL_RADIUS = 8f

    const val PILL_PADDING_VERTICAL = 2f
    const val PILL_PADDING_HORIZONTAL = 3.5f
    const val PILL_RADIUS = 4f
    const val PILL_GAP = 2f
    const val PILL_TIME_GAP = 1f
    const val RAIL = 2.5f
    const val DEADLINE_RAIL = 3f
    const val MORE_PADDING_HORIZONTAL = 2f

    /**
     * A cell's Column holds the number row, the pills and "+N more": at most 10
     * children in Glance, so at most 8 pills however tall the widget is.
     */
    const val MAX_PILLS = 8

    const val STRIP_RADIUS = 11f
    const val STRIP_PADDING_VERTICAL = 5f
    const val STRIP_PADDING_SIDE = 2f
    const val STRIP_GAP = 3f

    const val LIST_RULE = 1f
    const val LIST_PADDING_TOP = 7f
    const val LIST_ROW_GAP = 4f
    const val LIST_HEADER_PADDING = 2f
    const val ROW_RADIUS = 10f
    const val ROW_PADDING_VERTICAL = 5f
    const val ROW_PADDING_SIDE = 7f
    const val ROW_GAP = 8f
    const val ROW_LEAD = 15f
    const val ROW_CHECK_INNER = 12f
    const val ROW_EVENT_DOT = 7f
    const val CHIP_RADIUS = 5f
    const val CHIP_PADDING_VERTICAL = 1.5f
    const val CHIP_PADDING_SIDE = 5f
    const val EMPTY_PADDING_VERTICAL = 14f
    const val EMPTY_PADDING_SIDE = 6f
    const val VIEW_ALL_PADDING_SIDE = 8f
    const val VIEW_ALL_PADDING_VERTICAL = 9f

    const val OUTSIDE_ALPHA = 0.35f
    const val DONE_DOT_ALPHA = 0.65f
    const val DONE_ROW_ALPHA = 0.55f
    const val TIME_ALPHA = 0.88f

    // Text sizes in sp, before the Agenda widget's font size scale.
    const val TITLE_SP = 13f
    const val TODAY_SP = 9.5f
    const val PLUS_SP = 14f
    const val WEEKDAY_SP = 9f
    const val DOT_NUMBER_SP = 10f
    const val BARS_NUMBER_SP = 9.5f
    const val PILL_TITLE_SP = 9f
    const val PILL_TIME_SP = 8.5f
    const val MORE_SP = 8.5f
    const val LIST_DATE_SP = 11f
    const val LIST_COUNT_SP = 10f
    const val ROW_TITLE_SP = 11.5f
    const val CHIP_SP = 9.5f
    const val CHECK_MARK_SP = 9f
    const val EMPTY_SP = 12.5f
    const val VIEW_ALL_SP = 12f

    /** Rail width of an entry's pill: wider for a deadline, as in the Calendar tab. */
    fun rail(kind: CalendarKind): Float = if (kind == CalendarKind.DEADLINE) DEADLINE_RAIL else RAIL

    /**
     * Line heights (dp) of the grid's text at the current scale, as a Glance
     * `TextView` lays them out (font padding included).
     */
    data class Lines(val weekday: Float, val pillTitle: Float, val pillTime: Float, val more: Float, val header: Float)

    /** Height of one pill: padding, [titleLines] title lines and, when [timed], the time line under them. */
    fun pillHeight(titleLines: Int, timed: Boolean, lines: Lines): Float =
        2 * PILL_PADDING_VERTICAL + titleLines * lines.pillTitle + if (timed) PILL_TIME_GAP + lines.pillTime else 0f

    /**
     * Height of one bars-grid row (a cell with its gap halves) in a widget
     * [widgetHeight] dp tall holding [weeks] rows: what is left under the card
     * padding, header and weekday row, split evenly.
     */
    fun barsRowHeight(widgetHeight: Float, weeks: Int, lines: Lines): Float {
        val chrome = CARD_PADDING_TOP + maxOf(HEADER_HEIGHT, lines.header) + SECTION_GAP + lines.weekday +
            SECTION_GAP + CARD_PADDING_BOTTOM
        return (widgetHeight - chrome) / weeks
    }

    /**
     * Height a bars cell has for its pills and "+N more", under its date number.
     * Takes both gap halves off every row, so a middle row (the shortest) fits too.
     */
    fun barsBodyHeight(rowHeight: Float): Float =
        rowHeight - 2 * GRID_HALF_GAP - CELL_PADDING_TOP - BARS_PADDING_BOTTOM - BARS_NUMBER - CELL_GAP

    /** Width (dp) a pill's title has in a middle bars cell of a widget [widgetWidth] dp wide. */
    fun pillTextWidth(widgetWidth: Float, kind: CalendarKind): Float {
        // Every cell gets a seventh of the width, gap padding included; a middle one pads both sides.
        val cell = (widgetWidth - 2 * CARD_PADDING_SIDE) / 7f - 2 * GRID_HALF_GAP
        return cell - 2 * CELL_PADDING_SIDE - 2 * PILL_PADDING_HORIZONTAL - rail(kind)
    }

    /**
     * How many of [entries] fit as pills in [body] dp, leaving room for "+N more"
     * when some don't; zero means the cell shows only its count. [titleLines] gives
     * each entry's title line count and [timed] whether it shows a time line.
     */
    fun fit(
        entries: List<CalendarEntry>,
        body: Float,
        lines: Lines,
        titleLines: (CalendarEntry) -> Int,
        timed: (CalendarEntry) -> Boolean,
    ): Int = minOf(
        MAX_PILLS,
        fitCount(entries.size, body, PILL_GAP, lines.more) { i ->
            pillHeight(titleLines(entries[i]), timed(entries[i]), lines)
        },
    )
}

/**
 * Measures the widget's text with the fonts a Glance `TextView` gets
 * (`FontFamily.SansSerif` and `FontFamily.Monospace`), so cell fitting uses real
 * line heights and title widths at the current scale.
 */
internal class CalendarWidgetTextMeasure(context: Context, private val scale: Float) {
    private val dm = context.resources.displayMetrics

    private fun paint(sizeSp: Float, typeface: Typeface) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.typeface = typeface
        // The same sp conversion a TextView applies, Android 14's non-linear scaling included.
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sizeSp * scale, dm)
    }

    private val sans = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    private val mono = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)

    // Measured bold, a little wider than Medium: a title is never thought to fit when it wraps.
    private val pillTitlePaint = paint(CalendarWidgetMetrics.PILL_TITLE_SP, sans)

    private fun lineHeight(p: Paint): Float = p.fontMetricsInt.let { (it.bottom - it.top).toFloat() } / dm.density

    val lines = CalendarWidgetMetrics.Lines(
        weekday = lineHeight(paint(CalendarWidgetMetrics.WEEKDAY_SP, mono)),
        pillTitle = lineHeight(pillTitlePaint),
        pillTime = lineHeight(paint(CalendarWidgetMetrics.PILL_TIME_SP, mono)),
        more = lineHeight(paint(CalendarWidgetMetrics.MORE_SP, mono)),
        header = lineHeight(paint(CalendarWidgetMetrics.TITLE_SP, sans)),
    )

    /** One line when [title] fits in [widthDp] at the pill title size, else [maxLines] (it wraps, clamped there). */
    fun titleLines(title: String, widthDp: Float, maxLines: Int): Int =
        if (maxLines <= 1 || pillTitlePaint.measureText(title) / dm.density <= widthDp) 1 else maxLines
}
