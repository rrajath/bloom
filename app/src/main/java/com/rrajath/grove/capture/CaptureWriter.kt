package com.rrajath.grove.capture

import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * The insert step of a plain (non-Roam) capture, with no UI attached: the
 * Capture Editor's save and autosave ([com.rrajath.grove.ui.capture.CaptureViewModel])
 * and the share sheet's one-tap template save ([ShareIntake.saveToTemplate])
 * both write through here, so a capture lands the same way whoever starts it.
 */
object CaptureWriter {

    /**
     * Inserts [entryText] into [template]'s target file, creating the file when
     * it doesn't exist yet. Holds [Vault.withWriteLock] from the read to the
     * save and re-reads the file under it, so a write that landed in between
     * (sync, another screen) is kept. [previous] is a draft this caller wrote
     * earlier: it is stripped first, so re-inserting replaces it in place.
     * Parsing and splicing run on [cpu]: they're whole-document work.
     *
     * @throws CaptureInserter.CaptureTargetNotFound when the target heading is gone.
     */
    suspend fun upsert(
        vault: Vault,
        template: CaptureTemplate,
        entryText: String,
        today: LocalDate,
        bodyOnly: Boolean,
        previous: CaptureInserter.Insertion?,
        cpu: CoroutineDispatcher,
    ): CaptureInserter.Insertion = vault.withWriteLock {
        withContext(cpu) {
            if (vault.open(template.targetFile) == null) {
                vault.createNotebook(template.targetFile)
            }
            val current = vault.open(template.targetFile)
            val currentText = current?.text ?: ""
            val baseText = previous?.let { CaptureInserter.removeInsertion(currentText, it) } ?: currentText
            CaptureInserter.insert(
                docText = baseText,
                location = template.location,
                entry = entryText,
                today = today,
                bodyOnly = bodyOnly,
                emptyLinesBefore = template.emptyLinesBefore,
                emptyLinesAfter = template.emptyLinesAfter,
            ).let { CaptureInserter.recounted(current ?: OrgParser.parse(""), it) }
                .also { vault.save(template.targetFile, it.newText) }
        }
    }
}
