package com.rrajath.grove.reminders

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.data.ReminderEntity
import com.rrajath.grove.testing.TestGroveApplication
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The posted text of a DEADLINE pre-warning says how far off the deadline is,
 * read from the cookie, instead of the "due now" lead-time copy.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class PrewarningNotificationTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Before
    fun grant() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun row(type: PlanningType, warning: String?) = ReminderEntity(
        key = "k-${type.storageKey}-$warning", fileName = "a.org", headingPath = "Report",
        headingTitle = "Report", headingLevel = 1, planningType = type.storageKey,
        triggerAtMillis = 0, notificationId = ReminderKeys.notificationId("k-${type.storageKey}-$warning"),
        isTask = true, warning = warning,
    )

    private fun postedText(reminder: ReminderEntity): String {
        ReminderNotification.show(app, reminder, running = emptyList())
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val posted = shadowOf(nm).getNotification(reminder.notificationId)
        return posted.extras.getCharSequence(NotificationCompat.EXTRA_TEXT).toString()
    }

    @Test
    fun `a pre-warning reads how far off the deadline is`() {
        assertEquals("Deadline in 3 days", postedText(row(PlanningType.DEADLINE_WARNING, "-3d")))
        assertEquals("Deadline in 1 day", postedText(row(PlanningType.DEADLINE_WARNING, "-1d")))
        assertEquals("Deadline in 2 hours", postedText(row(PlanningType.DEADLINE_WARNING, "-2h")))
        assertEquals("Deadline in 7 days", postedText(row(PlanningType.DEADLINE_WARNING, "-1w")))
    }

    @Test
    fun `the deadline's own notification keeps the due-now copy`() {
        assertEquals("Your task is due now", postedText(row(PlanningType.DEADLINE, null)))
    }
}
