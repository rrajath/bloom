package com.rrajath.grove.capture

import java.time.LocalDateTime

/**
 * Where a [CaptureTemplate.isFilePerTarget] capture writes: [CaptureTemplate.roamDirectory]
 * plus [CaptureTemplate.filenamePattern] expanded for the capture time, with `.org`.
 *
 * A Roam node's file is named from the draft's `#+title:`, so it has no path until the
 * draft has a title. A Dailies file is named by date alone, so it always has one. For a
 * Dailies template, [CaptureTemplate.roamDirectory] must already hold the Dailies folder
 * from Settings ([withDailiesFolder]); the stored value is ignored.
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
 * [this] with each Dailies template's folder set to [dailiesDirectory] (Settings > Roam
 * Features > Dailies location), so a Dailies capture always follows the current setting
 * rather than a folder saved with the template. Other templates are returned unchanged.
 */
fun List<CaptureTemplate>.withDailiesFolder(dailiesDirectory: String): List<CaptureTemplate> =
    map { if (it.kind == TemplateKind.DAILY) it.copy(roamDirectory = dailiesDirectory.trim('/')) else it }
