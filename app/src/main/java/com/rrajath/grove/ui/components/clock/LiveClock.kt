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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.os.ConfigurationCompat
import com.rrajath.grove.R
import com.rrajath.grove.clock.RunningClock
import com.rrajath.grove.org.LocalDates
import com.rrajath.grove.ui.components.orgInlinePlainText
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import java.time.Duration
import java.time.LocalDateTime
import java.util.Locale

/**
 * The vault's running clock as the app-wide surfaces (sidebar card, Notebooks
 * banner and pill) show it. [closedMinutes] is its heading's mode-line total
 * without the session (see [ClockFigure]); null until the file is read, or when
 * the heading can't be found in it.
 */
data class LiveClock(val clock: RunningClock, val closedMinutes: Int?)

private val CardShape = RoundedCornerShape(13.dp)
private val BannerShape = RoundedCornerShape(14.dp)
private val PillShape = RoundedCornerShape(12.dp)

/** The clock's file as the card and banner name it: its last path segment. */
private fun RunningClock.fileLabel(): String = fileName.substringAfterLast('/')

@Composable
private fun startLabel(start: LocalDateTime): String {
    val is24 = DateFormat.is24HourFormat(LocalContext.current)
    return start.format(LocalDates.clock(is24))
}

/**
 * The navigation drawer's running-clock card (prototype `internal/org-clock-in-out`,
 * screen 2), under the logo and sync folder: "CLOCKED IN" with a pulsing dot and the
 * live [ClockFigure], the heading, `file · since 12:08`, then a full-width Clock out
 * and an icon-only cancel. A tap anywhere but the buttons opens the heading.
 */
