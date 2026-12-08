package com.rrajath.grove.ui.agenda

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrajath.grove.R
import com.rrajath.grove.data.NoteKey
import com.rrajath.grove.org.LocalDates
import com.rrajath.grove.ui.components.GroveModalBottomSheet
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.vault.NoteRef
import kotlinx.collections.immutable.ImmutableMap
import java.time.LocalDateTime

/**
 * The Calendar's Day Detail sheet (mockup `.bottom-sheet` / `.drawer-head`):
 * the day's date and row count, then one Agenda row per heading scheduled,
 * due or active that day. [state] is re-derived from the live index on every
 * emission, so a toggled row leaves (with done hidden) and an external edit
 * shows up while the sheet stays open. An empty day reads "Clear day.".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CalendarDaySheet(
    state: CalendarDaySheetState,
    clockStarts: ImmutableMap<NoteKey, LocalDateTime>,
    onDismiss: () -> Unit,
    onOpenNote: (NoteRef) -> Unit,
    onToggleDone: (AgendaRow) -> Unit,
) {
    val c = MaterialTheme.grove
    val date = remember(state.day) { LocalDates.format(state.day, "yMMMMEEEEd", "EEEE, MMMM d, yyyy") }
    val count = state.rows.size
    val headerDescription = pluralStringResource(R.plurals.agenda_calendar_sheet_header, count, date, count)
    GroveModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        dragHandle = {
            // Design system: the 38x4dp `line2` handle.
            Box(
                Modifier
                    .padding(top = 8.dp, bottom = 2.dp)
                    .size(width = 38.dp, height = 4.dp)
                    .background(c.line2, RoundedCornerShape(99.dp)),
            )
        },
        modifier = Modifier.testTag("calendar_day_sheet"),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .drawBehind {
                    val line = 1.dp.toPx()
                    drawRect(c.line, topLeft = Offset(0f, size.height - line), size = Size(size.width, line))
                }
                .padding(start = 14.dp, top = 10.dp, end = 14.dp, bottom = 8.dp)
                .clearAndSetSemantics {
                    contentDescription = headerDescription
                    heading()
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(date, fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, color = c.ink)
            Text(
                count.toString(),
                fontFamily = PlexMono, fontSize = 11.sp, color = c.ink3,
                modifier = Modifier.padding(start = 6.dp),
            )
        }
        if (state.rows.isEmpty()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 26.dp)
                    // One node: TalkBack reads the two lines together, and UI automation can find it.
                    .semantics(mergeDescendants = true) {}
                    .testTag("calendar_day_sheet_empty"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    stringResource(R.string.agenda_calendar_sheet_empty_title),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, color = c.ink2,
                    textAlign = TextAlign.Center,
                )
                Text(
                    stringResource(R.string.agenda_calendar_sheet_empty_body),
                    fontFamily = PlexSans, fontSize = 12.5.sp, color = c.ink3,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyColumn(Modifier.fillMaxWidth().testTag("calendar_day_sheet_rows")) {
                items(state.rows, key = { "${it.fileName}:${it.lineIndex}" }) { row ->
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onOpenNote(NoteRef(row.fileName, row.lineIndex)) }
                            .testTag("calendar_day_sheet_row"),
                    ) {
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
}
