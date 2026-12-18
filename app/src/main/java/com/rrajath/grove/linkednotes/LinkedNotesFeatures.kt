package com.rrajath.grove.linkednotes

import com.rrajath.grove.settings.GroveSettings

/**
 * Which linked-notes features are on right now: the [LinkedNotesScope] is
 * active (the linked notes folder is picked, on disk or not yet) and the
 * matching Settings § Linked Notes setting is on. Every app-level gate reads
 * this, so every surface hides the same things while no folder is picked
 * (`openspec/changes/linked-notes-folder-gate`, design §1, §3).
 *
 * These gates say only whether a feature runs at all. Whether it applies to
 * a given file is [LinkedNotesScope.inScope] / [LinkedNotesScope.nodeKey].
 */
data class LinkedNotesFeatures(
    /** Roam node capture templates: the linked notes folder is picked ([com.rrajath.grove.capture.isShown]). */
    val nodes: Boolean,
    /**
     * The Dailies drawer entry and screen, and Dailies capture templates: the folder
     * is picked and the Dailies location is set.
     */
    val dailies: Boolean,
    /** The Backlinks bar and sheet. */
    val backlinks: Boolean,
    /** Link suggestions while typing and create-node-from-selection. */
    val suggestions: Boolean,
    /** "Open small files as one note". */
    val openWholeFile: Boolean,
) {
    companion object {
        val None = LinkedNotesFeatures(nodes = false, dailies = false, backlinks = false, suggestions = false, openWholeFile = false)

        fun of(scope: LinkedNotesScope, settings: GroveSettings): LinkedNotesFeatures =
            if (!scope.isActive) {
                None
            } else {
                LinkedNotesFeatures(
                    nodes = true,
                    dailies = settings.orgRoamDailiesDirectory != null,
                    backlinks = settings.linkedNotesShowBacklinks,
                    suggestions = settings.linkedNotesShowSuggestions,
                    openWholeFile = settings.linkedNotesOpenWholeFile,
                )
            }
    }
}
