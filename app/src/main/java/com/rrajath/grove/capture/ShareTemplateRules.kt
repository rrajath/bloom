// i18n: capture placeholders are org-capture syntax, never translate
package com.rrajath.grove.capture

import com.rrajath.grove.settings.LinkedNotesSystem

/**
 * Which capture templates the share sheet offers, and whether tapping one can
 * save straight away or has to open the Capture Editor. Pure, so the rules are
 * unit-testable; tokenized by [PlaceholderExpander.tokens] so they can never
 * disagree with what expansion actually substitutes.
 */
object ShareTemplateRules {

    private val SHARED_KEYS = setOf("%shared_url", "%shared_text")
    private val INPUT_KEYS = setOf(PlaceholderExpander.PROMPT_TOKEN, "%?", "%cursor")

    /** The text a capture expands: a Roam node's or Dailies template's new-file template, else the template body. */
    private fun body(template: CaptureTemplate): String =
        if (template.isFilePerTarget) template.newFileTemplate else template.template

    /** True when the template uses `%shared_url` or `%shared_text`, so the share sheet lists it. */
    fun isShareCapable(template: CaptureTemplate): Boolean =
        PlaceholderExpander.tokens(body(template)).any { it in SHARED_KEYS }

    /**
     * True when the template expands `%shared_url`, so a share with no URL leaves
     * a gap in it; the share sheet then notes that no link was shared.
     */
    fun usesSharedUrl(template: CaptureTemplate): Boolean =
        "%shared_url" in PlaceholderExpander.tokens(body(template))

    /**
     * True when the template can't be completed without the user: a Roam node
     * (it needs a title) or a Dailies template (it may append to an existing day
     * file, which the Capture Editor resolves), or a body with a `%^{prompt}`,
     * `%?` or `%cursor`.
     */
    /**
     * The share sheet's list: the share-capable templates in section order (Org capture,
     * Roam nodes, Dailies), each section in its configured order, leaving out kinds that
     * aren't [TemplateKind.isShown] for [activeSystem].
     */
    fun sheetTemplates(all: List<CaptureTemplate>, activeSystem: LinkedNotesSystem?): List<CaptureTemplate> =
        all.filter { isShareCapable(it) && it.kind.isShown(activeSystem) }.inSectionOrder()

    fun needsInput(template: CaptureTemplate): Boolean =
        template.isFilePerTarget ||
            PlaceholderExpander.tokens(body(template)).any { it in INPUT_KEYS }
}
