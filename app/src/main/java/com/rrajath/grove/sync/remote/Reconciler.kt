package com.rrajath.grove.sync.remote

import com.rrajath.grove.vault.Vault
import com.rrajath.grove.vault.vaultPath
import com.rrajath.grove.vault.vaultSyncState
import com.rrajath.grove.vault.vaultWorkingCopy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** What one pass did, by vault-relative path. */
data class ReconcileResult(
    /** Files written or deleted in the working copy; the index must reread them. */
    val changedHere: Set<String>,
    /** Files written or deleted on the server. */
    val changedOnServer: Set<String>,
    /** Files that differ on both sides. Neither version was touched. */
    val conflicts: Set<String>,
    /** Files another client wrote at the same moment as this pass; one write may have hidden the other. */
    val changedDuringWrite: Set<String>,
    /** Files that couldn't be synced this time, with the reason. The rest of the pass went on. */
    val failed: Map<String, IOException>,
    /** Why the pass stopped early, or null when it ran to its end. */
    val error: IOException?,
)

/** What a pass does about one file. */
internal enum class SyncAction {
    NOTHING, UPLOAD, DOWNLOAD, COMPARE, DELETE_ON_SERVER, DELETE_HERE, FORGET
}

/**
 * The three-way decision for one file: what each side holds now against what they last agreed on.
 * [local] is a content hash and [remote] a server revision; null means there is no file.
 *
 * A delete only wins against an unchanged file. Against an edit, the edit is copied back.
 */
internal fun decide(base: Baseline?, local: String?, remote: String?): SyncAction {
    val localChanged = local != base?.hash
    val remoteChanged = remote != base?.revision
    return when {
        local == null && remote == null -> if (base == null) SyncAction.NOTHING else SyncAction.FORGET
        !localChanged && !remoteChanged -> SyncAction.NOTHING
        remote == null -> if (localChanged) SyncAction.UPLOAD else SyncAction.DELETE_HERE
        local == null -> if (remoteChanged) SyncAction.DOWNLOAD else SyncAction.DELETE_ON_SERVER
        localChanged && remoteChanged -> SyncAction.COMPARE
        localChanged -> SyncAction.UPLOAD
        else -> SyncAction.DOWNLOAD
    }
}

/**
 * Brings one remote vault's working copy and its server folder in step. One instance per vault.
 *
 * A pass plans first (list both sides, compare with the baselines), then handles each file:
 * network transfers go through temp files with no lock held, and the working copy is changed only
 * under the vault's write lock, after checking the file still holds what was planned against. A
 * file that moved on in the meantime is left for the next pass, where it counts as a change here.
 *
 * A baseline is recorded only after both sides are known to hold the same content. If a pass dies
 * in between, the next one finds equal files with an old baseline and just records them.
 */
