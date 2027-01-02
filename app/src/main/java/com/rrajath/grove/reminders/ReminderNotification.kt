package com.rrajath.grove.reminders

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.MainActivity
import com.rrajath.grove.R
import com.rrajath.grove.org.OrgTimestamp
import com.rrajath.grove.clock.RunningClock
import com.rrajath.grove.data.ReminderEntity
import com.rrajath.grove.icon.NotificationAppearance
import com.rrajath.grove.org.sameTitle
import com.rrajath.grove.org.warningCookieDays
import com.rrajath.grove.org.warningCookieHours
import com.rrajath.grove.settings.ReminderLeadTime
import com.rrajath.grove.ui.components.orgInlinePlainText
import com.rrajath.grove.ui.nav.DeepLinks
import com.rrajath.grove.ui.reminders.RescheduleActivity

/**
 * How a reminder's "Clock in" action works, decided when it is posted: a
 * broadcast can't open Bloom (Android blocks notification trampolines), so
 * whether the tap needs the switch dialog has to be known up front.
 */
internal enum class ReminderClockIn {
    /** Not a task, or its heading already holds the running clock. */
    HIDDEN,

    /** No clock runs: clock in from the notification, Bloom stays closed. */
    DIRECT,

    /** Another clock runs: open Bloom on the task, where the switch dialog asks first. */
    OPEN,
}

/**
 * Which [ReminderClockIn] [reminder] gets while [running] are the open clocks.
 * A running clock is matched to the heading by file and title, since the
 * reminder row keeps no line index.
 */
internal fun reminderClockIn(reminder: ReminderEntity, running: List<RunningClock>): ReminderClockIn = when {
    !reminder.isTask -> ReminderClockIn.HIDDEN
    running.any { it.fileName == reminder.fileName && sameTitle(it.title, reminder.headingTitle) } -> ReminderClockIn.HIDDEN
    running.isEmpty() -> ReminderClockIn.DIRECT
    else -> ReminderClockIn.OPEN
}

/**
 * The "<heading> is due now" notification: title = heading text, body = fixed
 * copy, with Complete/Reschedule actions, and Clock in on tasks. Separate high-importance channel
 * from `capture-shortcut` (PRD/CLAUDE.md notification pattern) so it heads-up.
 */
object ReminderNotification {

    private const val CHANNEL_ID = "reminders"

    /** Negative so it can never collide with a [ReminderKeys.notificationId] CRC32 hash (always >= 0). */
    private const val DIGEST_NOTIFICATION_ID = -1000

    fun canShow(context: Context): Boolean = AlarmScheduler.hasNotificationPermission(context)

