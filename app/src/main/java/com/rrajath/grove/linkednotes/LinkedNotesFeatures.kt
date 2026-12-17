package com.rrajath.grove.linkednotes

import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.LinkedNotesSystem

/**
 * Which linked-notes features are on right now: the [LinkedNotesScope] is
 * active (a system is chosen, its folder is picked and on disk) and the
 * matching Settings § Linked Notes toggle is on. Every app-level gate reads
 * this, so Off, no folder and a missing folder all hide the same things
 * (`openspec/changes/linked-notes-folder-scope`, design §1).
 *
 * These gates say only whether a feature runs at all. Whether it applies to
 * a given file is [LinkedNotesScope.inScope] / [LinkedNotesScope.nodeKey].
 */
data class LinkedNotesFeatures(
    /**
     * The system whose features are running, or null while none is. Template kinds
     * belonging to a system show only while it's this one
     * ([com.rrajath.grove.capture.isShown]).
     */
    val system: LinkedNotesSystem?,
    /** The Dailies drawer entry and screen. */
    val dailies: Boolean,
    /** The Backlinks bar and sheet. */
    val backlinks: Boolean,
    /** Link suggestions while typing and create-node-from-selection. */
    val suggestions: Boolean,
    /** "Open small files as one note". */
    val openWholeFile: Boolean,
) {
    companion object {
        val None = LinkedNotesFeatures(system = null, dailies = false, backlinks = false, suggestions = false, openWholeFile = false)

        fun of(scope: LinkedNotesScope, settings: GroveSettings): LinkedNotesFeatures =
            if (!scope.isActive) {
                None
            } else {
                LinkedNotesFeatures(
                    system = settings.linkedNotesSystem,
                    dailies = true,
                    backlinks = settings.linkedNotesShowBacklinks,
                    suggestions = settings.linkedNotesShowSuggestions,
                    openWholeFile = settings.linkedNotesOpenWholeFile,
                )
            }
    }
}