class Reconciler(
    vaultId: String,
    filesDir: File,
    private val backend: RemoteBackend,
    /** The vault over this working copy. Asked for each time: the app rebuilds it, lock included. */
    private val vault: () -> Vault,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    now: () -> Long = System::currentTimeMillis,
) {
    private class State(val baselines: BaselineStore, val hashes: LocalHashes)

    private val copy = WorkingCopy(vaultWorkingCopy(filesDir, vaultId))
    private val state by lazy {
        val dir = vaultSyncState(filesDir, vaultId)
        State(BaselineStore(dir), LocalHashes(dir, copy, now))
    }
    private val writer = RemoteWriter(backend)
    private val passMutex = Mutex()

    /** Files with a change here that hasn't reached the server. Never uses the network. */
    suspend fun pendingChanges(): Set<String> = withContext(io) {
        val baselines = knownBaselines()
        (copy.list() + baselines.paths).filterTo(sortedSetOf()) {
            state.hashes.hashOf(it) != baselines[it]?.hash
        }
    }

    suspend fun reconcile(): ReconcileResult = passMutex.withLock {
        withContext(io) { Pass(knownBaselines(), state.hashes).run() }
    }

    /**
     * The baselines, unless the working copy itself is gone. Then every baseline would read as
     * "deleted here" and empty the server, so start over as a first sync instead.
     */
    private fun knownBaselines(): BaselineStore =
        state.baselines.also { if (!copy.exists()) it.clear() }

    private inner class Pass(private val baselines: BaselineStore, private val hashes: LocalHashes) {
        private val changedHere = sortedSetOf<String>()
        private val changedOnServer = sortedSetOf<String>()
        private val conflicts = sortedSetOf<String>()
        private val changedDuringWrite = sortedSetOf<String>()
        private val failed = sortedMapOf<String, IOException>()

        suspend fun run(): ReconcileResult {
            var error: IOException? = null
            copy.clearTemps()
            try {
                var sinceSave = 0
                for (step in plan()) {
                    currentCoroutineContext().ensureActive()
                    try {
                        step.run()
                    } catch (e: RemoteFileException) {
                        failed[step.path] = e
                    } catch (e: LocalFileException) {
                        failed[step.path] = e
                    }
                    if (++sinceSave == SAVE_EVERY) {
                        baselines.save()
                        sinceSave = 0
                    }
                }
            } catch (e: IOException) {
                error = e
            } finally {
                try {
                    baselines.save()
                    hashes.save(copy.list())
                } catch (e: IOException) {
                    if (error == null) error = e
                }
            }
            return ReconcileResult(changedHere, changedOnServer, conflicts, changedDuringWrite, failed, error)
        }

        private suspend fun plan(): List<Step> {
            val remote = listServer()
            return (copy.list() + remote.keys + baselines.paths).toSortedSet().mapNotNull { path ->
                currentCoroutineContext().ensureActive()
                val base = baselines[path]
                val local = hashes.hashOf(path)
                val entry = remote[path]
                val action = decide(base, local, entry?.revision)
                if (action == SyncAction.NOTHING) null else Step(path, action, base, local, entry)
            }
        }

        private suspend fun listServer(): Map<String, RemoteEntry> {
            val files = HashMap<String, RemoteEntry>()
            val folders = ArrayDeque(listOf(""))
            while (folders.isNotEmpty()) {
                val dir = folders.removeFirst()
                for (entry in backend.listFolder(dir)) {
                    val leaf = entry.path.substringAfterLast('/')
                    if (!isPlainName(leaf) || entry.path != vaultPath(dir, leaf)) {
                        throw IOException("The server listed a name outside the folder \"$dir\"")
                    }
                    when {
                        !entry.isDir -> files[entry.path] = entry
                        !isSystemFolder(leaf) -> folders += entry.path
                    }
                }
            }
            return files
        }

        private inner class Step(
            val path: String,
            val action: SyncAction,
            val base: Baseline?,
            /** Hash of the file here when the pass was planned. */
            val local: String?,
            val remote: RemoteEntry?,
        ) {
            private val serverPath = remote?.path ?: base?.serverPath ?: path

            suspend fun run() {
                when (action) {
                    SyncAction.NOTHING -> Unit
                    SyncAction.FORGET -> baselines.remove(path)
                    SyncAction.UPLOAD -> upload(expected = remote?.revision)
                    SyncAction.DOWNLOAD, SyncAction.COMPARE -> fetch(remote!!)
                    SyncAction.DELETE_ON_SERVER -> deleteOnServer(remote!!.revision)
                    SyncAction.DELETE_HERE -> deleteHere()
                }
            }

            private suspend fun upload(expected: String?, isRetry: Boolean = false) {
                // Gone since planning: the next pass sees a delete.
                val size = copy.stat(path)?.size ?: return
                val body = UploadBody(size) {
                    try {
                        copy.open(path)
                    } catch (_: IOException) {
                        throw LocalFileException("Couldn't read $path")
                    }
                }
                when (val outcome = writer.upload(serverPath, expected, body)) {
                    is RemoteWriter.Outcome.Done -> {
                        agree(outcome.hash, outcome.revision)
                        changedOnServer += path
                    }
                    is RemoteWriter.Outcome.ServerMoved -> when {
                        isRetry -> Unit // Still moving; the next pass takes it from the start.
                        // Deleted there after the listing: the edit wins.
                        outcome.now == null -> upload(expected = null, isRetry = true)
                        else -> fetch(outcome.now, isRetry = true)
                    }
                    // The old baseline stays, so the next pass sees both sides changed and keeps both.
                    is RemoteWriter.Outcome.ChangedAfterWrite -> changedDuringWrite += path
                }
            }

            /**
             * Downloads [entry] and decides on its content, which can show that the server's new
             * revision isn't a change after all, or that both sides made the same change.
             */
            private suspend fun fetch(entry: RemoteEntry, isRetry: Boolean = false) {
                val temp = copy.newTemp()
                try {
                    val hash = backend.get(entry.path) { stream -> temp.writeSynced { stream.sha256(it) } }
                    when {
                        hash == local -> agree(hash, entry.revision)
                        // Only the revision moved, so what happened here is the only change.
                        hash == base?.hash -> when {
                            isRetry -> Unit // Still moving; the next pass takes it from the start.
                            local == null -> deleteOnServer(entry.revision, isRetry = true)
                            else -> upload(entry.revision, isRetry = true)
                        }
                        local == null || local == base?.hash -> install(temp, hash, entry.revision)
                        else -> conflicts += path
                    }
                } finally {
                    temp.delete()
                }
            }

            private suspend fun install(temp: File, hash: String, revision: String) {
                val installed = vault().withWriteLock {
                    val unchanged = hashes.hashOf(path) == local
                    if (unchanged) copy.install(temp, path)
                    unchanged
                }
                if (!installed) return // Saved here meanwhile; the next pass compares the two.
                agree(hash, revision)
                changedHere += path
            }

            private suspend fun deleteOnServer(expected: String, isRetry: Boolean = false) {
                if (copy.stat(path) != null) return // Created again since planning.
                when (val outcome = writer.delete(serverPath, expected)) {
                    is RemoteWriter.Outcome.Done -> {
                        baselines.remove(path)
                        changedOnServer += path
                    }
                    // Edited there after the listing: the edit wins and comes back here.
                    is RemoteWriter.Outcome.ServerMoved -> when {
                        outcome.now == null -> baselines.remove(path)
                        !isRetry -> fetch(outcome.now, isRetry = true)
                    }
                    is RemoteWriter.Outcome.ChangedAfterWrite -> {
                        changedDuringWrite += path
                        // What is there now was never seen here, so the next pass downloads it.
                        baselines.remove(path)
                    }
                }
            }

            private suspend fun deleteHere() {
                val deleted = vault().withWriteLock {
                    val unchanged = hashes.hashOf(path) == local
                    if (unchanged) copy.delete(path)
                    unchanged
                }
                if (!deleted) return // Edited here meanwhile; the next pass uploads it.
                baselines.remove(path)
                changedHere += path
            }

            /** Records that both sides hold the content [hash], at the server's [revision]. */
            private fun agree(hash: String, revision: String) {
                baselines[path] = Baseline(hash, revision, serverPath)
            }
        }
    }

    private companion object {
        /** Files between saves of the baselines; what a killed first sync has to compare again. */
        const val SAVE_EVERY = 50
    }
}
