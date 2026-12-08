package com.rrajath.grove.ui.agenda

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.rrajath.grove.R
import com.rrajath.grove.org.LocalDates
import com.rrajath.grove.ui.agenda.calendar.AllDayLabel
import com.rrajath.grove.ui.agenda.calendar.CalendarEntry
import com.rrajath.grove.ui.agenda.calendar.CalendarKind
import com.rrajath.grove.ui.components.orgInlinePlainText
import com.rrajath.grove.ui.components.orgInlineStartsRtl
import com.rrajath.grove.ui.theme.GroveColors
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove

/** Mockup `.mini-bar` metrics (`internal/calendar-view/index.html`, Variation B). */
internal object CalendarPillMetrics {
    val PADDING_VERTICAL = 2.5.dp
    val PADDING_HORIZONTAL = 4.dp
    val TITLE_META_GAP = 1.dp
    val CORNER = 4.dp

    /** Start-edge rail in the Month and 2-Week grids; deadlines get the wider [DEADLINE_RAIL]. */
    val GRID_RAIL = 2.dp
    val DEADLINE_RAIL = 3.dp

    fun rail(kind: CalendarKind, base: Dp = GRID_RAIL): Dp = if (kind == CalendarKind.DEADLINE) DEADLINE_RAIL else base

    val titleStyle = TextStyle(fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 10.sp, lineHeight = 1.22.em)
    val metaStyle = TextStyle(fontFamily = PlexMono, fontWeight = FontWeight.Medium, fontSize = 8.5.sp, lineHeight = 1.15.em)
}

/** The rail, fill and text colors of one entry kind: blue scheduled, red deadline, violet active, green-railed muted done. */
@Immutable
internal data class PillColors(val rail: Color, val fill: Color, val text: Color)

internal fun pillColors(entry: CalendarEntry, c: GroveColors): PillColors = when {
    entry.isDone -> PillColors(rail = c.green, fill = c.surface2, text = c.ink3)
    entry.kind == CalendarKind.SCHEDULED -> PillColors(c.blue, c.blueSoft, c.blue)
    entry.kind == CalendarKind.DEADLINE -> PillColors(c.red, c.redSoft, c.red)
    else -> PillColors(c.violet, c.violetSoft, c.violet)
}

/** Whether [pillTime] gives [entry] a time line, without formatting it. */
internal fun hasPillTime(entry: CalendarEntry): Boolean = entry.start != null || entry.allDayLabel != AllDayLabel.None

/**
 * The time a pill shows under its title: `9:00–10:30`, a bare start, or a
 * multi-day range's start (first day) or end (last day). Null when untimed.
 */
internal fun pillTime(entry: CalendarEntry, is24Hour: Boolean): String? {
    val clock = LocalDates.clock(is24Hour)
    entry.start?.let { start ->
        // i18n: an en dash between two already-localized times, as the Agenda rows write it.
        return start.format(clock) + (entry.end?.let { "–${it.format(clock)}" } ?: "")
    }
    return when (val label = entry.allDayLabel) {
        is AllDayLabel.StartOnly -> label.time.format(clock)
        is AllDayLabel.EndOnly -> label.time.format(clock)
        AllDayLabel.None -> null
    }
}

/** What TalkBack reads for one entry: its kind and title, then its time, done state and repeat mark. */
@Composable
internal fun calendarEntryDescription(entry: CalendarEntry, time: String?): String {
    val res = LocalResources.current
    return remember(entry, time, res) { calendarEntryDescription(res, entry, time) }
}

/**
 * [calendarEntryDescription] outside composition, for a description built
 * lazily inside a `semantics` block: a Month page has hundreds of entries, and
 * building every one's text on each composition stalled page turns.
 */
internal fun calendarEntryDescription(res: Resources, entry: CalendarEntry, time: String?): String {
    val title = orgInlinePlainText(entry.title)
    var text = when (entry.kind) {
        CalendarKind.SCHEDULED -> res.getString(R.string.agenda_calendar_entry_scheduled, title)
        CalendarKind.DEADLINE -> res.getString(R.string.agenda_calendar_entry_deadline, title)
        CalendarKind.ACTIVE -> res.getString(R.string.agenda_calendar_entry_active, title)
    }
    if (time != null) text = res.getString(R.string.agenda_calendar_entry_with_time, text, time)
    if (entry.isDone) text = res.getString(R.string.agenda_calendar_entry_done, text)
    if (entry.isRepeat) text = res.getString(R.string.agenda_calendar_entry_repeat, text)
    return text
}

/**
 * One calendar entry as a mini pill: a kind-tinted fill with a start-edge
 * rail (wider for deadlines, so kinds differ without color), the title as
 * plain text (org markup stripped) laid out in its own direction, and, when
 * [time] is set, a mono time line under it. No kind glyphs.
 *
 * The rail is drawn, not laid out, so the pill needs no intrinsic
 * measurement, and it sits on the layout's start edge (right in RTL).
 */
@Composable
internal fun CalendarPill(
    entry: CalendarEntry,
    time: String?,
    maxLines: Int,
    modifier: Modifier = Modifier,
    railWidth: Dp = CalendarPillMetrics.rail(entry.kind),
    /** False inside a container (a grid cell) that already describes this entry. */
    describe: Boolean = true,
) {
    val c = MaterialTheme.grove
    val colors = pillColors(entry, c)
    val title = remember(entry.title) { orgInlinePlainText(entry.title) }
    val titleRtl = remember(entry.title) { orgInlineStartsRtl(entry.title) }
    val description = if (describe) calendarEntryDescription(entry, time) else ""
    // Text hugs the rail in either layout direction; each title still reads in its own direction.
    val align = if (LocalLayoutDirection.current == LayoutDirection.Rtl) TextAlign.Right else TextAlign.Left
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(CalendarPillMetrics.CORNER))
            .drawBehind {
                drawRect(colors.fill)
                val rail = railWidth.toPx()
                val x = if (layoutDirection == LayoutDirection.Rtl) size.width - rail else 0f
                drawRect(colors.rail, topLeft = Offset(x, 0f), size = Size(rail, size.height))
            }
            .padding(
                start = railWidth + CalendarPillMetrics.PADDING_HORIZONTAL,
                end = CalendarPillMetrics.PADDING_HORIZONTAL,
                top = CalendarPillMetrics.PADDING_VERTICAL,
                bottom = CalendarPillMetrics.PADDING_VERTICAL,
            )
            .clearAndSetSemantics {
                testTag = "calendar_pill"
                if (describe) contentDescription = description
            },
        verticalArrangement = Arrangement.spacedBy(CalendarPillMetrics.TITLE_META_GAP),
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
            softWrap = maxLines > 1,
            modifier = Modifier.fillMaxWidth(),
        )
        if (time != null) {
            Text(
                time,
                style = CalendarPillMetrics.metaStyle,
                color = colors.text,
                textAlign = align,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().alpha(0.88f),
            )
        }
    }
}
