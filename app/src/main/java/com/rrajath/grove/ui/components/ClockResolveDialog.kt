package com.rrajath.grove.ui.components

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrajath.grove.clock.ClockFix
import com.rrajath.grove.clock.ClockId
import com.rrajath.grove.clock.RunningClock
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.rrajath.grove.R
import com.rrajath.grove.org.LocalDates
import com.rrajath.grove.org.OrgClock
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * Asked before a clock-in would close open clocks that look dangling (several
 * open at once, or one running for half a day; see `ClockService.STALE_AFTER`),
 * after `org-resolve-clocks`: each can be clocked out now or at a picked time,
 * cancelled, or left open. Confirming clocks in with those answers.
 */
@Composable
fun ClockResolveDialog(
    clocks: List<RunningClock>,
    now: LocalDateTime,
    onResolve: (Map<ClockId, ClockFix>) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = MaterialTheme.grove
    val is24Hour = DateFormat.is24HourFormat(LocalContext.current)
    val fixes = remember(clocks) { mutableStateMapOf<RunningClock, ClockFix>().apply { clocks.forEach { put(it, ClockFix.OutAt(now)) } } }
    var pickingDate by remember { mutableStateOf<RunningClock?>(null) }
    var pickingTime by remember { mutableStateOf<Pair<RunningClock, LocalDate>?>(null) }
    val clamped = remember(clocks) { mutableStateMapOf<RunningClock, Boolean>() }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        title = {
            Text(
                pluralStringResource(R.plurals.clock_resolve_title, clocks.size, clocks.size),
                fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = c.ink,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                clocks.forEach { clock ->
                    val fix = fixes[clock]
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            orgInlinePlainText(clock.title),
                            fontFamily = PlexSans, fontWeight = FontWeight.Medium, fontSize = 14.sp, color = c.ink,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            stringResource(
                                R.string.clock_resolve_since,
                                stampLabel(clock.start, now, is24Hour),
                                OrgClock.hmm(Duration.between(clock.start, now).toMinutes().toInt().coerceAtLeast(0)),
                            ),
                            fontFamily = PlexMono, fontSize = 12.sp, color = c.ink3,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            val outAt = fix as? ClockFix.OutAt
                            FixChip(stringResource(R.string.clock_resolve_out_now), selected = outAt?.at == now) {
                                fixes[clock] = ClockFix.OutAt(now)
                                clamped.remove(clock)
                            }
                            FixChip(
                                if (outAt != null && outAt.at != now) {
                                    stringResource(R.string.clock_resolve_out_at, stampLabel(outAt.at, now, is24Hour))
                                } else {
                                    stringResource(R.string.clock_resolve_out_at_pick)
                                },
                                selected = outAt != null && outAt.at != now,
                            ) {
                                // A clock from an earlier day picks its stop day first, so the time can't land on the wrong one.
                                if (clock.start.toLocalDate().isBefore(now.toLocalDate())) pickingDate = clock
                                else pickingTime = clock to clock.start.toLocalDate()
                            }
                            FixChip(stringResource(R.string.clock_resolve_cancel_it), selected = fix == ClockFix.Cancel) {
                                fixes[clock] = ClockFix.Cancel
                                clamped.remove(clock)
                            }
                            FixChip(stringResource(R.string.clock_resolve_leave_open), selected = fix == ClockFix.Keep) {
                                fixes[clock] = ClockFix.Keep
                                clamped.remove(clock)
                            }
                        }
                        if (clamped[clock] == true && fix is ClockFix.OutAt) {
                            Text(
                                stringResource(R.string.clock_resolve_out_at_clamped),
                                fontFamily = PlexSans, fontSize = 12.sp, color = c.amber,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onResolve(fixes.mapKeys { it.key.id }) }) {
                Text(stringResource(R.string.clock_resolve_confirm), fontFamily = PlexSans, color = c.green, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel), fontFamily = PlexSans, color = c.ink2) }
        },
    )

    pickingDate?.let { clock ->
        SimpleDatePicker(
            initial = clock.start.toLocalDate(),
            min = clock.start.toLocalDate(),
            max = now.toLocalDate(),
            onDismiss = { pickingDate = null },
            onConfirm = { date ->
                pickingDate = null
                pickingTime = clock to date
            },
        )
    }
    pickingTime?.let { (clock, date) ->
        SimpleTimePicker(
            initial = clock.start.toLocalTime(),
            onDismiss = { pickingTime = null },
            onConfirm = { time ->
                val at = clockOutAt(clock.start, date, time, now)
                fixes[clock] = ClockFix.OutAt(at)
                clamped[clock] = at != date.atTime(time)
                pickingTime = null
            },
        )
    }
}

/**
 * The stop moment picked for [start]'s clock: [time] on [date], kept between
 * the clock's start and [now].
 */
internal fun clockOutAt(start: LocalDateTime, date: LocalDate, time: LocalTime, now: LocalDateTime): LocalDateTime {
    val at = date.atTime(time)
    return when {
        at.isBefore(start) -> start
        at.isAfter(now) -> now
        else -> at
    }
}

private fun stampLabel(at: LocalDateTime, now: LocalDateTime, is24Hour: Boolean): String {
    val time = at.toLocalTime().format(LocalDates.clock(is24Hour))
    return if (at.toLocalDate() == now.toLocalDate()) time
    else LocalDates.format(at.toLocalDate(), "EEEMMMd", "EEE MMM d") + " " + time
}

@Composable
private fun FixChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.grove
    Text(
        label,
        fontFamily = PlexSans, fontSize = 12.5.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        color = if (selected) c.green else c.ink2,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) c.greenSoft else c.surface2)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}
