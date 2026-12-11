package com.rrajath.grove.clock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [36])
class ClockNotificationPromotionTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val start = LocalDateTime.of(2026, 11, 28, 9, 5)
    private val clock = RunningClock(ClockId("work/report.org", start), 4, "Write report", "TODO")

    @Test
    fun `the clock asks to be a promoted ongoing notification and qualifies`() {
        val n = ClockNotification.build(context, clock, ClockNotificationContent("Write report", "Clocked in since 09:05", 0L))
        assertTrue(NotificationCompat.isRequestPromotedOngoing(n))
        // What Android 16 needs to promote it: ongoing, a title, a standard layout, not colorized.
        // (Robolectric's API 36 snapshot predates the final hasPromotableCharacteristics.)
        assertTrue(n.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals("Write report", n.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        // The legacy custom-view field is what a promoted notification must leave unset.
        @Suppress("DEPRECATION")
        assertNull(n.contentView)
        assertNull(n.extras.getString(Notification.EXTRA_TEMPLATE))
        assertFalse(n.extras.getBoolean(Notification.EXTRA_COLORIZED))
    }

    @Test
    fun `the clock channel is default importance and quiet`() {
        ClockNotification.ensureChannel(context, nm)
        val channel = nm.getNotificationChannel(ClockNotification.CHANNEL_ID)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channel.importance)
        assertNull(channel.sound)
        assertFalse(channel.shouldVibrate())
    }

    @Test
    fun `the old low-importance channel is removed`() {
        nm.createNotificationChannel(NotificationChannel(ClockNotification.LEGACY_CHANNEL_ID, "Clock", NotificationManager.IMPORTANCE_LOW))
        ClockNotification.ensureChannel(context, nm)
        assertNull(nm.getNotificationChannel(ClockNotification.LEGACY_CHANNEL_ID))
    }

    // Old Android: no channels below 26, no Live Updates below 36. Posting must just work.
    @Test
    @Config(sdk = [23])
    fun `posts on Android 6 without channels or Live Updates`() = assertPostsWithoutLiveUpdates()

    @Test
    @Config(sdk = [26])
    fun `posts on Android 8 with the quiet channel`() {
        assertPostsWithoutLiveUpdates()
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, nm.getNotificationChannel(ClockNotification.CHANNEL_ID).importance)
    }

    private fun assertPostsWithoutLiveUpdates() {
        ClockNotification.show(context, clock, priorMinutes = 75, others = 1)
        assertEquals(1, nm.activeNotifications.size)
        assertFalse(com.rrajath.grove.ui.clock.liveUpdatesAllowed(context))
        // A no-op below Android 16: must not throw or start anything.
        com.rrajath.grove.ui.reminders.ReminderAccessIntents.openLiveUpdatesSettings(context)
        assertNull(org.robolectric.Shadows.shadowOf(context as android.app.Application).nextStartedActivity)
    }
}