@Composable
fun SidebarClockCard(
    live: LiveClock,
    onOpen: () -> Unit,
    onClockOut: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = MaterialTheme.grove
    val clock = live.clock
    // Stored in normal case; capitalized with the UI language's rules, as the drawer's section labels are.
    val locale = ConfigurationCompat.getLocales(LocalConfiguration.current)[0] ?: Locale.ROOT
    Column(
        modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(c.accentSoft)
            .border(1.dp, c.accent.copy(alpha = 0.36f), CardShape)
            .clickable(onClick = onOpen)
            .padding(horizontal = 11.dp, vertical = 10.dp)
            .testTag("drawer_clock_card"),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PulsingClockDot(c.accent, size = 6.dp, ring = 2.dp)
                Text(
                    stringResource(R.string.nav_clocked_in).uppercase(locale),
                    fontFamily = PlexSans, fontWeight = FontWeight.Bold, fontSize = 10.5.sp,
                    letterSpacing = 0.5.sp, color = c.accent,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            ClockFigure(clock.start, live.closedMinutes, c.accent, fontWeight = FontWeight.Bold)
        }
        Text(
            orgInlinePlainText(clock.title),
            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = c.ink,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Text(
            stringResource(R.string.nav_clock_file_since, clock.fileLabel(), startLabel(clock.start)),
            fontFamily = PlexMono, fontSize = 11.sp, color = c.ink2,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ClockOutButton(stringResource(R.string.nav_clock_out), "drawer_clock_out", onClockOut, Modifier.weight(1f).fillMaxHeight())
            val cancel = stringResource(R.string.metadata_clock_cancel)
            ClockCancelButton(
                label = null,
                testTag = "drawer_clock_cancel",
                onClick = onCancel,
                modifier = Modifier.fillMaxHeight().semantics { contentDescription = cancel },
            )
        }
    }
}

/**
 * The optional banner at the top of Notebooks while a clock runs (Settings ›
 * Clocking › Show clock on Notebooks): pulsing dot, heading, `file · started 12:08`
 * and the live [ClockFigure] on top (a tap there opens the heading), then Clock out,
 * Cancel and Open.
 */
@Composable
fun NotebooksClockBanner(
    live: LiveClock,
    onOpen: () -> Unit,
    onClockOut: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = MaterialTheme.grove
    val clock = live.clock
    Column(
        modifier
            .fillMaxWidth()
            .clip(BannerShape)
            .background(c.accentSoft)
            .border(1.dp, c.accent.copy(alpha = 0.36f), BannerShape)
            .testTag("notebooks_clock_banner"),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpen)
                .padding(start = 12.dp, end = 12.dp, top = 11.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PulsingClockDot(c.accent)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    orgInlinePlainText(clock.title),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, color = c.ink,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(R.string.notebooks_clock_file_started, clock.fileLabel(), startLabel(clock.start)),
                    fontFamily = PlexMono, fontSize = 11.sp, color = c.ink2,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            ClockFigure(clock.start, live.closedMinutes, c.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
        Row(
            Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 11.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ClockOutButton(stringResource(R.string.notebooks_clock_out), "notebooks_clock_out", onClockOut, Modifier.fillMaxHeight())
            ClockCancelButton(
                label = stringResource(R.string.notebooks_clock_cancel),
                testTag = "notebooks_clock_cancel",
                onClick = onCancel,
                modifier = Modifier.fillMaxHeight(),
            )
            Spacer(Modifier.weight(1f))
            ClockStripButton(
                icon = Icons.AutoMirrored.Outlined.ArrowForward,
                label = stringResource(R.string.notebooks_clock_open),
                fg = c.accent,
                bg = Color.Transparent,
                testTag = "notebooks_clock_open",
                onClick = onOpen,
                iconSize = 13.dp,
                fontSize = 11.5.sp,
                horizontalPadding = 6.dp,
                iconAfter = true,
                modifier = Modifier.fillMaxHeight(),
            )
        }
    }
}

/** Clock out: `accentInk` on `accent`, a 13dp `Outlined.Stop`, 11.5sp label. */
@Composable
private fun ClockOutButton(label: String, testTag: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.grove
    ClockStripButton(
        icon = Icons.Outlined.Stop,
        label = label,
        fg = c.accentInk,
        bg = c.accent,
        testTag = testTag,
        onClick = onClick,
        iconSize = 13.dp,
        fontSize = 11.5.sp,
        modifier = modifier,
    )
}

/** Cancel clock: `red` on `surface`, 1dp `red` 32% outline, a 15dp `Outlined.Close`, optional label. */
@Composable
private fun ClockCancelButton(label: String?, testTag: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.grove
    ClockStripButton(
        icon = Icons.Outlined.Close,
        label = label,
        fg = c.red,
        bg = c.surface,
        border = BorderStroke(1.dp, c.red.copy(alpha = 0.32f)),
        testTag = testTag,
        onClick = onClick,
        fontSize = 11.5.sp,
        modifier = modifier,
    )
}

/**
 * The live pill on the notebook row (or collapsed folder) holding the running
 * clock: a 6dp pulsing dot and the session as `mm:ss`, or `h:mm:ss` past an hour.
 */
@Composable
fun LiveClockPill(
    start: LocalDateTime,
    modifier: Modifier = Modifier,
    description: String = stringResource(R.string.notebooks_clock_pill),
    testTag: String = "notebook_clock_pill",
) {
    val c = MaterialTheme.grove
    Row(
        modifier
            .clip(PillShape)
            .background(c.accentSoft)
            .padding(horizontal = 7.dp, vertical = 2.dp)
            .semantics { contentDescription = description }
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        PulsingClockDot(c.accent, size = 6.dp, ring = 2.dp)
        ShortElapsed(start, c.accent)
    }
}

/** The ticker's leaf for [LiveClockPill], so only this Text recomposes each second. */
@Composable
private fun ShortElapsed(start: LocalDateTime, color: Color) {
    val now by rememberClockTicker()
    Text(
        shortElapsed(Duration.between(start, now).seconds),
        fontFamily = PlexMono, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, color = color,
        maxLines = 1, softWrap = false,
    )
}

/** `mm:ss` under an hour, `h:mm:ss` from there (the prototype's short timer); negative is 00:00. */
internal fun shortElapsed(seconds: Long): String {
    val s = seconds.coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    // i18n: a clock figure, ASCII digits and colons like OrgClock.hmmss
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, sec) else String.format(Locale.ROOT, "%02d:%02d", m, sec)
}
