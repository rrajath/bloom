package com.rrajath.grove.sync

import kotlinx.coroutines.flow.StateFlow

/**
 * Narrow interface over the sync side-effects that ViewModels invoke, so a test
 * can hand a VM a recording fake instead of the real [SyncManager] (which stands
 * up WorkManager, the continuous-mode poll and a foreground Service). [SyncManager]
 * implements it; every member below already exists there.
 */
interface SyncTrigger {
    /** Current sync state machine position (Idle → Checking → … → Done/Conflict/Error). */
    val state: StateFlow<SyncState>

    /** The most recent completed sync's result, or null before the first pass. */
    val lastResult: StateFlow<SyncResult?>

    /** Coalesced request for a full directory-diff sync pass. */
    fun requestSync(reason: String)

    /**
     * [requestSync], and for a remote vault also a pass with its server, which [requestSync] alone
     * leaves out. For when the user asks for a sync.
     */
    fun requestServerSync(reason: String) = requestSync(reason)

    /** Reindex a single file the caller just wrote, skipping the full directory diff. */
    fun requestReindex(fileName: String, text: String, reason: String)

    /** Wipe the index and rebuild from scratch (todo-keyword config changed). */
    fun clearAndResync(reason: String)

    /** Force Load: drop this notebook's cached index and re-pull it from disk. */
    suspend fun forceReload(fileName: String)

    /** The base file's text paired with its pending conflict copy's text, or null if no conflict of texts. */
    suspend fun conflictTexts(baseName: String): Pair<String, String>?

    /**
     * The server's version that sync put beside [baseName], as a file name, or null. The only
     * conflict copy that a file the index doesn't know can have.
     */
    suspend fun ownCopyName(baseName: String): String? = null

    /**
     * Both versions of [baseName] when it is a conflicted file with no org text to compare, such as
     * an attachment, whether or not it still exists here. Else null.
     */
    suspend fun fileConflict(baseName: String): FileConflict?

    /** Apply [resolution] to [baseName]'s conflict copy; false if nothing was written. */
    suspend fun resolveConflict(baseName: String, resolution: ConflictResolution): Boolean

    /**
     * The conflict copy left behind for [baseName] after the notebook itself was
     * deleted, or null when there is no such orphaned copy (or the notebook
     * exists again, making it a regular conflict).
     */
    suspend fun orphanedConflict(baseName: String): OrphanedConflictCopy?

    /** Apply [resolution] to [baseName]'s orphaned conflict copy; false if nothing was written. */
    suspend fun resolveOrphanedConflict(baseName: String, resolution: OrphanResolution): Boolean
}
