package com.rrajath.grove.reminders

import com.rrajath.grove.data.ReminderEntity
import com.rrajath.grove.org.CookieRecount
import com.rrajath.grove.org.OrgMutations
import com.rrajath.grove.settings.SettingsSource
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * The file write behind a reminder's "Complete" (see [ReminderActionReceiver]):
 * under the vault's write lock, re-read [ReminderEntity.fileName], re-locate the
 * heading by its stored key, apply the mutation its shape calls for, and save.
 * Returns the saved text, or null when the file or heading is gone or nothing
 * applies (no done keyword), in which case nothing was written.
 *
 * Its own function, taking the [Vault], so tests can race it against other
 * writers without a [com.rrajath.grove.GroveApplication].
 */
internal suspend fun completeReminderInFile(
    vault: Vault,
    reminder: ReminderEntity,
    doneKeyword: String?,
    settings: SettingsSource,
    now: LocalDateTime = LocalDateTime.now(),
): String? = vault.withWriteLock {
    val doc = vault.open(reminder.fileName)
    val headline = doc?.let { ReminderKeys.findHeadline(it, reminder.headingPath, reminder.headingLevel) }
    val newText = if (doc == null || headline == null) {
        null
    } else {
        val activeDate = reminder.activeTimestampDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        when {
            activeDate != null ->
                OrgMutations.advanceActiveTimestamp(doc, headline, activeDate, now)
            !reminder.isTask && reminder.hasRepeater -> {
                val kind = PlanningType.fromStorage(reminder.planningType)?.planningKind
                kind?.let { OrgMutations.advanceRepeatingPlanning(doc, headline, it, now) }
            }
            else -> doneKeyword?.let { done ->
                val clock = settings.settings.first().clockOutPolicy
                OrgMutations.changeKeyword(doc, headline, done, doc.keywords, now, clock)
            }
        }
    }
    if (newText != null) {
        val recounted = CookieRecount.recount(doc!!, newText)
        vault.save(reminder.fileName, recounted)
        return@withWriteLock recounted
    }
    null
}
