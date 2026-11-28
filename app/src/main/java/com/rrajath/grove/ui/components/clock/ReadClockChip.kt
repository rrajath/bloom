package com.rrajath.grove.ui.components.clock

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.grove
import java.time.Duration
import java.time.LocalDateTime

/** The prototype's `.read-clock-chip`: 20dp radius, which is a full pill at its height. */
private val ChipShape = RoundedCornerShape(20.dp)

/**
 * Read mode's clock chip next to the planning chips; a tap opens the heading's sheet.
 *
 * - **Running** ([runningStart] set): `greenSoft` with an `green` 42% border, a pulsing
 *   dot and the live session, then `· 1:40 total` at 75% when [closedMinutes] > 0.
 * - **Idle**: `surface2`, a timer mark and `1:20 logged` ([loggedMinutes] > 0) or `Clock in`.
 */
@Composable
fun ReadClockChip(
    runningStart: LocalDateTime?,
    closedMinutes: Int,
    loggedMinutes: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = MaterialTheme.grove
    val running = runningStart != null
    val fg = if (running) c.green else c.ink2
    Row(
        modifier
            .clip(ChipShape)
            .background(if (running) c.greenSoft else c.surface2)
            .border(1.dp, if (running) c.green.copy(alpha = 0.42f) else Color.Transparent, ChipShape)
            .clickable(onClickLabel = stringResource(R.string.clock_chip_open), role = Role.Button, onClick = onClick)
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
            ChipText(
                if (loggedMinutes > 0) {
                    stringResource(R.string.clock_chip_logged, OrgClock.hmm(loggedMinutes))
                } else {
                    stringResource(R.string.clock_chip_clock_in)
                },
                fg,
            )
        }
    }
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
