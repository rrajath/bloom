package com.rrajath.grove.reminders

import com.rrajath.grove.data.ReminderEntity
import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.org.OrgTimestamp
import com.rrajath.grove.org.StatisticsCookies
import com.rrajath.grove.org.cookieDays
import com.rrajath.grove.org.cookieFirstOnly
import com.rrajath.grove.org.cookieHours
import com.rrajath.grove.org.firstOccurrenceOnOrAfter
import com.rrajath.grove.org.repeats
import com.rrajath.grove.settings.ReminderLeadTime
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * Pure logic (no Android imports, JVM-testable): which reminders a notebook's
 * headlines should have, and when each should fire.
 */
object ReminderPlanning {

    /**
     * [base] moved by [ts]'s cookie: forward by the delay when [applyDelay]
     * (SCHEDULED), back by the pre-warning when [prewarn] (a DEADLINE's
     * pre-warning row). Hour cookies (`-2h`) move it by exact hours; day, week,
     * month and year cookies by whole days ([cookieDays]), keeping the time of day.
     */
    private fun shifted(base: LocalDateTime, ts: OrgTimestamp, applyDelay: Boolean, prewarn: Boolean, zone: ZoneId): Instant {
        val sign = when {
            applyDelay -> 1L
            prewarn -> -1L
            else -> return base.atZone(zone).toInstant()
        }
        val hours = ts.cookieHours
        if (hours != null) {
            return base.atZone(zone).plusHours(sign * hours.coerceAtLeast(0)).toInstant()
        }
        val days = (ts.cookieDays ?: 0).coerceAtLeast(0).toLong()
        return base.plusDays(sign * days).atZone(zone).toInstant()
    }

    /** Upper bound in whole days on how far [ts]'s cookie can move an occurrence's trigger. */
    private fun cookieSpanDays(ts: OrgTimestamp): Long {
        val hours = ts.cookieHours
        if (hours != null) return ((hours.coerceAtLeast(0) + 23) / 24).toLong()
        return (ts.cookieDays ?: 0).coerceAtLeast(0).toLong()
    }

    /** Whether [ts] is a DEADLINE whose own cookie earns a pre-warning reminder (`-0d` doesn't). */
    fun hasPrewarning(ts: OrgTimestamp): Boolean = (ts.cookieHours ?: ts.cookieDays ?: 0) > 0

    /**
     * The trigger instant for [ts]: its own time-of-day if it has one, else
     * [defaultReminderTime] on its date (Settings › Reminders › "Send reminder
     * at", for date-only stamps). When [applyDelay] is true (only for SCHEDULED
     * timestamps), a positive delay cookie shifts the trigger forward by that many
     * hours (`-Nh`/`--Nh`) or days (`-Nd`/`-Nw`/`-Nm`/`-Ny`) before [leadTime]
     * is applied. When [prewarn] is true (a DEADLINE's pre-warning row), the
     * cookie shifts it back by the same amount instead. [leadTime] pulls that
     * instant earlier (Settings › Reminders ›
     * "Notify me"), but only when [ts] carries its own time-of-day: a date-only
     * stamp fires at [defaultReminderTime] exactly (or just feeds the digest),
     * so shifting its trigger would only misplace which day it lands on for no
     * benefit.
     */
    fun triggerAtMillis(
        ts: OrgTimestamp,
        defaultReminderTime: LocalTime,
        zone: ZoneId = ZoneId.systemDefault(),
        leadTime: ReminderLeadTime = ReminderLeadTime.AT_TIME,
        applyDelay: Boolean = false,
        prewarn: Boolean = false,
    ): Long {
        val time = ts.time ?: defaultReminderTime
        val base = shifted(LocalDateTime.of(ts.date, time), ts, applyDelay, prewarn, zone).toEpochMilli()
        val offsetMillis = if (ts.time != null) leadTime.offsetMinutes * 60_000L else 0L
        return base - offsetMillis
    }

