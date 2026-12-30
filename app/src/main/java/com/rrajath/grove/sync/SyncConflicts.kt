package com.rrajath.grove.sync

import com.github.difflib.DiffUtils
import com.rrajath.grove.vault.FileStore
import com.rrajath.grove.vault.RemoteVaultStore

/**
 * The schemes a vault in a local folder runs: Syncthing only. A copy named by any other tool is
 * listed as an ordinary notebook there.
 */
object SyncConflicts : ConflictSchemes(listOf(SyncthingScheme))

/**
 * The schemes a remote vault runs: any client can leave its copies on the server. This app's own
 * goes first: its copy of another client's copy without an extension looks like the client's.
 */
object RemoteConflicts :
    ConflictSchemes(listOf(ServerSyncScheme, SyncthingScheme, NextcloudScheme, SeafileScheme))

/** Only the copies this app makes itself, which any file of a remote vault can have. */
internal object OwnConflicts : ConflictSchemes(listOf(ServerSyncScheme))

/**
 * Whether two versions of [path] can be compared and merged line by line: notes and their archives.
 * Merging the lines of any other text file could break it.
 */
internal fun isOrgText(path: String): Boolean = path.endsWith(".org") || path.endsWith(".org_archive")

/** The schemes for the vault that [store] holds. */
fun conflictSchemesOf(store: FileStore): ConflictSchemes =
    if (store is RemoteVaultStore) RemoteConflicts else SyncConflicts

object ConflictResolver {

    /**
     * "Keep both": line-diffs [mainText] against [conflictText] and, at every
     * spot they diverge, keeps both versions back-to-back in place instead of
     * picking one (PRD §6.4) — e.g. a 2-line heading in the current file and a
     * different 3-line heading in the conflict copy both end up in the result,
     * right where they diverge, rather than the whole conflict copy being
     * appended at the end. Lines the two files agree on (the common case for
     * most of a file) are kept once.
     */
    fun keepBoth(mainText: String, conflictText: String): String {
        val mainLines = mainText.split("\n")
        val conflictLines = conflictText.split("\n")
        val deltas = DiffUtils.diff(mainLines, conflictLines).deltas.sortedBy { it.source.position }

        val result = mutableListOf<String>()
        var pos = 0
        for (delta in deltas) {
            result.addAll(mainLines.subList(pos, delta.source.position))
            result.addAll(delta.source.lines)
            result.addAll(delta.target.lines)
            pos = delta.source.position + delta.source.lines.size
        }
        result.addAll(mainLines.subList(pos, mainLines.size))
        return result.joinToString("\n")
    }
}
