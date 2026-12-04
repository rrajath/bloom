package com.rrajath.grove.ui.components

import com.rrajath.grove.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/**
 * Start + end date picker (Search › Filters "Custom range" for Scheduled/Deadline).
 * [DateRangePicker] is designed for a wider, taller surface than [DatePickerDialog]
 * gives it (that dialog is sized for the compact single-month [DatePicker]); cramming
 * it in there clips the following month and squeezes its header into a centered-looking
 * line. This uses a plain, unconstrained [Dialog] + [Surface] instead so the range
 * picker gets the room its default title/headline/calendar layout expects.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomDateRangePicker(
    initialStart: LocalDate?,
    initialEnd: LocalDate?,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate, LocalDate) -> Unit,
) {
    val c = MaterialTheme.grove
    val rangeState = rememberDateRangePickerState(
        initialSelectedStartDateMillis = initialStart?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli(),
        initialSelectedEndDateMillis = initialEnd?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli(),
    )
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.95f).fillMaxHeight(0.85f),
            shape = RoundedCornerShape(28.dp),
            color = c.surface,
        ) {
            Column(Modifier.fillMaxSize()) {
                DateRangePicker(state = rangeState, modifier = Modifier.weight(1f))
                HorizontalDivider(color = c.line)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel), color = c.ink2, fontWeight = FontWeight.SemiBold) }
                    TextButton(
                        onClick = {
                            val startMillis = rangeState.selectedStartDateMillis
                            val endMillis = rangeState.selectedEndDateMillis
                            if (startMillis != null && endMillis != null) {
                                onConfirm(
                                    Instant.ofEpochMilli(startMillis).atZone(ZoneOffset.UTC).toLocalDate(),
                                    Instant.ofEpochMilli(endMillis).atZone(ZoneOffset.UTC).toLocalDate(),
                                )
                            }
                        },
                        enabled = rangeState.selectedStartDateMillis != null && rangeState.selectedEndDateMillis != null,
                    ) { Text(stringResource(R.string.action_set), color = c.accent, fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    }
}

/**
 * Standalone time-of-day picker (no date step): e.g. Settings › Reminders ›
 * "Send reminder at". Shares [TimePickerDialog]'s chrome with [PlanningDatePicker].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SimpleTimePicker(
    initial: LocalTime,
    onDismiss: () -> Unit,
    onConfirm: (LocalTime) -> Unit,
    onClear: (() -> Unit)? = null,
) {
    val c = MaterialTheme.grove
    val timeState = rememberTimePickerState(initialHour = initial.hour, initialMinute = initial.minute)
    TimePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { onConfirm(LocalTime.of(timeState.hour, timeState.minute)) }) {
                Text(stringResource(R.string.action_set), color = c.accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            if (onClear != null) {
                TextButton(onClick = onClear) { Text(stringResource(R.string.action_clear), color = c.ink2) }
            }
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel), color = c.ink2) }
        },
    ) {
        // M3's TimePicker resolves its clock-dial number labels to
        // typography.bodyLarge, which is PlexSerif in this app (read-mode prose).
        // Override just that role to PlexSans so the dial matches app chrome; the
        // big HH:MM digits already use displayLarge (PlexSans).
        MaterialTheme(
            typography = MaterialTheme.typography.copy(
                bodyLarge = MaterialTheme.typography.bodyLarge.copy(fontFamily = PlexSans),
            ),
        ) {
            TimePicker(state = timeState)
        }
    }
}

/**
 * Standalone single-date picker limited to [min]..[max] (e.g. the resolve
 * dialog's "Out at..." for a clock left running past midnight). M3's
 * [DatePickerDialog] chrome suits its compact single-month [DatePicker];
 * buttons as in [SimpleTimePicker], dial and header text in PlexSans.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SimpleDatePicker(
    initial: LocalDate,
    min: LocalDate,
    max: LocalDate,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate) -> Unit,
) {
    val c = MaterialTheme.grove
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        yearRange = min.year..max.year,
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long): Boolean =
                Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate().let { !it.isBefore(min) && !it.isAfter(max) }

            override fun isSelectableYear(year: Int): Boolean = year in min.year..max.year
        },
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        colors = DatePickerDefaults.colors(containerColor = c.surface),
        confirmButton = {
            TextButton(
                onClick = {
                    state.selectedDateMillis?.let { onConfirm(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                },
                enabled = state.selectedDateMillis != null,
            ) {
                Text(stringResource(R.string.action_set), color = c.accent, fontWeight = FontWeight.SemiBold, fontFamily = PlexSans)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel), color = c.ink2, fontFamily = PlexSans) }
        },
    ) {
        MaterialTheme(
            typography = MaterialTheme.typography.copy(
                bodyLarge = MaterialTheme.typography.bodyLarge.copy(fontFamily = PlexSans),
            ),
        ) {
            DatePicker(state = state, showModeToggle = false)
        }
    }
}

/**
 * Material3 ships no `TimePickerDialog`; this mirrors [DatePickerDialog]'s chrome.
 * Internal (not private) so other same-module time pickers (e.g. Settings ›
 * Reminders › "Send reminder at") can reuse the same chrome.
 */
@Composable
internal fun TimePickerDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val c = MaterialTheme.grove
    Dialog(onDismissRequest = onDismissRequest) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = c.surface,
        ) {
            Column(Modifier.padding(24.dp)) {
                content()
                Row(
                    Modifier.fillMaxWidth().padding(top = 20.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    dismissButton()
                    confirmButton()
                }
            }
        }
    }
}
