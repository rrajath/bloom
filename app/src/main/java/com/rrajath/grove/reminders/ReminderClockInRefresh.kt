package com.rrajath.grove.reminders

import android.app.NotificationManager
import android.content.Context
import com.rrajath.grove.clock.RunningClock
import com.rrajath.grove.data.ReminderEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.runningFold

/**
 * Keeps the Clock in action of reminder notifications still on screen in step
 * with the open clocks. A reminder's action is picked when it is posted
 * ([reminderClockIn]), so a clock started or stopped afterwards (from Bloom,
 * the widget, or the reminder's own "open Bloom" Clock in) left it stale: a
 * Clock in on the task that now runs, or one that would skip the switch dialog.
 * Each reminder whose action changes is re-posted quietly.
 */
class ReminderClockInRefresh(
    private val running: Flow<List<RunningClock>>,
    /** Notification ids currently showing. */
    private val shownIds: () -> Set<Int>,
    private val reminders: suspend () -> List<ReminderEntity>,
    private val repost: (ReminderEntity, List<RunningClock>) -> Unit,
) {
    /** Follow the open clocks for as long as the caller's scope lives. */
    suspend fun follow() {
        running.distinctUntilChanged()
            .runningFold(null as Pair<List<RunningClock>?, List<RunningClock>>?) { last, now -> last?.second to now }
            .collect { step ->
                val (before, now) = step ?: return@collect
                if (before == null) return@collect
                refresh(before, now)
            }
    }

    internal suspend fun refresh(before: List<RunningClock>, now: List<RunningClock>) {
        val shown = shownIds()
        if (shown.isEmpty()) return
        reminders()
            .filter { it.notificationId in shown && reminderClockIn(it, before) != reminderClockIn(it, now) }
            .forEach { repost(it, now) }
    }

    companion object {
        /** The ids of this app's notifications now showing. */
        fun shownIds(context: Context): Set<Int> {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            return runCatching { nm.activeNotifications.mapTo(HashSet()) { it.id } }.getOrDefault(emptySet())
        }
    }
}
