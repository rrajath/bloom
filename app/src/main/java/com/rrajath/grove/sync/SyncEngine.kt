package com.rrajath.grove.sync

import com.rrajath.grove.PerfTrace
import com.rrajath.grove.vault.FileEntry
import com.rrajath.grove.vault.FileStore
import com.rrajath.grove.vault.RemoteVaultStore
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Sync state machine (PRD §13): Idle → Checking → Pulling → Done/Error.
 * In a local-folder vault the .org files on disk ARE the source of truth, so
 * "pulling" means re-indexing files whose revision changed (Syncthing or any
 * other tool may rewrite them at any time). [Problem] is only for vaults on a
 * remote provider; a local-folder vault never reports it.
 */
sealed class SyncState {
    data object Idle : SyncState()
    data object Checking : SyncState()
    data class Pulling(val fileName: String, val index: Int, val total: Int) : SyncState()
    data class Done(val result: SyncResult) : SyncState()
    /** [message] is the failure's own text, or null when it had none (the UI then says "Sync failed"). */
    data class Error(val message: String?) : SyncState()
    /** The provider can't be synced with right now, for a reason the user can act on. */
    data class Problem(val problem: SyncProblem) : SyncState()
}

/** Why a remote provider can't be synced with. */
enum class SyncProblem {
    /** The device has no network connection. */
    OFFLINE,
    /** There is a network, but the server didn't answer as expected (down, VPN off, captive portal). */
    UNREACHABLE,
    /** The server refused the username or password. */
    SIGN_IN_REJECTED,
    /** The server has no room for the upload. */
    STORAGE_FULL,
    /** The server asked for fewer requests. */
    RATE_LIMITED,
}

data class SyncResult(
    val pulled: ImmutableList<String>,
    val removed: ImmutableList<String>,
    /** Notebook file name → its conflict copy's file name (see [ConflictScheme]). */
    val conflicts: ImmutableMap<String, String>,
    val completedAt: Long,
    /**
     * Notebook file name → conflict copy, for copies whose notebook no longer
     * exists (deleted here while another device changed it). Not in [conflicts]:
     * there is no notebook row to mark, so the UI lists these on their own.
     */
    val orphanedConflicts: ImmutableMap<String, String> = persistentMapOf(),
    /**
     * File → the server's version of it, for the files of a remote vault that changed on both sides
     * and aren't listed notebooks: attachments, archives, ignored notes, other clients' copies.
     * Includes files deleted here since.
     */
    val fileConflicts: ImmutableMap<String, String> = persistentMapOf(),
)

/**
 * Indexed state the engine diffs against the store. [isIndexed] is false for a
 * stub row (file discovered but not yet parsed) so the engine re-parses it even
 * if the revision already matches, e.g. after a sync interrupted mid-parse.
 */
data class KnownNotebook(
    val revision: String,
    val conflictFileName: String?,
    val isIndexed: Boolean = true,
)

/** Lightweight placeholder for a newly-discovered file, written before parsing. */
data class NotebookStub(
    val fileName: String,
    val revision: String,
    val lastModified: Long,
    val conflictFileName: String?,
)

/** A notebook a sync has read and parsed, waiting for [NoteIndex.commitNotebooks]. */
abstract class PreparedNotebook {
    abstract val fileName: String

    /** The unparsed inputs, for an index that does all its work at commit. */
    class Pending(
        override val fileName: String,
        val revision: String,
        val text: String,
        val lastModified: Long,
        val conflictFileName: String?,
    ) : PreparedNotebook()
}

/** Persistence boundary so the engine is unit-testable without Room. */
interface NoteIndex {
    /** Last indexed state per notebook file name. */
    suspend fun knownNotebooks(): Map<String, KnownNotebook>

    /**
     * Bulk-write placeholder rows for newly-discovered files in one shot, so
     * the notebook list surfaces every file immediately; [indexNotebook] then
     * fills in each notebook's real detail in the background.
     */
    suspend fun stubNotebooks(stubs: List<NotebookStub>)

    suspend fun indexNotebook(
        fileName: String,
        revision: String,
        text: String,
        lastModified: Long,
        conflictFileName: String?,
    )

    /**
     * The first half of [indexNotebook] for a sync: everything up to the write (read the
     * text, parse it, build rows), with no index access. [commitNotebooks] writes the
     * result. The default defers all the work to [commitNotebooks].
     */
    suspend fun prepareNotebook(
        fileName: String,
        revision: String,
        text: String,
        lastModified: Long,
        conflictFileName: String?,
    ): PreparedNotebook = PreparedNotebook.Pending(fileName, revision, text, lastModified, conflictFileName)

    /**
     * Writes [batch] (from [prepareNotebook]) so listeners see the whole batch as one
     * change, then runs each file's post-index side effects. A file is marked indexed only
     * by this write, so a batch lost to process death is re-parsed by the next sync.
     * The default indexes each file in turn.
     */
    suspend fun commitNotebooks(batch: List<PreparedNotebook>) {
        batch.forEach {
            val p = it as PreparedNotebook.Pending
            indexNotebook(p.fileName, p.revision, p.text, p.lastModified, p.conflictFileName)
        }
    }

