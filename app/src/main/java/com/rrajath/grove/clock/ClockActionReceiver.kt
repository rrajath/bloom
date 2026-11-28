package com.rrajath.grove.clock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDateTime

/**
 * The clock notification's (and the clock widget's) Clock out / Cancel, run
 * headlessly through [ClockService]. The notification itself is never touched
 * here: it follows the index, so it goes away once the write is reindexed, and
 * stays when the write didn't happen (the clock was closed elsewhere first, or
 * the vault never came up), leaving the user something to retry.
 *
 * [ACTION_REPOST] is the notification's delete intent: a swipe (allowed on
 * ongoing notifications from Android 14) puts it back while a clock still runs
 * and the Clock notification setting is on, as [ClockSurfaces.refresh] decides.
 */
class ClockActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as GroveApplication
        if (intent.action == ACTION_REPOST) {
            val pending = goAsync()
            app.appScope.launch {
                try {
                    app.clockSurfaces.refresh()
                } finally {
                    pending.finish()
                }
            }
            return
        }
        if (clockFrom(intent) == null) return
        val pending = goAsync()
        app.appScope.launch {
            try {
                val toast = perform(app.clockService, intent) ?: return@launch
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, context.getString(toast), Toast.LENGTH_SHORT).show()
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_CLOCK_OUT = "com.rrajath.grove.action.CLOCK_OUT"
        const val ACTION_CANCEL = "com.rrajath.grove.action.CLOCK_CANCEL"
        const val ACTION_REPOST = "com.rrajath.grove.action.CLOCK_REPOST"
        private const val EXTRA_FILE = "file"
        private const val EXTRA_LINE = "line"
        private const val EXTRA_START = "start"
        private const val EXTRA_OCCURRENCE = "occurrence"

        fun intent(context: Context, action: String, clock: RunningClock): Intent =
            Intent(context, ClockActionReceiver::class.java)
                .setAction(action)
                .putExtra(EXTRA_FILE, clock.fileName)
                .putExtra(EXTRA_LINE, clock.lineIndex)
                .putExtra(EXTRA_START, clock.start.toString())
                .putExtra(EXTRA_OCCURRENCE, clock.id.occurrence)

        /**
         * Run [intent]'s Clock out or Cancel through [service], which may be a
         * cold one (the broadcast started the process: nothing collected yet,
         * the vault maybe still coming up), so the clock is found by its
         * [ClockId] in the file. The string to toast, or null: only a clock
         * that is gone (closed elsewhere first) says so.
         */
        internal suspend fun perform(service: ClockService, intent: Intent): Int? {
            val clock = clockFrom(intent) ?: return null
            val lineHint = intent.getIntExtra(EXTRA_LINE, -1)
            val result = when (intent.action) {
                ACTION_CLOCK_OUT -> service.clockOut(clock, lineHint = lineHint)
                ACTION_CANCEL -> service.cancel(clock, lineHint = lineHint)
                else -> return null
            }
            return if (result == ClockResult.NotFound) R.string.clock_toast_already_stopped else null
        }

        /** The clock an action names: its file and start stamp; the line extra is only a hint. */
        internal fun clockFrom(intent: Intent): ClockId? {
            val file = intent.getStringExtra(EXTRA_FILE) ?: return null
            val start = intent.getStringExtra(EXTRA_START)
                ?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() } ?: return null
            return ClockId(file, start, intent.getIntExtra(EXTRA_OCCURRENCE, 0))
        }
    }
}
