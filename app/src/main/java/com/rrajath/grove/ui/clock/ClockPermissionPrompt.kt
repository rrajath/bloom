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
 * The first clock-in without notification access shows the system permission
 * prompt, once, so the clock notification can appear. Lives at the app root
 * so every clock-in surface is covered; [enabled] holds it back while another
 * app-level dialog is up. A grant shows the clock notification right away and
 * arms reminders that were waiting on the same permission.
 */
@Composable
internal fun ClockPermissionPrompt(settings: GroveSettings, enabled: Boolean) {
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
}