    /**
     * Post [reminder]'s notification. [running] are the open clocks, which
     * decide its Clock in action ([reminderClockIn]); [quiet] re-posts it
     * without alerting again, for an update to one already showing.
     */
    fun show(
        context: Context,
        reminder: ReminderEntity,
        running: List<RunningClock> = runningNow(context),
        quiet: Boolean = false,
    ) {
        if (!canShow(context)) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, context.getString(R.string.reminders_channel), NotificationManager.IMPORTANCE_HIGH)
            )
        }

        val contentIntent = PendingIntent.getActivity(
            context, reminder.notificationId,
            Intent(Intent.ACTION_VIEW, contentUri(reminder)).setClass(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        // Task vs event is decided purely by whether the heading carries a live
        // todo keyword (ReminderEntity.isTask), independent of which planning
        // field (SCHEDULED/DEADLINE/bare active) this row tracks. A task always
        // reads as "due" and always gets Complete. An event reads as "starting"
        // and only earns Complete alongside Reschedule when its own timestamp
        // carries a repeater cookie (`+1w` etc.) -- Complete then advances that
        // stamp/date (see ReminderActionReceiver) rather than touching a keyword
        // that isn't there; with no repeater an event gets Reschedule alone.
        val isTask = reminder.isTask

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(NotificationAppearance.markColor(context))
            .setContentTitle(orgInlinePlainText(OrgTimestamp.stripActive(reminder.headingTitle)))
            .setContentText(prewarningText(context, reminder) ?: leadTimeText(context, reminder, isTask))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(quiet)
        if (isTask || reminder.hasRepeater) {
            builder.addAction(0, context.getString(R.string.reminders_action_complete), completeAction(context, reminder))
        }
        builder.addAction(0, context.getString(R.string.reminders_action_reschedule), rescheduleAction(context, reminder))
        clockInAction(context, reminder, reminderClockIn(reminder, running))?.let {
            builder.addAction(0, context.getString(R.string.reminders_action_clock_in), it)
        }
        nm.notify(reminder.notificationId, builder.build())
    }

    private fun leadTimeText(context: Context, reminder: ReminderEntity, isTask: Boolean): String =
        ReminderLeadTime.fromStorage(reminder.leadTime).let {
            context.getString(if (isTask) it.taskMessageRes else it.eventMessageRes)
        }

    /**
     * "Deadline in 3 days" for a [PlanningType.DEADLINE_WARNING] row, read off
     * its cookie: hours for `-Nh`, else whole days (`-1w` reads as 7 days).
     * Null for any other row, or a cookie that doesn't parse.
     */
    private fun prewarningText(context: Context, reminder: ReminderEntity): String? {
        if (reminder.planningType != PlanningType.DEADLINE_WARNING.storageKey) return null
        val res = context.resources
        warningCookieHours(reminder.warning)?.let {
            return res.getQuantityString(R.plurals.reminders_deadline_in_hours, it, it)
        }
        return warningCookieDays(reminder.warning)?.let {
            res.getQuantityString(R.plurals.reminders_deadline_in_days, it, it)
        }
    }

    fun cancel(context: Context, notificationId: Int) {
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(notificationId)
    }

    /**
     * The daily digest: "You have X tasks due today", bundling every
     * overdue/due-today reminder (see [ReminderDigest]) into one notification
     * instead of firing each date-only reminder individually. Tapping opens
     * the Agenda screen rather than a specific note, since it summarizes many.
     */
    fun showDigest(context: Context, count: Int) {
        if (!canShow(context)) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, context.getString(R.string.reminders_channel), NotificationManager.IMPORTANCE_HIGH)
            )
        }

        val contentIntent = PendingIntent.getActivity(
            context, DIGEST_NOTIFICATION_ID,
            Intent(Intent.ACTION_VIEW, DeepLinks.agenda().toUri()).setClass(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(NotificationAppearance.markColor(context))
            .setContentTitle(context.resources.getQuantityString(R.plurals.reminders_digest_title, count, count))
            .setContentText(context.getString(R.string.reminders_digest_text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .build()
        nm.notify(DIGEST_NOTIFICATION_ID, notification)
    }

    private fun completeAction(context: Context, reminder: ReminderEntity): PendingIntent {
        val intent = Intent(context, ReminderActionReceiver::class.java)
            .setAction(ReminderActionReceiver.ACTION_COMPLETE)
            .putExtra(ReminderActionReceiver.EXTRA_KEY, reminder.key)
        return PendingIntent.getBroadcast(
            context, reminder.notificationId, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    /**
     * "Clock in": a broadcast to [ReminderActionReceiver] when no clock runs,
     * else the task opened in Bloom with its clock-in started, so the switch
     * dialog asks before the running clock is closed.
     */
    private fun clockInAction(context: Context, reminder: ReminderEntity, mode: ReminderClockIn): PendingIntent? =
        when (mode) {
            ReminderClockIn.HIDDEN -> null
            ReminderClockIn.DIRECT -> PendingIntent.getBroadcast(
                context, reminder.notificationId,
                Intent(context, ReminderActionReceiver::class.java)
                    .setAction(ReminderActionReceiver.ACTION_CLOCK_IN)
                    .putExtra(ReminderActionReceiver.EXTRA_KEY, reminder.key),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            ReminderClockIn.OPEN -> PendingIntent.getActivity(
                context, reminder.notificationId,
                Intent(Intent.ACTION_VIEW, contentUri(reminder, clockIn = true)).setClass(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }

    /** The open clocks as the app last saw them; empty on a cold start before the index answered. */
    private fun runningNow(context: Context): List<RunningClock> =
        (context.applicationContext as? GroveApplication)?.clockService?.running?.value.orEmpty()

    /**
     * "Reschedule" opens [RescheduleActivity] (its own task, not Grove's), so
     * picking a date and confirming returns the user to whatever app they pulled
     * the shade down from, rather than leaving them parked in Grove's editor.
     */
    private fun rescheduleAction(context: Context, reminder: ReminderEntity): PendingIntent =
        PendingIntent.getActivity(
            context, reminder.notificationId,
            RescheduleActivity.intent(context, reminder.key),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    /**
     * Tapping the notification body (as opposed to its "Reschedule" action)
     * lands on the due heading in read mode. `ReminderResolveScreen` turns the
     * composite key into the heading's current line index.
     */
    private fun contentUri(reminder: ReminderEntity, clockIn: Boolean = false): android.net.Uri =
        DeepLinks.reminder(reminder.fileName, reminder.headingPath, reminder.headingLevel, clockIn).toUri()
}
