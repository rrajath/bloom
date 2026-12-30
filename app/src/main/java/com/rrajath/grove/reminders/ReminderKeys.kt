package com.rrajath.grove.reminders

import com.rrajath.grove.data.ReminderEntity
import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.org.OrgHeadline
import com.rrajath.grove.org.PlanningKind
import com.rrajath.grove.org.StatisticsCookies

/** Which planning timestamp a reminder tracks. */
enum class PlanningType(val storageKey: String) {
    SCHEDULED("SCHEDULED"),
    DEADLINE("DEADLINE"),

    /**
     * A DEADLINE's pre-warning (`DEADLINE: <2026-12-11 Fri -3d>`): a second
     * notification that fires the cookie's span ahead of the deadline's own.
     * Only a deadline carrying its own non-zero cookie gets one.
     */
    DEADLINE_WARNING("DEADLINE_WARNING"),

    /**
     * A bare active timestamp in the heading's own body (`<2026-09-08 Mon>`),
     * not a planning-line SCHEDULED/DEADLINE. A heading can carry several, so
     * these keys need a per-stamp [ReminderKeys.reminderKey] discriminator.
     */
    ACTIVE("ACTIVE");

    /** The planning line a Complete or Reschedule acts on: a pre-warning acts on its DEADLINE. */
    val planningKind: PlanningKind
        get() = when (this) {
            SCHEDULED -> PlanningKind.SCHEDULED
            DEADLINE, DEADLINE_WARNING -> PlanningKind.DEADLINE
            ACTIVE -> PlanningKind.ACTIVE
        }

    companion object {
        fun fromStorage(value: String): PlanningType? = entries.firstOrNull { it.storageKey == value }
    }
}

/**
 * Best-effort heading identity for reminder tracking (no file mutation, no
 * auto-injected CUSTOM_ID). A heading is identified by its file, its position
 * in the ancestor-title chain, and its level; renaming a heading or moving it
 * to a different level breaks tracking for that heading only: an accepted
 * trade-off, not a bug (see the reminders feature spec).
 */
object ReminderKeys {

    /** Field separator unlikely to appear in a file name or heading title. */
    private const val SEP = ""

    /** Ancestor titles (root-first) + the heading's own title, "/"-joined. */
    fun headingPath(doc: OrgDocument, h: OrgHeadline): String {
        val ancestors = mutableListOf<String>()
        var p = doc.parent(h)
        while (p != null) {
            ancestors.add(StatisticsCookies.strip(p.title))
            p = doc.parent(p)
        }
        ancestors.reverse()
        ancestors.add(StatisticsCookies.strip(h.title))
        return ancestors.joinToString("/")
    }

    /**
     * Composite primary key for the `reminders` table. [discriminator] tells
     * apart several reminders that share a heading and [type] — an ACTIVE
     * heading with more than one bare timestamp passes each stamp's ISO date
     * here so the rows don't collide. Null for SCHEDULED/DEADLINE, which are
     * unique per heading.
     */
    fun reminderKey(
        fileName: String,
        headingPath: String,
        level: Int,
        type: PlanningType,
        discriminator: String? = null,
    ): String =
        "$fileName$SEP$level$SEP$headingPath$SEP${type.storageKey}" +
            (if (discriminator != null) "$SEP$discriminator" else "")

    /**
     * Stable, positive per-[key] id reused for both the notification and its alarm
     * PendingIntent. Derived from a CRC32 of the key's UTF-8 bytes rather than a bare
     * 31-bit `String.hashCode()`: two distinct composite keys that hash-collide would
     * otherwise share a PendingIntent (extras don't affect PendingIntent equality) and
     * silently clobber each other's alarm/notification. CRC32 spreads the 32-bit space
     * far better, making collisions much less likely.
     */
    fun notificationId(key: String): Int {
        val crc = java.util.zip.CRC32()
        crc.update(key.toByteArray(Charsets.UTF_8))
        return (crc.value and 0x7fffffff).toInt()
    }

    /**
     * [row]'s key as this version would build it. Older versions kept statistics
     * cookies in the heading path, and so in the key.
     */
    fun currentKey(row: ReminderEntity): String {
        val path = StatisticsCookies.stripPath(row.headingPath)
        return if (path == row.headingPath) row.key else row.key.replace("$SEP${row.headingPath}$SEP", "$SEP$path$SEP")
    }

    /** Re-locate a heading in a freshly parsed [doc] by its stored [headingPath]/[level]. */
    fun findHeadline(doc: OrgDocument, headingPath: String, level: Int): OrgHeadline? {
        val wanted = StatisticsCookies.stripPath(headingPath)
        return doc.headlines.firstOrNull { it.level == level && headingPath(doc, it) == wanted }
    }
}
