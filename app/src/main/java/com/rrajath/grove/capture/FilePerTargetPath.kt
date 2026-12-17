package com.rrajath.grove.capture

import com.rrajath.grove.linkednotes.LinkedNotesScope
import java.time.LocalDateTime

/**
 * Where a [CaptureTemplate.isFilePerTarget] capture writes: [CaptureTemplate.roamDirectory]
 * plus [CaptureTemplate.filenamePattern] expanded for the capture time, with `.org`.
 *
 * A Roam node's file is named from the draft's `#+title:`, so it has no path until the
 * draft has a title. A Dailies file is named by date alone, so it always has one.
 * [CaptureTemplate.roamDirectory] must already be a vault path ([withLinkedNotesFolders]):
 * stored node folders are relative to the linked notes folder, and a Dailies template's
 * stored folder is ignored in favour of the Settings Dailies location.
 */
object FilePerTargetPath {

    /** The vault-relative path [template] captures [draftText] into at [now]; null for a Roam node without a title yet. */
    fun resolve(template: CaptureTemplate, draftText: String, now: LocalDateTime): String? {
        val slug = when (template.kind) {
            TemplateKind.DAILY -> ""
            else -> FilenamePattern.slugFromTitle(FilenamePattern.titleFromDraft(draftText) ?: return null)
        }
        val stem = FilenamePattern.expand(template.filenamePattern, now, slug)
        val dir = template.roamDirectory.trim('/')
        return if (dir.isBlank()) "$stem.org" else "$dir/$stem.org"
    }
}

/**
 * [this] with each file-per-target template's folder resolved to a vault path through
 * [scope] ([LinkedNotesScope.resolve]), for writing and showing where a capture goes:
 * a Roam node template's own folder, and for a Dailies template [dailiesDirectory]
 * (Settings > Linked Notes > Dailies location), so a Dailies capture always follows the
 * current setting rather than a folder saved with the template. Both are relative to
 * the linked notes folder. Org templates are returned unchanged. While the Dailies
 * location isn't set ([dailiesDirectory] null) a Dailies template shows the folder
 * root, but a capture with it asks for a location and writes nothing
 * (`CaptureViewModel.dailiesLocationSet`).
 */
fun List<CaptureTemplate>.withLinkedNotesFolders(scope: LinkedNotesScope, dailiesDirectory: String?): List<CaptureTemplate> =
    map {
        when (it.kind) {
            TemplateKind.PLAIN -> it
            TemplateKind.ROAM_NODE -> it.copy(roamDirectory = scope.resolve(it.roamDirectory))
            TemplateKind.DAILY -> it.copy(roamDirectory = scope.resolve(dailiesDirectory.orEmpty()))
        }
    }
