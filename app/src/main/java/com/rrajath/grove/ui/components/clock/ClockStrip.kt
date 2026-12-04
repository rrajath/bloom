package com.rrajath.grove.ui.components.clock

import android.text.format.DateFormat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrajath.grove.R
import com.rrajath.grove.org.LocalDates
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove

private val StripShape = RoundedCornerShape(12.dp)
private val ButtonShape = RoundedCornerShape(8.dp)

/**
 * The metadata sheet's time-tracking strip (prototype `internal/heading-sheet-actions`,
 * Variant 4). Idle: timer mark, "Time tracking", "Not clocked in" and a Clock in
 * button. Running: green timer mark, the live [ClockFigure], "Clocked in · 12:08", Out and
 * a cancel button. Draws nothing for [ClockControl.Hidden]. Clock surfaces use `green` /
 * `greenSoft`, as the prototype does.
 */
@Composable
fun ClockStrip(control: ClockControl, modifier: Modifier = Modifier) {
    if (control is ClockControl.Hidden) return
    val c = MaterialTheme.grove
    val running = control as? ClockControl.Running
    Row(
        modifier
            .fillMaxWidth()
            .clip(StripShape)
            .background(if (running != null) c.greenSoft else c.surface2)
            .border(1.dp, if (running != null) c.green.copy(alpha = 0.35f) else c.line, StripShape)
            .padding(horizontal = 12.dp, vertical = 9.dp)
            .testTag("metadata_clock_strip"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (running == null) {
                RunningClockMark(18.dp, c.ink2)
            } else {
                RunningClockMark(18.dp, c.green)
            }
            Column {
                if (running == null) {
                    Text(
                        stringResource(R.string.metadata_clock_title),
                        fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = c.ink,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    ClockFigure(running.start, running.closedMinutes, c.green, totalLabel = true)
                }
                val sub = if (running == null) {
                    stringResource(R.string.metadata_clock_idle)
                } else {
                    val is24 = DateFormat.is24HourFormat(LocalContext.current)
                    stringResource(R.string.metadata_clock_since, running.start.format(LocalDates.clock(is24)))
                }
                Text(
                    sub,
                    fontFamily = PlexSans, fontSize = 11.5.sp, color = c.ink2,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        when (control) {
            is ClockControl.Idle -> ClockStripButton(
                icon = Icons.Filled.PlayArrow,
                label = stringResource(R.string.metadata_clock_in),
                fg = c.green,
                bg = c.greenSoft,
                testTag = "metadata_clock_in",
                onClick = control.onIn,
            )
            is ClockControl.Running -> Row(
                Modifier.height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ClockStripButton(
                    icon = Icons.Filled.Stop,
                    label = stringResource(R.string.metadata_clock_out),
                    fg = c.greenInk,
                    bg = c.green,
                    testTag = "metadata_clock_out",
                    onClick = control.onOut,
                    modifier = Modifier.fillMaxHeight(),
                )
                val cancel = stringResource(R.string.metadata_clock_cancel)
                ClockStripButton(
                    icon = Icons.Outlined.Close,
                    label = null,
                    fg = c.red,
                    bg = c.surface2,
                    border = BorderStroke(1.dp, c.red.copy(alpha = 0.3f)),
                    testTag = "metadata_clock_cancel",
                    onClick = control.onCancel,
                    modifier = Modifier.fillMaxHeight().semantics { contentDescription = cancel },
                )
            }
            ClockControl.Hidden -> Unit
        }
    }
}

/**
 * A small clock button: 8dp radius, 6dp/[horizontalPadding] padding, an [iconSize]
 * icon and an optional [fontSize] SemiBold label 5dp after it. [iconAfter] puts the
 * icon after the label instead (the Notebooks banner's "Open →").
 */
@Composable
fun ClockStripButton(
    icon: ImageVector,
    label: String?,
    fg: Color,
    bg: Color,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    border: BorderStroke? = null,
    iconSize: Dp = 15.dp,
    fontSize: TextUnit = 12.sp,
    horizontalPadding: Dp = 10.dp,
    iconAfter: Boolean = false,
) {
    Row(
        modifier
            .clip(ButtonShape)
            .background(bg)
            .then(if (border != null) Modifier.border(border, ButtonShape) else Modifier)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = horizontalPadding, vertical = 6.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
    ) {
        if (!iconAfter) Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(iconSize))
        if (label != null) {
            Text(label, fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = fontSize, color = fg, maxLines = 1)
        }
        if (iconAfter) Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(iconSize))
    }
}