    /**
     * When a repeating [ts] should next fire: the trigger ([triggerAtMillis]) of
     * its first occurrence, projected like the agenda does
     * ([com.rrajath.grove.org.occurrenceCovering]), that lands after
     * [afterMillis]. So an unadvanced weekly meeting reminds every week, not just
     * on the date written in the file. A non-repeating stamp, or one whose own
     * trigger is still ahead, keeps its stored trigger.
     *
     * When [applyDelay] is true (SCHEDULED), a single-dash delay (`-2d`, `-2h`)
     * delays every repeat while a double-dash (`--2d`, `--2h`) delays only the
     * stored occurrence, matching Emacs and the Agenda. When [prewarn] is true
     * (a DEADLINE's pre-warning), every occurrence warns ahead by the cookie.
     */
    fun nextTriggerMillis(
        ts: OrgTimestamp,
        defaultReminderTime: LocalTime,
        afterMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        leadTime: ReminderLeadTime = ReminderLeadTime.AT_TIME,
        applyDelay: Boolean = false,
        prewarn: Boolean = false,
    ): Long {
        val base = triggerAtMillis(ts, defaultReminderTime, zone, leadTime, applyDelay, prewarn)
        if (!ts.repeats || base > afterMillis) return base
        val rep = ts.repeater!!
        val repeatDelay = if (applyDelay && !ts.cookieFirstOnly) cookieSpanDays(ts) else 0L
        // A pre-warning fires before its occurrence, so an occurrence earlier
        // than this many days past afterMillis has already warned.
        val warnAhead = if (prewarn) (cookieSpanDays(ts) - 1).coerceAtLeast(0) else 0L
        if (rep.unit == 'h') {
            // Hourly repeats step the full date-time; a stamp with no time has no hour to step.
            if (ts.time == null) return base
            val step = rep.value * 3_600_000L
            val origin = if (applyDelay && ts.cookieFirstOnly) {
                triggerAtMillis(ts, defaultReminderTime, zone, leadTime, applyDelay = false)
            } else {
                base
            }
            return origin + ((afterMillis - origin) / step + 1) * step
        }
        // The lead time can pull a trigger back across midnight (up to a day),
        // and a single-dash delay pushes an earlier occurrence forward by
        // repeatDelay days, so start early enough to catch any occurrence whose
        // delayed trigger still lands after afterMillis.
        var day = Instant.ofEpochMilli(afterMillis).atZone(zone).toLocalDate()
            .minusDays(1 + repeatDelay).plusDays(warnAhead)
        repeat(MAX_OCCURRENCE_STEPS) {
            val start = ts.firstOccurrenceOnOrAfter(day) ?: return base
            val delayThis = applyDelay && (!ts.cookieFirstOnly || start == ts.date)
            val trigger = triggerAtMillis(
                ts.copy(date = start), defaultReminderTime, zone, leadTime, applyDelay = delayThis, prewarn = prewarn,
            )
            if (trigger > afterMillis) return trigger
            day = start.plusDays(1)
        }
        return base
    }

