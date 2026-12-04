package com.rrajath.grove.ui.clock

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.rrajath.grove.R
import com.rrajath.grove.ui.reminders.ReminderAccessIntents
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.reminders.AlarmScheduler
import com.rrajath.grove.settings.GroveSettings
import kotlinx.coroutines.launch

/**
 * Whether a running clock should ask for notification access now: once per
 * install ([GroveSettings.clockNotificationPermissionAsked]), only on Android
 * 13+ where it's a runtime permission, only while the Clock notification
 * setting is on, and only when the permission is missing.
 */
internal fun shouldAskClockNotificationPermission(
    clockRunning: Boolean,
    settings: GroveSettings,
    sdk: Int,
    granted: Boolean,
): Boolean = clockRunning && settings.clockNotification && !settings.clockNotificationPermissionAsked &&
    sdk >= Build.VERSION_CODES.TIRAMISU && !granted

/**
 * Whether a running clock should show the one-time "Clock notifications are
 * off" hint: the Clock notification setting is on, the app's notifications are
 * blocked, the permission prompt was already used in an earlier session (the
 * system won't show it again, or the user just answered it), and the hint
 * hasn't shown before.
 */
internal fun shouldHintClockNotificationsOff(
    clockRunning: Boolean,
    settings: GroveSettings,
    notificationsEnabled: Boolean,
    askedThisSession: Boolean,
): Boolean = clockRunning && settings.clockNotification && !notificationsEnabled &&
    settings.clockNotificationPermissionAsked && !askedThisSession && !settings.clockNotificationsOffHintShown

/**
 * Whether a running clock should offer, once, to turn on Live Updates: Android 16+
 * only (no Live Updates below, and the check doesn't exist there), the Clock
 * notification setting is on, notifications are allowed (without them there is
 * nothing to promote), and Live Updates are off for the app.
 */
internal fun shouldAskClockLiveUpdates(
    clockRunning: Boolean,
    settings: GroveSettings,
    sdk: Int,
    notificationsEnabled: Boolean,
    liveUpdatesAllowed: () -> Boolean,
): Boolean = clockRunning && settings.clockNotification && !settings.clockLiveUpdatesPromptShown &&
    sdk >= Build.VERSION_CODES.BAKLAVA && notificationsEnabled && !liveUpdatesAllowed()

/**
 * Whether Live Updates are on for the app. Always false below Android 16, and
 * never called there by [shouldAskClockLiveUpdates] (it checks the SDK first).
 */
internal fun liveUpdatesAllowed(context: Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA &&
        NotificationManagerCompat.from(context).canPostPromotedNotifications()

/**
 * The first clock-in without notification access shows the system permission
 * prompt, once, so the clock notification can appear. Lives at the app root
 * so every clock-in surface is covered; [enabled] holds it back while another
 * app-level dialog is up. A grant shows the clock notification right away and
 * arms reminders that were waiting on the same permission. Once the prompt is
 * spent, a clock running with notifications blocked calls [onNotificationsOff]
 * once (see [shouldHintClockNotificationsOff]).
 */
@Composable
internal fun ClockPermissionPrompt(settings: GroveSettings, enabled: Boolean, onNotificationsOff: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as GroveApplication
    val running by app.clockService.running.collectAsStateWithLifecycle()
    // The settings flow can replay the old value after the flag is written;
    // this keeps one composition from asking twice.
    var asked by remember { mutableStateOf(false) }
    // Bumped when the permission prompt is answered, so the Live Updates check
    // below re-reads notification access right after a grant.
    var permissionAnswers by remember { mutableStateOf(0) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionAnswers++
        if (granted) {
            app.appScope.launch { app.clockSurfaces.refresh() }
            app.appScope.launch { app.reminderReconciler.reconcilePending() }
        }
    }
    val ask = enabled && !asked && shouldAskClockNotificationPermission(
        clockRunning = running.isNotEmpty(),
        settings = settings,
        sdk = Build.VERSION.SDK_INT,
        granted = AlarmScheduler.hasNotificationPermission(context),
    )
    LaunchedEffect(ask) {
        if (!ask) return@LaunchedEffect
        asked = true
        app.settingsRepository.markClockNotificationPermissionAsked()
        launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    // Later, with the prompt spent and notifications still blocked: say so once.
    var hinted by remember { mutableStateOf(false) }
    val hint = enabled && !hinted && shouldHintClockNotificationsOff(
        clockRunning = running.isNotEmpty(),
        settings = settings,
        notificationsEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled(),
        askedThisSession = asked,
    )
    LaunchedEffect(hint) {
        if (!hint) return@LaunchedEffect
        hinted = true
        app.settingsRepository.markClockNotificationsOffHintShown()
        onNotificationsOff()
    }

    // Android 16+, notifications on but Live Updates off: offer, once, to turn them on.
    var liveUpdatesShown by remember { mutableStateOf(false) }
    var liveUpdatesDialog by remember { mutableStateOf(false) }
    val notificationsEnabled = remember(permissionAnswers, running) {
        NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
    val askLiveUpdates = enabled && !liveUpdatesShown && shouldAskClockLiveUpdates(
        clockRunning = running.isNotEmpty(),
        settings = settings,
        sdk = Build.VERSION.SDK_INT,
        notificationsEnabled = notificationsEnabled,
        liveUpdatesAllowed = { liveUpdatesAllowed(context) },
    )
    LaunchedEffect(askLiveUpdates) {
        if (!askLiveUpdates) return@LaunchedEffect
        liveUpdatesShown = true
        liveUpdatesDialog = true
        app.settingsRepository.markClockLiveUpdatesPromptShown()
    }
    if (liveUpdatesDialog) {
        ClockLiveUpdatesDialog(
            onTurnOn = {
                liveUpdatesDialog = false
                ReminderAccessIntents.openLiveUpdatesSettings(context)
            },
            onNotNow = { liveUpdatesDialog = false },
        )
    }
}

/** The one-time offer to turn on Live Updates, styled like the exact-alarm prompt. */
@Composable
internal fun ClockLiveUpdatesDialog(onTurnOn: () -> Unit, onNotNow: () -> Unit) {
    val c = MaterialTheme.grove
    AlertDialog(
        onDismissRequest = onNotNow,
        containerColor = c.surface,
        title = {
            Text(
                stringResource(R.string.clock_live_updates_prompt_title),
                fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp, color = c.ink,
            )
        },
        text = {
            Text(
                stringResource(R.string.clock_live_updates_prompt_body, stringResource(R.string.app_name)),
                fontFamily = PlexSans, fontSize = 14.sp, color = c.ink2,
            )
        },
        confirmButton = {
            TextButton(onClick = onTurnOn) {
                Text(stringResource(R.string.clock_live_updates_prompt_turn_on), fontFamily = PlexSans, color = c.accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onNotNow) {
                Text(stringResource(R.string.reminders_exact_prompt_not_now), fontFamily = PlexSans, color = c.ink2)
            }
        },
    )
}
