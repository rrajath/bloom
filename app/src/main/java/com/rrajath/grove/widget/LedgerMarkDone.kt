package com.rrajath.grove.widget

import android.util.Log
import com.rrajath.grove.attach.FileRewrite
import com.rrajath.grove.org.OrgMutations
import com.rrajath.grove.org.PlanningKind
import com.rrajath.grove.settings.SettingsSource
import com.rrajath.grove.ui.vault.relocateHeadline
import com.rrajath.grove.vault.AutoArchive
import com.rrajath.grove.vault.StateChangeResult
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.LocalDateTime

private const val TAG = "GroveWidget" // i18n: log tag, same as LedgerWidget

/**
 * What [markLedgerRowDone] did: the files to reindex with their current text
 * ([reindex], in save order), the reindex [reason], and, when the item was
 * archived to another file, the rewrites attachment following needs. [wrote]
 * is false when the row was out of date: nothing was saved, and its file is
 * reindexed so the widget redraws from the file as it is now.
 */
internal class LedgerDoneWrite(
    val reindex: List<Pair<String, String>>,
    val reason: String,
    val archived: List<FileRewrite>? = null,
    val wrote: Boolean = true,
)

/**
 * The file write behind the Ledger widget's circle tap ([MarkDoneAction]):
 * under the vault's write lock, re-read [fileName] and act on the heading the
 * row showed: [title] at [lineIndex] when it is still there, else the one
 * heading with that [title] (a sync moved it since the widget was drawn), else
 * nothing (see [LedgerDoneWrite.wrote]). A null [title] (a row drawn before
 * rows carried one) can't be checked, so it counts as out of date. A keyword-less row advances its repeating [activeDate] or
 * [planningKind] timestamp; a not-done task gets the first done keyword, with
 * auto-archive when Settings has it on. Null when nothing was written (file or
 * heading gone, already done, nothing to advance, no done keyword).
 *
 * Its own function, taking the [Vault], so tests can race it against other
 * writers without a [com.rrajath.grove.GroveApplication].
 */
internal suspend fun markLedgerRowDone(
    vault: Vault,
    fileName: String,
    lineIndex: Int,
    title: String?,
    planningKind: String?,
    activeDate: String?,
    settings: SettingsSource,
    now: LocalDateTime = LocalDateTime.now(),
): LedgerDoneWrite? = vault.withWriteLock {
    val doc = vault.open(fileName)
        ?: return@withWriteLock run { Log.w(TAG, "vault.open returned null for $fileName"); null }
    val headline = title?.let { doc.relocateHeadline(lineIndex, it) }
        ?: return@withWriteLock run {
            Log.w(TAG, "row $fileName:$lineIndex is out of date; redrawing instead of writing") // i18n: log
            LedgerDoneWrite(listOf(fileName to doc.text), "ledger widget row out of date", wrote = false) // i18n: log
        }
    val keyword = headline.keyword
    if (keyword == null) {
        val newText = when {
            activeDate != null ->
                runCatching { LocalDate.parse(activeDate) }.getOrNull()
                    ?.let { OrgMutations.advanceActiveTimestamp(doc, headline, it, now) }
            planningKind != null ->
                runCatching { PlanningKind.valueOf(planningKind) }.getOrNull()
                    ?.let { OrgMutations.advanceRepeatingPlanning(doc, headline, it, now) }
            else -> null
        } ?: return@withWriteLock run {
            Log.w(TAG, "headline at $fileName:$lineIndex has no keyword and nothing to advance")
            null
        }
        vault.save(fileName, newText)
        return@withWriteLock LedgerDoneWrite(listOf(fileName to newText), "ledger widget advance repeater") // i18n: log
    }
    if (doc.keywords.isDone(keyword)) {
        return@withWriteLock run { Log.i(TAG, "headline at $fileName:$lineIndex is already done ($keyword)"); null }
    }
    val doneKeyword = doc.keywords.done.firstOrNull()
        ?: return@withWriteLock run { Log.w(TAG, "no done keyword configured; keywords=${doc.keywords}"); null }
    val reason = "ledger widget mark done" // i18n: log
    when (val result = AutoArchive.apply(vault, settings.settings.first(), doc, fileName, headline, doneKeyword, now)) {
        is StateChangeResult.Plain -> {
            vault.save(fileName, result.text)
            LedgerDoneWrite(listOf(fileName to result.text), reason)
        }
        is StateChangeResult.Archived -> {
            vault.save(fileName, result.sourceText)
            if (result.destFile == fileName) {
                LedgerDoneWrite(listOf(fileName to result.sourceText), reason)
            } else {
                vault.save(result.destFile, result.destText)
                LedgerDoneWrite(
                    reindex = listOf(fileName to result.sourceText, result.destFile to result.destText),
                    reason = reason,
                    archived = listOf(
                        FileRewrite(fileName, doc.text, result.sourceText),
                        FileRewrite(result.destFile, result.destTextBefore, result.destText),
                    ),
                )
            }
        }
    }
}
