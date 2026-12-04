package com.rrajath.grove.ui.screens.settings

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.NotificationManagerCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rrajath.grove.R
import com.rrajath.grove.reminders.AlarmScheduler
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.ui.support.setGroveContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device-only checks for settings screens that branch on real Android OS APIs:
 * - [SettingsAppearanceScreen]: API 26+ adaptive icon (`Sync App Icon with Theme`).
 * - [SettingsClockingScreen]: API 36+ Live Updates (`NotificationManager.canPostPromotedNotifications`).
 * - [SettingsRemindersScreen]: real `AlarmManager.canScheduleExactAlarms` and
 *   `NotificationManagerCompat.areNotificationsEnabled` permission rows.
 */
@RunWith(AndroidJUnit4::class)
class SettingsDeviceApiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun appearanceSyncAppIconMatchesRealSdkLevel() {
        composeRule.setGroveContent {
            SettingsAppearanceScreen(
                settings = GroveSettings(),
                onBack = {},
                onSetThemeMode = {},
                onSetLightTheme = {},
                onSetDarkTheme = {},
                onSetSyncAppIconWithTheme = {},
                onSetAppFontSize = {},
            )
        }
        val label = composeRule.activity.getString(R.string.settings_appearance_sync_icon)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            composeRule.onNodeWithText(label).performScrollTo().assertIsDisplayed()
        } else {
            composeRule.onAllNodesWithText(label).assertCountEquals(0)
        }
    }

    @Test
    fun clockingLiveUpdatesRowMatchesRealSdkLevel() {
        composeRule.setGroveContent {
            SettingsClockingScreen(
                settings = GroveSettings(clockNotification = true),
                onBack = {},
                onSetClockInState = {},
                onSetClockOutState = {},
                onSetClockOutWhenDone = {},
                onSetDiscardZeroClocks = {},
                onSetClockNotification = {},
                onSetClockCardPlacement = {},
            )
        }
        val label = composeRule.activity.getString(R.string.settings_clock_live_updates)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            composeRule.onNodeWithText(label).performScrollTo().assertIsDisplayed()
        } else {
            composeRule.onAllNodesWithText(label).assertCountEquals(0)
        }
    }

    @Test
    fun remindersAccessRowsReflectRealOsPermissionState() {
        composeRule.setGroveContent {
            SettingsRemindersScreen(
                settings = GroveSettings(remindersEnabled = true),
                onBack = {},
                onSetRemindersEnabled = {},
                onSetMorningBriefEnabled = {},
                onSetNotifyUntimedTasks = {},
                onSetDefaultReminderTime = {},
                onSetReminderLeadTime = {},
            )
        }
        val ctx = composeRule.activity
        val notificationsOff = !NotificationManagerCompat.from(ctx).areNotificationsEnabled()
        val exactAlarmsOff = !AlarmScheduler.canScheduleExactAlarms(ctx)
        val notifLabel = ctx.getString(R.string.settings_reminders_access_notifications)
        val exactLabel = ctx.getString(R.string.settings_reminders_access_exact)

        when {
            notificationsOff -> {
                composeRule.onNodeWithText(notifLabel).assertIsDisplayed()
                composeRule.onAllNodesWithText(exactLabel).assertCountEquals(0)
            }
            exactAlarmsOff -> {
                composeRule.onNodeWithText(exactLabel).assertIsDisplayed()
                composeRule.onAllNodesWithText(notifLabel).assertCountEquals(0)
            }
            else -> {
                composeRule.onAllNodesWithText(notifLabel).assertCountEquals(0)
                composeRule.onAllNodesWithText(exactLabel).assertCountEquals(0)
            }
        }
    }
}
