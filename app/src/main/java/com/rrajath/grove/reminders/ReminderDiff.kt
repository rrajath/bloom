package com.rrajath.grove.reminders

import com.rrajath.grove.data.ReminderEntity

/**
 * Result of diffing a file's previously stored reminders against what its
 * headlines currently call for.
 */
data class ReminderPlan(
    /** No longer wanted: cancel the alarm and drop the row. */
    val toCancel: List<ReminderEntity>,
    /** New or changed trigger time: (re)schedule the alarm and upsert the row. */
    val toSchedule: List<ReminderEntity>,
    /** Same key, same trigger time: leave the stored row and its alarm alone. */
    val unchanged: List<ReminderEntity>,
)

/** Pure diff logic (JVM-testable) behind reminder reconciliation. */
object ReminderDiff {

    fun diff(existing: List<ReminderEntity>, desired: List<ReminderEntity>): ReminderPlan {
        val desiredByKey = desired.associateBy { it.key }
        // A row stored with cookies keeps its own key (and so its alarm and
        // notification) as long as nothing about it changed.
        val existingByKey = existing.associateBy { ReminderKeys.currentKey(it) } +
            existing.filter { it.key in desiredByKey }.associateBy { it.key }

        val toCancel = existing.filter { row ->
            val current = ReminderKeys.currentKey(row)
            current !in desiredByKey || existingByKey[current] !== row
        }.toMutableList()
        val toSchedule = mutableListOf<ReminderEntity>()
        val unchanged = mutableListOf<ReminderEntity>()
        desired.forEach { d ->
            val e = existingByKey[d.key]
            // firesOwnNotification/isTask/hasRepeater can flip without the trigger
            // time moving (the "Notify for tasks without a time" toggle; a todo
            // keyword added to or removed from the heading; a repeater cookie
            // added to or removed from an existing timestamp): re-arm so the
            // stored row picks up the new notification behaviour -- the
            // task/event wording and Complete/Reschedule action gates are read
            // straight off the row at notification time, not recomputed on tap.
            if (e == null || e.triggerAtMillis != d.triggerAtMillis ||
                e.firesOwnNotification != d.firesOwnNotification ||
                e.isTask != d.isTask || e.hasRepeater != d.hasRepeater ||
                e.repeatStamp != d.repeatStamp || e.warning != d.warning ||
                e.defaultTime != d.defaultTime
            ) {
                toSchedule.add(d)
                // Replaced under a new key: the old row and its alarm go.
                if (e != null && e.key != d.key) toCancel.add(e)
            } else {
                unchanged.add(e)
            }
        }
        return ReminderPlan(toCancel, toSchedule, unchanged)
    }
}