    /** Update only the conflict marker (file content unchanged). */
    suspend fun setConflict(fileName: String, conflictFileName: String?)

    suspend fun removeNotebook(fileName: String)

    /** Removes [fileNames] as one change for listeners. The default removes each in turn. */
    suspend fun removeNotebooks(fileNames: List<String>) {
        fileNames.forEach { removeNotebook(it) }
    }
}

class SyncEngine(
    private val store: FileStore,
    private val index: NoteIndex,
    private val clock: () -> Long,
) {
    private val _state = MutableStateFlow<SyncState>(SyncState.Idle)
    val state: StateFlow<SyncState> = _state

    private val schemes = conflictSchemesOf(store)

    val revision: (FileEntry) -> String = { "${it.lastModified}:${it.size}" }

    /**
     * This app's conflict copies in a remote vault's working copy, as the last server pass or walk
     * found them. Null until known: the first pass, and one after [forgetOwnCopies], walk the whole
     * working copy. Only a server pass makes such a copy, so between passes they can only go away.
     */
    private val ownCopies = AtomicReference<Set<String>?>(null)

    /** What the server pass that just ended found ([com.rrajath.grove.sync.remote.ReconcileResult.ownCopies]). */
    fun knowOwnCopies(names: Set<String>) = ownCopies.set(names)

    /** The next pass walks the working copy for conflict copies again. */
    fun forgetOwnCopies() = ownCopies.set(null)

    companion object {
        private const val PARSE_CONCURRENCY = 3
    }

    suspend fun sync(log: (String) -> Unit = {}): SyncResult? =
        PerfTrace.asyncSection(PerfTrace.SYNC_PASS) { syncPass(log) }

    /** This app's conflict copies in the working copy, without a walk when a server pass said which. */
    private suspend fun ownCopiesNow(): List<String> {
        val seen = ownCopies.get()
        val known = seen
            ?: store.listAllRaw().mapNotNullTo(HashSet()) { entry -> entry.name.takeIf(OwnConflicts::isConflictFile) }
        // A copy resolved since (renamed or deleted) is gone; the set is rarely more than a few names.
        val present = known.filterTo(HashSet()) { store.statRaw(it) != null }
        // Unless a server pass that ended meanwhile said more.
        ownCopies.compareAndSet(seen, present)
        return present.toList()
    }

    private suspend fun syncPass(log: (String) -> Unit): SyncResult? {
        _state.value = SyncState.Checking
        return try {
            val entries = PerfTrace.asyncSection(PerfTrace.SYNC_LIST) { store.list() }

            // Notebook file name -> conflict copy; non-.org conflict copies (an
            // image, a stray file a sync tool touched) are dropped here so they
            // never reach the notification/UI layer, which only understands
            // notebooks.
            val onServer = store is RemoteVaultStore
            val allConflicts = schemes.detect(entries.map { it.name }).filterKeys {
                // In a remote vault an ignored note or another client's copy can have a copy too.
                it.endsWith(".org") && !(onServer && (store.isIgnored(it) || schemes.isConflictFile(it)))
            }
            val fileConflicts = if (onServer) {
                OwnConflicts.detect(ownCopiesNow()).filterKeys { it !in allConflicts }
            } else {
                emptyMap()
            }
            val notebooks = entries.filter {
                it.name.endsWith(".org") && !schemes.isConflictFile(it.name)
            }
            // A copy whose notebook is gone (deleted on this device while another
            // device changed it) has no row to hang a conflict marker on, so it is
            // reported separately instead of as a regular conflict.
            val notebookNames = notebooks.mapTo(HashSet()) { it.name }
            val conflicts = allConflicts.filterKeys { it in notebookNames }
            val orphanedConflicts = allConflicts.filterKeys { it !in notebookNames }

            val known = index.knownNotebooks()
            val current = notebooks.associateBy({ it.name }, revision)
            // Re-parse anything not already fully indexed at the current revision:
            // brand-new files, leftover stubs, and content changes alike.
            val changed = notebooks.filter {
                val k = known[it.name]
                k == null || !k.isIndexed || k.revision != current[it.name]
            }
            val removed = (known.keys - current.keys).toList()

            // Discovery/parse split: surface every newly-seen file as a stub in
            // ONE batch (a single notebooksFlow emission) so the list appears in
            // full instantly, then parse each below to fill in title/note count.
            // Only files with no existing row are stubbed, so a content change to
            // an already-shown notebook keeps its detail until the re-parse lands.
            val stubs = changed
                .filter { it.name !in known }
                .map {
                    NotebookStub(
                        fileName = it.name,
                        revision = current.getValue(it.name),
                        lastModified = it.lastModified,
                        conflictFileName = conflicts[it.name],
                    )
                }
            if (stubs.isNotEmpty()) index.stubNotebooks(stubs)

            // Bounded concurrency, not one file at a time: the read (I/O) and
            // parse (CPU) for up to PARSE_CONCURRENCY files now overlap instead
            // of serializing, and a slow per-file side effect (reminder
            // reconcile, inside index.indexNotebook) no longer blocks the next
            // file's read from starting (PERFORMANCE_AUDIT_2026-09-16 F1, F5).
            // No dispatcher is forced here: this inherits whatever dispatcher
            // the caller is already on (Dispatchers.Default in production via
            // SyncManager's appScope), which is also what keeps this safe under
            // a single-threaded TestDispatcher in tests.
            //
            // Parsed files are written in batches (INDEX_BATCH_SIZE files or
            // INDEX_BATCH_WINDOW_MS, whichever comes first), one transaction each,
            // so a 2k-file sync invalidates the notes table a few dozen times
            // instead of once per file; every agenda, calendar and widget query
            // re-runs per invalidation (PERFORMANCE_AUDIT_2026-12-09, "batch
            // index writes"). Single-file saves go through reindexOne, unbatched.
            coroutineScope {
                val semaphore = Semaphore(PARSE_CONCURRENCY)
                val completed = AtomicInteger(0)
                val parsed = Channel<PreparedNotebook>(INDEX_BATCH_SIZE)
                val committer = launch {
                    commitInBatches(parsed) { PerfTrace.asyncSection(PerfTrace.SYNC_COMMIT) { index.commitNotebooks(it) } }
                }
                try {
                    changed.map { entry ->
                        async {
                            semaphore.withPermit {
                                val text = PerfTrace.asyncSection(PerfTrace.SYNC_READ) { store.read(entry.name) }
                                val prepared = PerfTrace.asyncSection(PerfTrace.SYNC_PARSE) {
                                    index.prepareNotebook(
                                        fileName = entry.name,
                                        revision = current.getValue(entry.name),
                                        text = text,
                                        lastModified = entry.lastModified,
                                        conflictFileName = conflicts[entry.name],
                                    )
                                }
                                parsed.send(prepared)
                                _state.value = SyncState.Pulling(entry.name, completed.incrementAndGet(), changed.size)
                                log("pulled ${entry.name}")
                            }
                        }
                    }.awaitAll()
                } finally {
                    parsed.close()
                }
                committer.join()
            }
            // Removals are batched like writes, one transaction per INDEX_BATCH_SIZE
            // files, so deleting a folder of 2k files isn't 2k invalidations.
            removed.chunked(INDEX_BATCH_SIZE).forEach { batch ->
                index.removeNotebooks(batch)
                batch.forEach { log("removed $it from index") }
            }
            // Conflict markers can change without the file content changing
            // (a sync tool dropping a conflict copy next to it).
            val changedNames = changed.mapTo(HashSet()) { it.name }
            notebooks.forEach { nb ->
                if (nb.name !in changedNames && known[nb.name]?.conflictFileName != conflicts[nb.name]) {
                    index.setConflict(nb.name, conflicts[nb.name])
                }
            }
            conflicts.forEach { (base, copy) -> log("conflict: $base vs $copy") }
            orphanedConflicts.forEach { (base, copy) -> log("conflict: $base deleted, $copy remains") }
            fileConflicts.forEach { (base, copy) -> log("conflict: $base vs $copy") }

            val result = SyncResult(
                pulled = changed.map { it.name }.toImmutableList(),
                removed = removed.toImmutableList(),
                conflicts = conflicts.toImmutableMap(),
                orphanedConflicts = orphanedConflicts.toImmutableMap(),
                fileConflicts = fileConflicts.toImmutableMap(),
                completedAt = clock(),
            )
            _state.value = SyncState.Done(result)
            result
        } catch (e: Exception) {
            log("sync failed: ${e.message}")
            _state.value = SyncState.Error(e.message)
            null
        }
    }

    /**
     * Re-index a single already-known file the caller just wrote, skipping the
     * whole-directory [list] + revision diff [sync] does. Reads only this file's
     * metadata via [FileStore.stat] (which [com.rrajath.grove.vault.SafFileStore]
     * serves as a targeted single-document query, not a full enumeration), so the
     * cost is independent of vault size. For the in-app single-note save path,
     * where the changed file and its new text are already in hand.
     * See PERFORMANCE_AUDIT_2026-08-27 #1. No-op if the file has since vanished.
     */
    suspend fun reindexOne(fileName: String, text: String, conflictFileName: String?) =
        PerfTrace.asyncSection(PerfTrace.SYNC_REINDEX_ONE) {
            // A save into an ignored file must not index it; the next full sync wouldn't either.
            if (store.isIgnored(fileName)) return@asyncSection
            val stat = store.stat(fileName) ?: return@asyncSection
            index.indexNotebook(
                fileName = fileName,
                revision = revision(stat),
                text = text,
                lastModified = stat.lastModified,
                conflictFileName = conflictFileName,
            )
        }
}
