package com.rrajath.grove.widget

import android.content.Intent
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceModifier
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextDecoration
import androidx.glance.unit.ColorProvider
import com.rrajath.grove.MainActivity
import com.rrajath.grove.PerfTrace
import com.rrajath.grove.R
import com.rrajath.grove.org.LocalDates
import com.rrajath.grove.search.NoteMeta
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.ui.agenda.AgendaRow
import com.rrajath.grove.ui.agenda.AgendaViewModel
import com.rrajath.grove.ui.agenda.calendar.CalendarEntry
import com.rrajath.grove.ui.agenda.calendar.CalendarKind
import com.rrajath.grove.ui.agenda.calendar.CalendarProjection
import com.rrajath.grove.ui.agenda.isEvent
import com.rrajath.grove.ui.agenda.pillTime
import com.rrajath.grove.ui.components.orgInlinePlainText
import com.rrajath.grove.ui.theme.GroveColors
import java.time.LocalDate
import com.rrajath.grove.widget.CalendarWidgetMetrics as M

private const val TAG = "GroveWidget" // i18n: log tag

/**
 * One list row: the Day Detail sheet's [row] for a heading, and the first of that
 * heading's entries on the day, which gives its kind chip and time.
 */
internal data class CalendarWidgetListItem(val row: AgendaRow, val entry: CalendarEntry?)

/**
 * The selected day's rows, in the Day Detail sheet's order and grouping
 * ([AgendaViewModel.calendarDayRows], built from [dayEntries] rather than a second
 * projection of the day), each paired with its first entry in [dayEntries].
 */
internal fun calendarWidgetListItems(
    notes: List<NoteMeta>,
    day: LocalDate,
    today: LocalDate,
    settings: GroveSettings,
    is24Hour: Boolean,
    dayEntries: List<CalendarEntry>,
): List<CalendarWidgetListItem> {
    val first = HashMap<Pair<String, Int>, CalendarEntry>()
    for (e in dayEntries) first.putIfAbsent(e.fileName to e.lineIndex, e)
    return AgendaViewModel.calendarDayRows(notes, day, today, settings, is24Hour, dayEntries)
        .map { CalendarWidgetListItem(it, first[it.fileName to it.lineIndex]) }
}

/**
 * W2 and W3: a rule, then (W2 only) the selected date and its item count, then the
 * day's rows in a scrolling list, capped at [WidgetPaging.MAX_TOTAL_ROWS] with
 * "View all" into the day's sheet past that.
 */
@Composable
internal fun DayList(
    ui: CalendarWidgetUi,
    notes: List<NoteMeta>,
    settings: GroveSettings,
    entries: Map<LocalDate, List<CalendarEntry>>,
    modifier: GlanceModifier,
) {
    val context = ui.context
    val colors = ui.colors
    val day = ui.page.selected
    val today = ui.today
    val items = remember(notes, day, today, settings, ui.is24Hour) {
        try {
            // The selected day is on the page, so its entries are normally placed already.
            val dayEntries = entries[day]
                ?: PerfTrace.section(PerfTrace.CALENDAR_WIDGET_PROJECTION) {
                    CalendarProjection.entries(notes, listOf(day), today, settings.agendaCalendarShowDone)
                }[day].orEmpty()
            calendarWidgetListItems(notes, day, today, settings, ui.is24Hour, dayEntries)
        } catch (e: Exception) {
            Log.e(TAG, "failed to build the calendar widget's day list; showing none", e)
            emptyList()
        }
    }
    Column(modifier = modifier.fillMaxWidth()) {
        Box(modifier = GlanceModifier.fillMaxWidth().height(M.LIST_RULE.dp).background(ColorProvider(colors.line))) {}
        val hasHeader = ui.layout == CalendarWidgetLayout.MONTH_AGENDA
        if (hasHeader) ListHeader(ui, day, items.size, GlanceModifier.padding(top = M.LIST_PADDING_TOP.dp))
        val top = if (hasHeader) M.LIST_ROW_GAP else M.LIST_PADDING_TOP
        if (items.isEmpty()) {
            Box(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .padding(top = top.dp)
                    .padding(horizontal = M.EMPTY_PADDING_SIDE.dp, vertical = M.EMPTY_PADDING_VERTICAL.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    context.getString(R.string.calendar_widget_clear_day),
                    style = ui.text(colors.ink3, M.EMPTY_SP, weight = FontWeight.Normal, align = TextAlign.Center),
                )
            }
        } else {
            val shown = items.take(WidgetPaging.MAX_TOTAL_ROWS)
            LazyColumn(modifier = GlanceModifier.fillMaxWidth().defaultWeight().padding(top = top.dp)) {
                items(shown, itemId = { rowItemId(it.row.fileName, it.row.lineIndex) }) { item ->
                    ListRow(ui, item)
                }
                if (items.size > shown.size) {
                    item(itemId = "calendar-view-all".hashCode().toLong()) {
                        ViewAllRow(ui, day)
                    }
                }
            }
        }
    }
}

