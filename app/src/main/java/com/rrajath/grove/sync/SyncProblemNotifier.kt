package com.rrajath.grove.sync

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import com.rrajath.grove.MainActivity
import com.rrajath.grove.R
import com.rrajath.grove.sync.remote.RemoteStatus
import com.rrajath.grove.sync.remote.RemoteSync
import com.rrajath.grove.ui.nav.DeepLinks

/**
 * The notification for a sync problem only the user can end: a rejected sign-in or a full server.
 * The others pass by themselves, so they show in the app only.
 *
 * Posted once when a problem starts, like the conflict notification: passes that fail the same way
 * later don't post it again, even after it was dismissed or the process died.
 */
class SyncProblemNotifier(private val context: Context) {
    private val prefs = context.getSharedPreferences("grove_sync_state", Context.MODE_PRIVATE)
    private val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    fun update(sync: RemoteSync, status: RemoteStatus?) {
        if (status == null) return
        val problem = (status.failure as? SyncState.Problem)?.problem
        val texts = problem?.let(::textsOf)
        when {
            // The server answered, or something new is wrong: the old notification is out of date.
            // Being offline says nothing about whether the password works now.
            texts == null -> if (problem == null) clear(sync)
            prefs.getString(key(sync), null) == problem.name -> Unit
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED -> Unit
            else -> {
                post(sync, problem, texts, status.pending.size)
                prefs.edit { putString(key(sync), problem.name) }
            }
        }
    }

    fun clear(sync: RemoteSync) {
        manager.cancel(sync.problemNotificationTag, RemoteSync.PROBLEM_NOTIFICATION_ID)
        prefs.edit { remove(key(sync)) }
    }

    private fun key(sync: RemoteSync) = "problem_alert_${sync.vaultId}"

    private class Texts(@StringRes val short: Int, @StringRes val long: Int)

    private fun textsOf(problem: SyncProblem): Texts? = when (problem) {
        SyncProblem.SIGN_IN_REJECTED -> Texts(R.string.server_sign_in_title, R.string.server_sign_in_body)
        SyncProblem.STORAGE_FULL -> Texts(R.string.server_full_title, R.string.server_full_body)
        SyncProblem.OFFLINE, SyncProblem.UNREACHABLE, SyncProblem.RATE_LIMITED -> null
    }

    private fun post(sync: RemoteSync, problem: SyncProblem, texts: Texts, pending: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID, context.getString(R.string.server_problem_channel), NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
        }
        val long = listOfNotNull(
            context.getString(texts.long),
            pending.takeIf { it > 0 }?.let { context.resources.getQuantityString(R.plurals.server_changes_saved_here, it, it) },
        ).joinToString(" ")
        val open = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.server_problem_notification_title))
            .setContentText(context.getString(texts.short))
            .setStyle(NotificationCompat.BigTextStyle().bigText(long))
            .setContentIntent(activity(REQUEST_OPEN, open))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
        if (problem == SyncProblem.SIGN_IN_REJECTED) {
            val signIn = Intent(Intent.ACTION_VIEW, DeepLinks.serverSignIn().toUri(), context, MainActivity::class.java)
            builder.addAction(0, context.getString(R.string.server_reenter_password), activity(REQUEST_SIGN_IN, signIn))
        }
        manager.notify(sync.problemNotificationTag, RemoteSync.PROBLEM_NOTIFICATION_ID, builder.build())
    }

    private fun activity(requestCode: Int, intent: Intent) = PendingIntent.getActivity(
        context, requestCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private companion object {
        const val CHANNEL_ID = "sync-problems"
        const val REQUEST_OPEN = 7101
        const val REQUEST_SIGN_IN = 7102
    }
}
