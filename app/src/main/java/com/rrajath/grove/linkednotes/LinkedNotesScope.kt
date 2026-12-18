package com.rrajath.grove.linkednotes

import com.rrajath.grove.attach.AttachConfig
import com.rrajath.grove.attach.AttachSkipRoots
import com.rrajath.grove.attach.normalizeVaultPath
import com.rrajath.grove.data.NoteEntity
import com.rrajath.grove.data.NotebookEntity
import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.LinkedNotesSystem

/**
 * Where linked notes are on: off, waiting for a folder, or active on a folder.
 * Every non-[Active] state turns every linked-notes feature off. A folder that
 * isn't on disk is still [Active] (design §6): it's created by the first file
 * written into it, and until then features simply find no files.
 */
sealed interface LinkedNotesState {
    /** Any state in which linked-notes features don't run. */
    sealed interface Inactive : LinkedNotesState

    /** Settings § Linked Notes system is Off. */
    data object Off : Inactive

    /** A system is chosen but no folder has been picked yet. */
    data object NoFolder : Inactive

    /**
     * Linked notes run on [folder], vault-relative; "" is the whole vault. [exists] is
     * false while the folder isn't on disk (not created yet, or renamed or deleted
     * outside Bloom); it only drives the Linked Notes page's does-not-exist-yet hint.
     */
    data class Active(val folder: String, val exists: Boolean = true) : LinkedNotesState
}

/**
 * The single answer to "does this file or heading take part in linked notes?"
 * (`openspec/changes/linked-notes-folder-scope`, design §1). Immutable: a new
 * scope is built whenever settings, the vault's folders or the attachment
 * folder change ([LinkedNotesScopeSource]).
 *
 * Three seams cover every linked-notes feature: [inScope] for a path,
 * [nodeKey] for a file or heading, and [resolve] for a folder-relative path.
 * Org-roam is the only system today; its node key is the `:ID:`.
 *
 * Membership is a pure function of a file's current path, so moving a file
 * across the folder boundary changes it with no bookkeeping.
 */
