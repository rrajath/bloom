package com.rrajath.grove.ui.components.clock

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrajath.grove.R
import com.rrajath.grove.org.OrgClock
import com.rrajath.grove.ui.components.ClockCancelDialog
import com.rrajath.grove.ui.components.rememberMinuteTicker
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.grove
import java.time.Duration
import java.time.LocalDateTime

/** The prototype's `.read-clock-chip`: 20dp radius, which is a full pill at its height. */
private val ChipShape = RoundedCornerShape(20.dp)

/**
 * Read mode's clock chip next to the planning chips. A tap clocks in when idle
 * (through the usual switch / resolve dialogs) and clocks out while running.
 * A long-press while running asks [ClockCancelDialog] before [onCancel];
 * idle, a long-press does nothing.
 *
 * - **Running** ([runningStart] set): `greenSoft` with an `green` 42% border, a pulsing
 *   dot and the live session, then `· 1:40 total` at 75% when [closedMinutes] > 0.
 * - **Idle**: `surface2`, a timer mark and `1:20 logged` ([loggedMinutes] > 0) or `Clock in`.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ReadClockChip(
    runningStart: LocalDateTime?,
    closedMinutes: Int,
    loggedMinutes: Int,
    onClockIn: () -> Unit,
    onClockOut: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    /** When non-null and idle, ticks once a minute in a leaf composable to keep a subtree total current. */
    liveLoggedMinutes: ((LocalDateTime) -> Int)? = null,
) {
    val c = MaterialTheme.grove
    val running = runningStart != null
    val fg = if (running) c.green else c.ink2
    var confirmCancel by remember { mutableStateOf(false) }
    // The chip sits inside Read mode's SelectionContainer. Its long-press must not
    // start a text selection, and the dialog's texts (another window) must not
    // register with that container: either crashes when the selection sorts its
    // texts ("layouts are not part of the same hierarchy").
    DisableSelection {
        // A clock that stops elsewhere while the dialog is up leaves nothing to cancel.
        if (confirmCancel && running) {
            ClockCancelDialog(
                onConfirm = { confirmCancel = false; onCancel() },
                onDismiss = { confirmCancel = false },
            )
        }
        ChipBody(
            runningStart,
            closedMinutes,
            loggedMinutes,
            liveLoggedMinutes,
            fg,
            onClockIn,
            onClockOut,
            onLongPress = { confirmCancel = true },
            modifier,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChipBody(
    runningStart: LocalDateTime?,
    closedMinutes: Int,
    loggedMinutes: Int,
    liveLoggedMinutes: ((LocalDateTime) -> Int)?,
    fg: Color,
    onClockIn: () -> Unit,
    onClockOut: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier,
) {
    val c = MaterialTheme.grove
    val running = runningStart != null
    Row(
        modifier
            .clip(ChipShape)
            .background(if (running) c.greenSoft else c.surface2)
            .border(1.dp, if (running) c.green.copy(alpha = 0.42f) else Color.Transparent, ChipShape)
            .combinedClickable(
                role = Role.Button,
                onClickLabel = stringResource(if (running) R.string.clock_chip_action_out else R.string.clock_chip_action_in),
                onLongClickLabel = if (running) stringResource(R.string.clock_chip_action_cancel) else null,
                // Idle it must still consume the long-press: with no handler the
                // release counts as a tap and would clock in.
                onLongClick = { if (running) onLongPress() },
                onClick = if (running) onClockOut else onClockIn,
            )
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .testTag("read_clock_chip"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (runningStart != null) {
            PulsingClockDot(c.green, size = 6.dp, ring = 2.dp)
            SessionAndTotal(runningStart, closedMinutes, fg)
        } else {
            RunningClockMark(13.dp, fg)
            if (liveLoggedMinutes != null) {
                LiveLoggedText(liveLoggedMinutes, fg)
            } else {
                IdleLoggedText(loggedMinutes, fg)
            }
        }
    }
}

/** Leaf composable for an idle heading whose subtree has a running clock: only this Text recomposes each minute. */
@Composable
private fun LiveLoggedText(minutesAt: (LocalDateTime) -> Int, color: Color) {
    val now by rememberMinuteTicker()
    IdleLoggedText(minutesAt(now), color)
}

@Composable
private fun IdleLoggedText(minutes: Int, color: Color) {
    ChipText(
        if (minutes > 0) {
            stringResource(R.string.clock_chip_logged, OrgClock.hmm(minutes))
        } else {
            stringResource(R.string.clock_chip_clock_in)
        },
        color,
    )
}

/** The ticker's leaf: only these two Texts recompose each second. */
@Composable
private fun SessionAndTotal(start: LocalDateTime, closedMinutes: Int, color: Color) {
    val now by rememberClockTicker()
    val seconds = Duration.between(liveStart(start), now).seconds.coerceAtLeast(0)
    ChipText(OrgClock.hmmss(seconds), color)
    if (closedMinutes > 0) {
        // The total counts from the stamp, as Emacs' mode line and the logged line do.
        val total = OrgClock.hmm(closedMinutes + Duration.between(start, now).toMinutes().coerceAtLeast(0).toInt())
        ChipText(stringResource(R.string.clock_chip_total, total), color.copy(alpha = color.alpha * 0.75f))
    }
}

@Composable
private fun ChipText(text: String, color: Color) {
    Text(
        text,
        fontFamily = PlexMono, fontWeight = FontWeight.SemiBold, fontSize = 11.5.sp, color = color,
        maxLines = 1, softWrap = false,
    )
}
