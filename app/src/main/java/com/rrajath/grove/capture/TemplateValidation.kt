package com.rrajath.grove.capture

import com.rrajath.grove.ui.util.UiText

/** Validation state for one [CaptureTemplate]: target-filename + placeholder checks. */
data class TemplateIssues(
    /** [CaptureTemplate.targetFile] error (PLAIN kind only). */
    val filenameError: UiText? = null,
    /** [CaptureTemplate.roamDirectory] error (ROAM_NODE kind only; a Dailies folder comes from Settings). */
    val directoryError: UiText? = null,
    /** [CaptureTemplate.filenamePattern] error (ROAM_NODE and DAILY kinds). */
    val filenamePatternError: UiText? = null,
    /** Distinct unsupported `%...` tokens found in the template body. */
    val invalidPlaceholders: List<String>,
) {
    val count: Int get() =
        listOfNotNull(filenameError, directoryError, filenamePatternError).size + invalidPlaceholders.size
    val hasErrors: Boolean get() = count > 0
}

object TemplateValidator {
    fun validate(template: CaptureTemplate): TemplateIssues = when (template.kind) {
        TemplateKind.PLAIN -> validate(template.targetFile, template.template)
        TemplateKind.ROAM_NODE -> TemplateIssues(
            directoryError = FilenameValidation.errorForDirectory(template.roamDirectory),
            filenamePatternError = FilenamePattern.errorFor(template.filenamePattern),
            invalidPlaceholders =
                PlaceholderExpander.findInvalid(template.newFileTemplate).map { it.token }.distinct(),
        )
        TemplateKind.DAILY -> TemplateIssues(
            filenamePatternError = FilenamePattern.dailyErrorFor(template.filenamePattern),
            invalidPlaceholders =
                PlaceholderExpander.findInvalid(template.newFileTemplate).map { it.token }.distinct(),
        )
    }

    fun validate(targetFile: String, templateText: String): TemplateIssues = TemplateIssues(
        filenameError = FilenameValidation.errorFor(targetFile),
        invalidPlaceholders = PlaceholderExpander.findInvalid(templateText).map { it.token }.distinct(),
    )
}

/**
 * True when [template] is a Dailies template other than the first one in [templates] and
 * its file name pattern differs from the first's. The Dailies screen names day files by
 * the first template's pattern, so it won't show files this template creates. A warning,
 * not a [TemplateValidator] error: such a template still saves. [template] may be a new,
 * unsaved one (not in [templates]).
 */
fun dailiesPatternMismatch(template: CaptureTemplate, templates: List<CaptureTemplate>): Boolean {
    if (template.kind != TemplateKind.DAILY) return false
    val first = templates.firstOrNull { it.kind == TemplateKind.DAILY } ?: return false
    return first.id != template.id && first.filenamePattern.trim() != template.filenamePattern.trim()
}
