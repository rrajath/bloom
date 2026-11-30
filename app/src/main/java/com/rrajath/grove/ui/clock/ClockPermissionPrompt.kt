package com.rrajath.grove.ui.clock

import android.Manifest
import android.os.Build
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
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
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
}