data class LinkedNotesScope(
    val state: LinkedNotesState,
    /**
     * The attachment folder setting; files under an attachment directory are
     * never in scope. Null only for [Off], which never checks a path; `data/`
     * folders are excluded either way.
     */
    val attach: AttachConfig?,
) {
    private val attachRoots = attach?.let(AttachSkipRoots::of) ?: AttachSkipRoots.DataOnly

    /** True only in [LinkedNotesState.Active]: the gate for every linked-notes feature. */
    val isActive: Boolean get() = state is LinkedNotesState.Active

    /**
     * The folder this scope resolves against, vault-relative ("" = whole vault):
     * the active folder, or null while Off or unpicked.
     */
    val folder: String?
        get() = (state as? LinkedNotesState.Active)?.folder

    /**
     * Whether the vault-relative [path] is inside the active folder and not
     * excluded. The folder match compares whole segments, so folder `org-roam`
     * never matches `org-roam2/a.org`. Always false while inactive.
     */
    fun inScope(path: String): Boolean {
        val p = path.trim('/')
        if (p.isEmpty()) return false
        if (p.substringAfterLast('/').contains(SYNC_CONFLICT_MARKER)) return false
        return folderInScope(p.substringBeforeLast('/', missingDelimiterValue = ""))
    }

    /**
     * Whether a file created directly in the vault-relative folder [dir] ("" = the
     * vault root) would be in scope: [dir] is the active folder or under it, and
     * not an excluded directory. Always false while inactive.
     */
    fun folderInScope(dir: String): Boolean {
        val active = state as? LinkedNotesState.Active ?: return false
        val d = dir.trim('/')
        val f = active.folder
        if (f.isNotEmpty() && d != f && !d.startsWith("$f/")) return false
        return !isExcludedDir(d)
    }

    /**
     * Whether the vault-relative [path] sits outside the active folder and is
     * not otherwise excluded: where the Backlinks "Outside <folder>" group
     * takes its links from. Never true for "Whole vault" or while inactive.
     */
    fun outsideFolder(path: String): Boolean {
        val active = state as? LinkedNotesState.Active ?: return false
        val f = active.folder
        if (f.isEmpty()) return false
        val p = path.trim('/')
        if (p.isEmpty()) return false
        if (p.substringAfterLast('/').contains(SYNC_CONFLICT_MARKER)) return false
        val d = p.substringBeforeLast('/', missingDelimiterValue = "")
        if (d == f || d.startsWith("$f/")) return false
        return !isExcludedDir(d)
    }

    /**
     * [inScope] or [outsideFolder] in one pass: whether the vault-relative [path]
     * is any file the linked half of Backlinks can list, inside the folder or in
     * its "Outside" group. False only for excluded files, or while inactive.
     */
    fun inOrOutside(path: String): Boolean {
        if (state !is LinkedNotesState.Active) return false
        val p = path.trim('/')
        if (p.isEmpty()) return false
        if (p.substringAfterLast('/').contains(SYNC_CONFLICT_MARKER)) return false
        return !isExcludedDir(p.substringBeforeLast('/', missingDelimiterValue = ""))
    }

    /**
     * The node key of a file or heading at [path] carrying [id], or null when
     * it isn't a node: out of scope, no `:ID:`, or [excluded] by `ROAM_EXCLUDE`.
     * Org-roam's key is the `:ID:` itself.
     */
    fun nodeKey(path: String, id: String?, excluded: Boolean): String? =
        id?.takeIf { it.isNotBlank() && !excluded && inScope(path) }

    /** [nodeKey] for a file, from its index row (file-level `:ID:` and `ROAM_EXCLUDE`). */
    fun nodeKey(notebook: NotebookEntity): String? =
        nodeKey(notebook.fileName, notebook.orgId, notebook.roamExclude)

    /** [nodeKey] for the file [fileName], from its parsed [doc] (file-level `:ID:` and `ROAM_EXCLUDE`). */
    fun nodeKey(fileName: String, doc: OrgDocument): String? =
        nodeKey(fileName, doc.fileId, doc.fileRoamExcluded())

    /** [nodeKey] for a heading, from its index row (a file-level exclude is folded in at index time). */
    fun nodeKey(note: NoteEntity): String? =
        nodeKey(note.fileName, note.orgId, note.roamExclude)

    /**
     * The vault-relative path of [relative], a path inside the linked notes
     * folder (Dailies location, node template folder). A path that tries to
     * climb out of the folder with `..` resolves to the folder itself. While
     * no folder is picked this resolves against the vault root.
     */
    fun resolve(relative: String): String {
        val inside = normalizeVaultPath(relative.trim()) ?: ""
        return listOf(folder.orEmpty(), inside).filter { it.isNotEmpty() }.joinToString("/")
    }

    /**
     * Folders never in scope, whatever the linked notes folder: Syncthing's
     * `.stversions/` history and anything under an attachment directory
     * (org-attach's `data/` next to a note, or the configured folder). Syncthing
     * conflict copies are excluded by file name in [inScope].
     */
    private fun isExcludedDir(dir: String): Boolean {
        if (dir.isEmpty()) return false
        val segments = dir.split('/')
        if (segments.any { it == STVERSIONS }) return true
        var prefix = ""
        for (seg in segments) {
            prefix = if (prefix.isEmpty()) seg else "$prefix/$seg"
            if (attachRoots.isAttachRoot(prefix)) return true
        }
        return false
    }

    companion object {
        private const val SYNC_CONFLICT_MARKER = ".sync-conflict-" // i18n: Syncthing file name, never translated
        private const val STVERSIONS = ".stversions" // i18n: Syncthing folder name, never translated

        /** Linked notes off: what every consumer sees before settings load. */
        val Off = LinkedNotesScope(LinkedNotesState.Off, attach = null)

        /**
         * The scope for [settings]. [folderExists] answers whether a picked,
         * non-root folder is on disk (only [LinkedNotesState.Active.exists] depends
         * on it); [attach] supplies the attachment folder to exclude.
         */
        fun of(
            settings: GroveSettings,
            folderExists: (String) -> Boolean,
            attach: AttachConfig,
        ): LinkedNotesScope = of(settings.linkedNotesSystem, settings.orgRoamFolder, folderExists, attach)

        /** [of] from the two settings that decide the state: the system and its picked folder (null = none). */
        fun of(
            system: LinkedNotesSystem,
            pickedFolder: String?,
            folderExists: (String) -> Boolean,
            attach: AttachConfig,
        ): LinkedNotesScope {
            val state = when (system) {
                LinkedNotesSystem.OFF -> LinkedNotesState.Off
                LinkedNotesSystem.ORG_ROAM -> {
                    val folder = pickedFolder?.let { normalizeVaultPath(it) ?: "" }
                    if (folder == null) {
                        LinkedNotesState.NoFolder
                    } else {
                        LinkedNotesState.Active(folder, exists = folder.isEmpty() || folderExists(folder))
                    }
                }
            }
            return LinkedNotesScope(state, attach)
        }
    }
}
