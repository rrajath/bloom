package com.rrajath.grove.clock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.format.DateFormat
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import com.rrajath.grove.MainActivity
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.R
import com.rrajath.grove.icon.NotificationAppearance
import com.rrajath.grove.org.LocalDates
import com.rrajath.grove.org.OrgClock
import com.rrajath.grove.reminders.AlarmScheduler
import com.rrajath.grove.ui.components.orgInlinePlainText
import com.rrajath.grove.ui.nav.DeepLinks
import com.rrajath.grove.ui.nav.Routes
import com.rrajath.grove.ui.vault.NoteRef
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** What the clock notification says, apart from the notification plumbing. */
internal data class ClockNotificationContent(val title: String, val text: String, val chronometerBase: Long)

/**
 * [clock]'s notification text. The chronometer counts the session, from
 * [clock]'s start. Notification text can't tick, so the total isn't in it:
 * [priorMinutes], the time already closed on the heading by the mode line's
 * rule, is shown as "logged", which stays true for as long as the clock runs.
 */
internal fun clockNotificationContent(
    context: Context,
    clock: RunningClock,
    priorMinutes: Int,
    others: Int,
    today: LocalDate,
    is24Hour: Boolean,
    zone: ZoneId = ZoneId.systemDefault(),
    liveStart: LocalDateTime = clock.start,
): ClockNotificationContent {
    val time = clock.start.toLocalTime().format(LocalDates.clock(is24Hour))
    val since = if (clock.start.toLocalDate() == today) time
    else LocalDates.format(clock.start.toLocalDate(), "MMMd", "MMM d") + ", " + time
    val sinceText = if (priorMinutes > 0) {
        context.getString(R.string.clock_notification_logged_since, OrgClock.hmm(priorMinutes), since)
    } else {
        context.getString(R.string.clock_notification_since, since)
    }
    val text = if (others > 0) {
        context.resources.getQuantityString(R.plurals.clock_notification_others, others, sinceText, others)
    } else {
        sinceText
    }
    // The chronometer counts from the exact clock-in second when this device knows it.
    val startMillis = liveStart.atZone(zone).toInstant().toEpochMilli()
    return ClockNotificationContent(
        title = orgInlinePlainText(clock.title).ifBlank { clock.fileName.substringAfterLast('/') },
        text = text,
        chronometerBase = startMillis,
    )
}

/**
 * The running clock as an ongoing, silent notification: Android's stand-in
 * for Emacs' mode line. Tapping opens the heading; Clock out and Cancel run
 * headlessly through [ClockActionReceiver]. Not a foreground service: the
 * clock lives in the file, so nothing has to keep running for it to count.
 *
 * Prominent but quiet: the channel is default importance with no sound or
 * vibration, so the clock sits with the alerting notifications instead of in
 * the collapsed Silent section. On Android 16+ it also asks to be a promoted
 * ongoing notification (a Live Update): a ticking status-bar chip, pinned
 * at the top of the shade and expanded. Promotion only holds while the
 * notification keeps a standard layout and isn't colorized.
 */
object ClockNotification {

    internal const val CHANNEL_ID = "clock_prominent"

    /** The first, low-importance channel. A channel's importance is fixed once created, so it is replaced. */
    internal const val LEGACY_CHANNEL_ID = "clock"
    private const val NOTIFICATION_ID = 300
    private const val REPOST_REQUEST_CODE = 3

    fun show(context: Context, clock: RunningClock, priorMinutes: Int, others: Int) {
        if (!AlarmScheduler.hasNotificationPermission(context)) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ensureChannel(context, nm)
        val exact = (context.applicationContext as? GroveApplication)?.clockService?.startSeconds
            ?.displayStart(clock.start, clock.fileName) ?: clock.start
        val content = clockNotificationContent(
            context, clock, priorMinutes, others, LocalDateTime.now().toLocalDate(), DateFormat.is24HourFormat(context),
            liveStart = exact,
        )
        nm.notify(NOTIFICATION_ID, build(context, clock, content))
    }

    internal fun ensureChannel(context: Context, nm: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        nm.deleteNotificationChannel(LEGACY_CHANNEL_ID)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.clock_notification_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
        )
    }

    internal fun build(context: Context, clock: RunningClock, content: ClockNotificationContent): Notification {
        val noteId = Routes.encode(NoteRef(clock.fileName, clock.lineIndex).encode())
        val open = PendingIntent.getActivity(
            context, NOTIFICATION_ID,
            Intent(Intent.ACTION_VIEW, DeepLinks.note(noteId, mode = "read", isNew = false).toUri())
                .setClass(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(NotificationAppearance.markColor(context))
            .setContentTitle(content.title)
            .setContentText(content.text)
            .setWhen(content.chronometerBase)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(open)
            // Android 14+ lets an ongoing notification be swiped away; put it back
            // while the clock still runs (ClockActionReceiver.ACTION_REPOST).
            .setDeleteIntent(
                PendingIntent.getBroadcast(
                    context, REPOST_REQUEST_CODE,
                    Intent(context, ClockActionReceiver::class.java).setAction(ClockActionReceiver.ACTION_REPOST),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            )
            .addAction(0, context.getString(R.string.clock_notification_clock_out), action(context, ClockActionReceiver.ACTION_CLOCK_OUT, clock, 1))
            .addAction(0, context.getString(R.string.action_cancel), action(context, ClockActionReceiver.ACTION_CANCEL, clock, 2))
            .build()
            .also {
                // Android 16+: a Live Update, its chip showing the chronometer. Set on the
                // built notification: NotificationCompat 1.18 puts the request in the extras
                // before the platform builder runs, and the API 36 builder writes its own
                // (false) value over it.
                it.extras.putBoolean(NotificationCompat.EXTRA_REQUEST_PROMOTED_ONGOING, true)
            }
    }

    fun hide(context: Context) {
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIFICATION_ID)
    }

    private fun action(context: Context, action: String, clock: RunningClock, requestCode: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context, requestCode,
            ClockActionReceiver.intent(context, action, clock),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}