    /**
     * Every reminder [fileName]'s headlines should have: one per non-done
     * heading's SCHEDULED and/or DEADLINE timestamp, a second one for a DEADLINE
     * whose own cookie asks for a pre-warning ([PlanningType.DEADLINE_WARNING],
     * fired that far ahead of the deadline's own), plus one per bare active
     * timestamp in the heading's own body. A ranged active stamp
     * (`<a>--<b>`) gets a single reminder on its start date. Returns an empty
     * list when reminders are disabled, so callers can feed this straight into
     * [ReminderDiff] to cancel everything that previously existed for the file.
     *
     * [notifyUntimed] mirrors Settings › Reminders › "Notify for tasks without a
     * time": when on, a date-only timestamp fires its own notification (at
     * [defaultReminderTime] on its date) instead of only feeding the digest.
     *
     * A repeating stamp (SCHEDULED, DEADLINE or bare active) is armed for its
     * next occurrence after [nowMillis] ([nextTriggerMillis]) and carries
     * [ReminderEntity.repeatStamp] so it can roll on after it fires.
     */
    fun desiredReminders(
        fileName: String,
        doc: OrgDocument,
        defaultReminderTime: LocalTime,
        remindersEnabled: Boolean,
        leadTime: ReminderLeadTime = ReminderLeadTime.AT_TIME,
        notifyUntimed: Boolean = false,
        zone: ZoneId = ZoneId.systemDefault(),
        nowMillis: Long = System.currentTimeMillis(),
    ): List<ReminderEntity> {
        if (!remindersEnabled) return emptyList()
        val result = mutableListOf<ReminderEntity>()
        doc.headlines.forEach { h ->
            if (h.keyword != null && doc.keywords.isDone(h.keyword)) return@forEach
            val path = ReminderKeys.headingPath(doc, h)
            val isTask = h.keyword != null
            h.planning.scheduled?.let { ts ->
                result.add(
                    entity(
                        fileName, path, h.title, h.level, PlanningType.SCHEDULED, ts,
                        defaultReminderTime, leadTime, notifyUntimed, zone, nowMillis,
                        isTask = isTask, hasRepeater = ts.repeater != null,
                    )
                )
            }
            h.planning.deadline?.let { ts ->
                result.add(
                    entity(
                        fileName, path, h.title, h.level, PlanningType.DEADLINE, ts,
                        defaultReminderTime, leadTime, notifyUntimed, zone, nowMillis,
                        isTask = isTask, hasRepeater = ts.repeater != null,
                    )
                )
                if (hasPrewarning(ts)) {
                    result.add(
                        entity(
                            fileName, path, h.title, h.level, PlanningType.DEADLINE_WARNING, ts,
                            defaultReminderTime, leadTime, notifyUntimed, zone, nowMillis,
                            isTask = isTask, hasRepeater = ts.repeater != null,
                        )
                    )
                }
            }
            h.activeTimestamps.forEach { ts ->
                // A real repeater earns the Complete action, wherever the stamp
                // sits: com.rrajath.grove.org.OrgMutations.advanceActiveTimestamp
                // advances one on the dedicated line or typed inline in the body.
                val repeats = ts.repeats
                result.add(
                    entity(
                        fileName, path, h.title, h.level, PlanningType.ACTIVE, ts,
                        defaultReminderTime, leadTime, notifyUntimed, zone, nowMillis,
                        discriminator = ts.date.toString(),
                        isTask = isTask,
                        hasRepeater = repeats,
                        activeTimestampDate = ts.date.toString(),
                    )
                )
            }
        }
        return result
    }

    private fun entity(
        fileName: String,
        headingPath: String,
        headingTitle: String,
        level: Int,
        type: PlanningType,
        ts: OrgTimestamp,
        defaultReminderTime: LocalTime,
        leadTime: ReminderLeadTime,
        notifyUntimed: Boolean,
        zone: ZoneId,
        nowMillis: Long,
        discriminator: String? = null,
        isTask: Boolean = false,
        hasRepeater: Boolean = false,
        activeTimestampDate: String? = null,
    ): ReminderEntity {
        val key = ReminderKeys.reminderKey(fileName, headingPath, level, type, discriminator)
        val hasOwnTime = ts.time != null
        return ReminderEntity(
            key = key,
            fileName = fileName,
            headingPath = headingPath,
            headingTitle = StatisticsCookies.strip(headingTitle),
            headingLevel = level,
            planningType = type.storageKey,
            triggerAtMillis = nextTriggerMillis(
                ts, defaultReminderTime, nowMillis, zone, leadTime,
                applyDelay = type == PlanningType.SCHEDULED,
                prewarn = type == PlanningType.DEADLINE_WARNING,
            ),
            notificationId = ReminderKeys.notificationId(key),
            firesOwnNotification = hasOwnTime || notifyUntimed,
            leadTime = (if (hasOwnTime) leadTime else ReminderLeadTime.AT_TIME).storageKey,
            isTask = isTask,
            hasRepeater = hasRepeater,
            activeTimestampDate = activeTimestampDate,
            repeatStamp = ts.takeIf { it.repeats }?.format(),
            warning = ts.warning.takeIf { type == PlanningType.DEADLINE_WARNING },
            defaultTime = if (hasOwnTime) null else defaultReminderTime.toString(),
        )
    }

    /** Safety cap on [nextTriggerMillis]'s occurrence walk, which needs four steps at most. */
    private const val MAX_OCCURRENCE_STEPS = 8
}