@Composable
private fun ListHeader(ui: CalendarWidgetUi, day: LocalDate, count: Int, modifier: GlanceModifier) {
    val context = ui.context
    val short = LocalDates.format(day, "MMMEd", "EEE, MMM d")
    val date = if (day == ui.today) context.getString(R.string.calendar_widget_list_today, short) else short
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = M.LIST_HEADER_PADDING.dp, end = M.LIST_HEADER_PADDING.dp, bottom = M.LIST_HEADER_PADDING.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            date.uppercaseForWidget(context.resources),
            modifier = GlanceModifier.defaultWeight(),
            maxLines = 1,
            style = ui.text(ui.colors.ink2, M.LIST_DATE_SP, weight = FontWeight.Bold),
        )
        Text(
            context.resources.getQuantityString(R.plurals.agenda_header_calendar_items, count, count),
            maxLines = 1,
            style = ui.text(ui.colors.ink3, M.LIST_COUNT_SP, mono = true, weight = FontWeight.Normal),
        )
    }
}

/** The chip's kind glyph, as the mockup's `kindGlyph`. */
private fun kindGlyph(kind: CalendarKind): String = when (kind) {
    CalendarKind.SCHEDULED -> "◷" // i18n: a symbol
    CalendarKind.DEADLINE -> "⚑" // i18n: a symbol
    CalendarKind.ACTIVE -> "●" // i18n: a symbol
}

/** A kind chip's text and fill: SCHEDULED blue, DEADLINE red, an active timestamp violet. */
private fun chipColors(colors: GroveColors, kind: CalendarKind) = when (kind) {
    CalendarKind.SCHEDULED -> colors.blue to colors.blueSoft
    CalendarKind.DEADLINE -> colors.red to colors.redSoft
    CalendarKind.ACTIVE -> colors.violet to colors.violetSoft
}

@Composable
private fun ListRow(ui: CalendarWidgetUi, item: CalendarWidgetListItem) {
    val context = ui.context
    val colors = ui.colors
    val row = item.row
    val alpha = if (row.isDone) M.DONE_ROW_ALPHA else 1f
    val title = orgInlinePlainText(row.displayTitle)
    val open = Intent(Intent.ACTION_VIEW, noteUri(row)).setClass(context, MainActivity::class.java)
    Box(modifier = GlanceModifier.fillMaxWidth().padding(bottom = M.LIST_ROW_GAP.dp)) {
        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .cornerRadius(M.ROW_RADIUS.dp)
                .background(ColorProvider(colors.bg.dim(alpha)))
                .padding(horizontal = M.ROW_PADDING_SIDE.dp, vertical = M.ROW_PADDING_VERTICAL.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RowLead(ui, row, title, alpha)
            // The title and chip open the note; the lead is its own tap target, so taps never nest.
            Row(
                modifier = GlanceModifier
                    .defaultWeight()
                    .padding(start = M.ROW_GAP.dp)
                    .clickable(actionStartActivity(open)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    title,
                    modifier = GlanceModifier.defaultWeight(),
                    maxLines = 1,
                    style = ui.text(
                        (if (row.isDone) colors.ink3 else colors.ink).dim(alpha),
                        M.ROW_TITLE_SP,
                        decoration = if (row.isDone) TextDecoration.LineThrough else null,
                    ),
                )
                item.entry?.let { entry ->
                    val (fg, bg) = chipColors(colors, entry.kind)
                    val glyph = kindGlyph(entry.kind)
                    val chip = pillTime(entry, ui.is24Hour)?.let { "$glyph ${bidiIsolate(it)}" } ?: glyph // i18n: a glyph and a localized time
                    Box(modifier = GlanceModifier.padding(start = M.ROW_GAP.dp)) {
                        Box(
                            modifier = GlanceModifier
                                .cornerRadius(M.CHIP_RADIUS.dp)
                                .background(ColorProvider(bg.dim(alpha)))
                                .padding(horizontal = M.CHIP_PADDING_SIDE.dp, vertical = M.CHIP_PADDING_VERTICAL.dp),
                        ) {
                            Text(chip, maxLines = 1, style = ui.text(fg.dim(alpha), M.CHIP_SP, mono = true))
                        }
                    }
                }
            }
        }
    }
}

/**
 * A 15dp lead: a hollow ring that marks the heading done (the Agenda widget's
 * [MarkDoneAction], with the same parameters), a filled green check once done, or
 * a violet dot for an event (a heading with no TODO keyword).
 */
@Composable
private fun RowLead(ui: CalendarWidgetUi, row: AgendaRow, title: String, alpha: Float) {
    val colors = ui.colors
    val box = GlanceModifier.size(M.ROW_LEAD.dp)
    when {
        row.isEvent -> Box(modifier = box, contentAlignment = Alignment.Center) {
            Box(modifier = GlanceModifier.size(M.ROW_EVENT_DOT.dp).shape(R.drawable.widget_circle, colors.violet.dim(alpha), colors.bg)) {}
        }
        row.isDone -> Box(modifier = box.shape(R.drawable.widget_circle, colors.green.dim(alpha), colors.bg), contentAlignment = Alignment.Center) {
            Text("✓", style = ui.text(colors.greenInk.dim(alpha), M.CHECK_MARK_SP)) // i18n: a symbol
        }
        // No border in Glance: the ring is a line2 circle with a smaller bg circle on top.
        else -> Box(
            modifier = box
                .shape(R.drawable.widget_circle, colors.line2, colors.bg)
                .clickable(actionRunCallback<MarkDoneAction>(markDoneParameters(row)))
                .semantics { contentDescription = ui.context.getString(R.string.calendar_widget_mark_done, title) },
            contentAlignment = Alignment.Center,
        ) {
            Box(modifier = GlanceModifier.size(M.ROW_CHECK_INNER.dp).shape(R.drawable.widget_circle, colors.bg, colors.bg)) {}
        }
    }
}

/** Past the row cap: opens the day's sheet in the app, styled as the Agenda widget's "view all". */
@Composable
private fun ViewAllRow(ui: CalendarWidgetUi, day: LocalDate) {
    Box(modifier = GlanceModifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            modifier = GlanceModifier
                .padding(horizontal = M.VIEW_ALL_PADDING_SIDE.dp, vertical = M.VIEW_ALL_PADDING_VERTICAL.dp)
                .clickable(actionStartActivity(calendarIntent(ui.context, ui.layout.view, day, sheet = true))),
        ) {
            Text(ui.context.getString(R.string.widget_view_all), style = ui.text(ui.colors.accent, M.VIEW_ALL_SP))
        }
    }
}
