package com.rrajath.grove.sync.remote

import com.rrajath.grove.PerfTrace
import com.rrajath.grove.sync.ConflictSource
import com.rrajath.grove.sync.RemoteConflicts
import com.rrajath.grove.sync.ServerSyncScheme
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.vault.isAppleDouble
import com.rrajath.grove.vault.vaultPath
import com.rrajath.grove.vault.vaultSyncState
import com.rrajath.grove.vault.vaultWorkingCopy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/** What one pass did, by vault-relative path. */
data class ReconcileResult(
    /** Files written or deleted in the working copy; the index must reread them. */
    val changedHere: Set<String>,
    /** Files written or deleted on the server. */
    val changedOnServer: Set<String>,
    /**
     * Files that differ on both sides and wait for the user, from this pass or an earlier one.
     * Neither version was touched. The server's is in a copy beside the file.
     */
    val conflicts: Set<String>,
    /** Files another client wrote at the same moment as this pass; one write may have hidden the other. */
    val changedDuringWrite: Set<String>,
    /**
     * Files deleted on the server that are kept here until the user answers, because there are so
     * many of them. Pass the answer to [Reconciler.reconcile].
     */
    val heldDeletes: Set<String>,
    /** Files left alone on both sides because their names can't be told apart. */
    val collisions: List<NameCollision>,
    /** Files that couldn't be synced this time, with the reason. The rest of the pass went on. */
    val failed: Map<String, IOException>,
    /** Why the pass stopped early, or null when it ran to its end. */
    val error: IOException?,
    /**
     * This app's conflict copies ([ServerSyncScheme]) in the working copy as the pass left it, of
     * any file, attachments included. Null when the pass couldn't list the working copy.
     */
    val ownCopies: Set<String>? = null,
)

/** The user's answer about [paths], the [ReconcileResult.heldDeletes] they were shown. */
data class HeldDeletesAnswer(val paths: Set<String>, val choice: Choice) {
    enum class Choice { DELETE_HERE, RESTORE_TO_SERVER }
}

/** How a file here differs from what both sides last agreed on. */
enum class PendingChange { NEW, EDITED, DELETED }

/** A pass at work on [path], with [done] of the [total] files it has to handle behind it. */
data class ReconcileProgress(
    val path: String,
    val done: Int,
    val total: Int,
    /** Files written or deleted in the working copy so far. */
    val changedHere: Int,
)

/** From how many deletes on, and from what share of the synced files, the user is asked first. */
data class MassDeleteLimits(val minFiles: Int = 10, val minPercent: Int = 25)

/**
 * The limits in force. First guesses, so debug builds can change them from Settings › Developer
 * to find better ones. Not saved.
 */
val massDeleteLimits = MutableStateFlow(MassDeleteLimits())

/** Whether deleting [deletes] of the [synced] files on this device needs the user's word first. */
internal fun isMassDelete(deletes: Int, synced: Int, limits: MassDeleteLimits = massDeleteLimits.value): Boolean =
    deletes >= limits.minFiles && deletes * 100L >= synced * limits.minPercent.toLong()

/** What a pass does about one file. */
internal enum class SyncAction {
    NOTHING, UPLOAD, DOWNLOAD, COMPARE, DELETE_ON_SERVER, DELETE_HERE, FORGET,

    /** Renamed here: the server's file is moved. Never decided per file, but found in a pair of them. */
    MOVE_ON_SERVER,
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
 * Files are handled one after the other, in order. Only the transfer of a download runs ahead, a
 * few at a time ([Pass.Downloads]): it touches nothing but its own temp file.
 *
 * A file missing from the server's listing is deleted here only if the listing is believable, the
 * server confirms that the file is gone, and it isn't part of a mass delete the user hasn't
 * answered.
 *
 * A file is known by its [nameKey] on both sides, while requests and the working copy use each
 * side's own spelling. Case matters: `Inbox.org` and `inbox.org` are two files.
 *
 * A rename here isn't recorded anywhere. It shows as a file that is gone and a new one with the
 * content both sides last agreed on, and is sent as a move. A rename on the server is downloaded.
 *
 * A file that changed on both sides stays as it is here, and the server's version goes into a
 * conflict copy beside it ([ServerSyncScheme]). While the copy is there the file doesn't sync in any direction,
 * deletes included. The copies themselves never sync either.
 *
 * A baseline is recorded only after both sides are known to hold the same content, or after the
 * server's content is safe in a conflict copy. If a pass dies in between, the next one finds equal
 * files with an old baseline and just records them.
 *
 * After a save, [uploadChanges] sends just the changed files without listing the server. It only
 * takes what can't go wrong without a listing, and leaves everything else to a whole pass.
 */
class Reconciler(
    vaultId: String,
    filesDir: File,
    private val backend: RemoteBackend,
    /** The vault over this working copy. Asked for each time: the app rebuilds it, lock included. */
    private val vault: suspend () -> Vault,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
    /**
     * Called for each file written or deleted in the working copy, right after it happened and with
     * no lock held, so an open editor can follow while a long pass goes on.
     */
    private val onChangedHere: suspend (path: String) -> Unit = {},
    /** How many folders a pass lists, or files it downloads, at once. With 1 it waits for each before asking for the next. */
    private val requestsAtOnce: Int = REQUESTS_AT_ONCE,
) {
    private class State(
        val baselines: BaselineStore,
        val hashes: LocalHashes,
        val collisions: CollisionStore,
        val lastSync: LastSync,
    )

    private val copy = WorkingCopy(vaultWorkingCopy(filesDir, vaultId))
    private val state by lazy {
        val dir = vaultSyncState(filesDir, vaultId)
        State(BaselineStore(dir), LocalHashes(dir, copy, now), CollisionStore(dir), LastSync(dir))
    }
    private val writer = RemoteWriter(backend)
    private val passMutex = Mutex()

    /** Files with a change here that hasn't reached the server. Never uses the network. */
    suspend fun pendingChanges(): Map<String, PendingChange> = withContext(io) {
        PerfTrace.asyncSection(PerfTrace.REMOTE_PENDING_CHANGES) {
            pendingChanges(copy.list(), knownBaselines(), state.hashes)
        }
    }

    /** When the last pass that got through to its end did so, or null if none has yet. */
    suspend fun lastSyncedAt(): Long? = withContext(io) { state.lastSync.at }

    /** The mass delete waiting for an answer, as the last pass left it. Never uses the network. */
    suspend fun heldDeletes(): Set<String> = withContext(io) {
        val baselines = knownBaselines()
        baselines.paths.filterTo(sortedSetOf()) { baselines[it]?.deleteHeld == true }
    }

    /**
     * Other clients' conflict copies that are settled here but that the server refused to delete,
     * until [refusedDeletesTold]. Never uses the network.
     */
    suspend fun refusedDeletes(): Set<String> = withContext(io) {
        val baselines = knownBaselines()
        baselines.paths.filterTo(sortedSetOf()) { baselines[it]?.refusal == DeleteRefusal.UNTOLD }
    }

    /** The files the last pass left alone because of their names. Never uses the network. */
    suspend fun collisions(): List<NameCollision> = withContext(io) { state.collisions.current }

    /** The user knows that [paths] have to be deleted on the server. */
    suspend fun refusedDeletesTold(paths: Set<String>) = withContext(io) {
        val baselines = state.baselines
        for (path in paths) {
            val base = baselines[path] ?: continue
            if (base.refusal != null) baselines[path] = base.copy(refusal = DeleteRefusal.TOLD)
        }
        passMutex.withLock { baselines.save() } // A running pass saves too, and may do it first.
    }

    /** Runs one pass. [onProgress] is called before each file, on the pass's own thread. */
    suspend fun reconcile(
        answer: HeldDeletesAnswer? = null,
        onProgress: (ReconcileProgress) -> Unit = {},
    ): ReconcileResult = pass(answer, onProgress) { run() }

    /**
     * Uploads what changed here, asking the server only about those files. Changes made there are
     * not looked for. Turns into a whole pass, as [reconcile] runs it, as soon as anything needs one.
     */
    suspend fun uploadChanges(onProgress: (ReconcileProgress) -> Unit = {}): ReconcileResult =
        pass(answer = null, onProgress) { runUploads() ?: run() }

    private suspend fun pass(
        answer: HeldDeletesAnswer?,
        onProgress: (ReconcileProgress) -> Unit,
        kind: suspend Pass.() -> ReconcileResult,
    ): ReconcileResult = passMutex.withLock {
        withContext(io) {
            PerfTrace.asyncSection(PerfTrace.REMOTE_PASS) {
                backend.onPassStart()
                Pass(knownBaselines(), state.hashes, answer, onProgress).kind()
            }
        }
    }

    /**
     * The baselines, unless the working copy itself is gone. Then every baseline would read as
     * "deleted here" and empty the server, so start over as a first sync instead.
     */
    private fun knownBaselines(): BaselineStore =
        state.baselines.also { if (!copy.exists()) it.clear() }

    private inner class Pass(
        private val baselines: BaselineStore,
        private val hashes: LocalHashes,
        private val answer: HeldDeletesAnswer?,
        private val onProgress: (ReconcileProgress) -> Unit,
    ) {
        private val changedHere = sortedSetOf<String>()
        private val changedOnServer = sortedSetOf<String>()
        private val conflicts = sortedSetOf<String>()
        private val changedDuringWrite = sortedSetOf<String>()
        private val heldDeletes = sortedSetOf<String>()
        private var collisions = emptyList<NameCollision>()
        private val failed = sortedMapOf<String, IOException>()

        /** The working copy's files as last listed in this pass. */
        private var listing: Set<String>? = null

        suspend fun run(): ReconcileResult {
            var error: IOException? = null
            var gotThrough = false
            copy.clearTemps()
            try {
                val steps = PerfTrace.asyncSection(PerfTrace.REMOTE_PLAN) { plan() }
                try {
                    PerfTrace.asyncSection(PerfTrace.REMOTE_STEPS) {
                        // Leaving the scope early cancels the downloads still running, and waits for them.
                        coroutineScope { runAll(steps, Downloads(this, steps)) }
                    }
                } finally {
                    copy.clearTemps() // Of downloads whose turn never came.
                }
                gotThrough = true
            } catch (e: IOException) {
                error = e
            } finally {
                try {
                    baselines.save()
                    hashes.save(copy.list().also { listing = it })
                    if (gotThrough) state.lastSync.save(now())
                } catch (e: IOException) {
                    if (error == null) error = e
                }
            }
            return result(error)
        }

        private suspend fun runAll(steps: List<Step>, downloads: Downloads) {
            var sinceSave = 0
            for ((done, step) in steps.withIndex()) {
                currentCoroutineContext().ensureActive()
                onProgress(ReconcileProgress(step.path, done, steps.size, changedHere.size))
                downloads.startMore()
                try {
                    step.run(downloads)
                } catch (e: RemoteFileException) {
                    failed[step.path] = e
                } catch (e: LocalFileException) {
                    failed[step.path] = e
                }
                // Each save writes all baselines, so the more there are, the fewer saves.
                if (++sinceSave >= maxOf(SAVE_EVERY, baselines.size / SAVE_SHARE)) {
                    baselines.save()
                    sinceSave = 0
                }
            }
        }

        private fun result(error: IOException?) = ReconcileResult(
            changedHere, changedOnServer, conflicts, changedDuringWrite, heldDeletes, collisions, failed, error,
            // A copy raised after the listing is in changedHere; one resolved since, the index checks.
            ownCopies = listing?.let { (it + changedHere).filterTo(sortedSetOf(), ::isOwnCopy) },
        )

        /**
         * Uploads the pending changes without a listing. Null when a whole pass has to take over,
         * which can be after some files went up; those are recorded and no longer pending then.
         */
        suspend fun runUploads(): ReconcileResult? {
            // Before the first whole pass, any file here may be on the server too.
            if (state.lastSync.at == null || !copy.exists()) return null
            var error: IOException? = null
            var isDone = false
            var listed = emptySet<String>()
            try {
                listed = copy.list()
                listing = listed
                val uploads = planUploads(listed)
                isDone = uploads != null && sendAll(uploads)
            } catch (e: IOException) {
                error = e
            } finally {
                try {
                    baselines.save()
                    if (listed.isNotEmpty()) hashes.save(listed)
                } catch (e: IOException) {
                    if (error == null) error = e
                }
            }
            if (isDone || error != null) return result(error)
            // The whole pass looks at all of it again.
            conflicts.clear()
            failed.clear()
            return null
        }

        /**
         * The files to upload, or null if that can't be told without a listing: a file is gone here
         * (a delete, or half of a rename), or the server's spelling of a new file's path isn't known.
         */
        private fun planUploads(listed: Set<String>): List<Upload>? {
            val pending = pendingChanges(listed, baselines, hashes)
            if (PendingChange.DELETED in pending.values) return null
            val colliding = (state.collisions.current + FilesByName(listed.filterNot(::isOwnCopy)) { it }.collisions(onServer = false))
                .mapTo(HashSet()) { it.key }
            val unresolved = conflictedKeys(listed)
            val known = baselines.paths.mapNotNull { baselines[it]?.serverPath }
            val foldersThere = FolderNames(known.map(::parentOf))
            return pending.mapNotNull { (path, _) ->
                val key = nameKey(path)
                if (key in colliding) return null
                if (key in unresolved) {
                    conflicts += path // Waits for the user, in a whole pass too.
                    return@mapNotNull null
                }
                val base = baselines[key]
                val serverPath = base?.serverPath
                    ?: foldersThere.placeInKnown(key)?.takeIf { hasOneSpelling(key.substringAfterLast('/')) }
                    ?: return null
                Upload(key, path, serverPath, base?.revision)
            }
        }

        /** False when a whole pass has to take over: the server isn't as the baselines say. */
        private suspend fun sendAll(uploads: List<Upload>): Boolean {
            // A new file in an emptied or wrong folder would make it look like a believable listing
            // in which everything else was deleted. An edited file needs no such check: it must be
            // there at its baseline's revision.
            if (uploads.any { it.expected == null } && !hasKnownFile(uploads)) return false
            for ((done, upload) in uploads.withIndex()) {
                currentCoroutineContext().ensureActive()
                onProgress(ReconcileProgress(upload.path, done, uploads.size, changedHere = 0))
                try {
                    when (val outcome = send(upload.path, upload.serverPath, upload.expected)) {
                        null -> return false // Gone since planning: a delete.
                        is RemoteWriter.Outcome.Done -> {
                            baselines[upload.key] = Baseline(outcome.hash, outcome.revision, upload.serverPath)
                            changedOnServer += upload.path
                        }
                        is RemoteWriter.Outcome.ServerMoved -> return false
                        // The old baseline stays, so a later pass sees both sides changed and keeps both.
                        is RemoteWriter.Outcome.ChangedAfterWrite -> changedDuringWrite += upload.path
                    }
                } catch (e: RemoteFileException) {
                    failed[upload.path] = e
                } catch (e: LocalFileException) {
                    failed[upload.path] = e
                }
            }
            return true
        }

        /** Whether a file both sides agreed on, other than [uploads], is still on the server. */
        private suspend fun hasKnownFile(uploads: List<Upload>): Boolean {
            val sending = uploads.mapTo(HashSet()) { it.key }
            val known = baselines.paths.firstOrNull { it !in sending && baselines[it]?.deleteHeld == false }
                ?: return false
            return backend.stat(baselines[known]!!.serverPath)?.isDir == false
        }

        /** Sends the file at [path] as it is now. Null when it is gone. */
        private suspend fun send(path: String, serverPath: String, expected: String?): RemoteWriter.Outcome? {
            val size = copy.stat(path)?.size ?: return null
            val body = UploadBody(size) {
                try {
                    copy.open(path)
                } catch (_: IOException) {
                    throw LocalFileException("Couldn't read $path")
                }
            }
            return PerfTrace.asyncSection(PerfTrace.REMOTE_UPLOAD) { writer.upload(serverPath, expected, body) }
        }

        /** The files in [listed] that have a conflict copy beside them. */
        private fun conflictedKeys(listed: Set<String>): Set<String> = listed.mapNotNullTo(HashSet()) { copy ->
            ServerSyncScheme.parse(copy)?.baseName?.let(::nameKey)
        }

        private suspend fun plan(): List<Step> {
            val server = PerfTrace.asyncSection(PerfTrace.REMOTE_LIST_SERVER) { listServer(backend, requestsAtOnce) }
            val remote = FilesByName(server.files.filterNot { isOwnCopy(it.path) }) { it.path }
            val listed = copy.list()
            val here = FilesByName(listed.filterNot(::isOwnCopy)) { it }
            if (server.files.isEmpty() && baselines.paths.any { it in here.keys }) {
                throw SuspectListingException("The server folder is empty, but it had files before")
            }
            collisions = remote.collisions(onServer = true) + here.collisions(onServer = false)
            state.collisions.save(collisions)
            val colliding = collisions.mapTo(HashSet()) { it.key }

            val unresolved = conflictedKeys(listed)
            unresolved.mapTo(conflicts) { here[it] ?: it }

            val foldersHere = FolderNames(listed.map(::parentOf))
            val foldersThere = FolderNames(server.folders)
            val steps = (here.keys + remote.keys + baselines.paths).toSortedSet().mapNotNull { key ->
                currentCoroutineContext().ensureActive()
                if (key in colliding) return@mapNotNull null
                val base = baselines[key]
                if (key in unresolved) {
                    // Gone on the server too: whatever the user picks is then a new file, not one
                    // that the server's delete would take away again.
                    if (key !in remote.keys && base != null && isGone(base.serverPath, base)) baselines.remove(key)
                    return@mapNotNull null
                }
                val path = here[key]
                val local = path?.let(hashes::hashOf)
                val entry = remote[key]
                val action = decide(base, local, entry?.revision)
                if (action == SyncAction.NOTHING) return@mapNotNull null
                Step(
                    key, path ?: foldersHere.place(key), entry?.path ?: base?.serverPath ?: foldersThere.place(key),
                    action, base, local, entry,
                )
            }
            val synced = here.keys.count { baselines[it] != null }
            return inOrder(settleDeletes(pairRenames(steps), synced), here.keys)
        }

        /**
         * Turns a file gone here and a new one with the same content into one move. Only if there
         * is no doubt which became which; otherwise the new files are uploaded and the old deleted.
         */
        private fun pairRenames(steps: List<Step>): List<Step> {
            val gone = steps.filter { it.action == SyncAction.DELETE_ON_SERVER }.groupBy { it.base?.hash }
            if (gone.isEmpty()) return steps
            val new = steps.filter { it.action == SyncAction.UPLOAD && it.base == null }.groupBy { it.local }
            val oldOf = HashMap<Step, Step>()
            for ((hash, olds) in gone) {
                val old = olds.singleOrNull() ?: continue
                val renamed = new[hash]?.singleOrNull() ?: continue
                oldOf[renamed] = old
            }
            val moved = oldOf.values.toSet()
            return steps.mapNotNull { step ->
                val old = oldOf[step]
                when {
                    step in moved -> null
                    old != null -> step.copy(action = SyncAction.MOVE_ON_SERVER, from = old)
                    else -> step
                }
            }
        }

        /**
         * Deletes on the server come last, so that a renamed file is there under its new name first.
         * Except next to a file whose name differs only in case: to some servers the two are one
         * file, and deleting the old name later would take the new one with it.
         */
        private fun inOrder(steps: List<Step>, here: Set<String>): List<Step> {
            if (steps.none { it.action == SyncAction.DELETE_ON_SERVER }) return steps
            val names = here.mapTo(HashSet()) { it.lowercase() }
            return steps.sortedBy {
                when {
                    it.action != SyncAction.DELETE_ON_SERVER -> 1
                    it.key.lowercase() in names -> 0
                    else -> 2
                }
            }
        }

        /**
         * Applies the user's answer to the deletes in [steps], then takes out those that still need
         * one. Held files are remembered: otherwise a new note or two could bring the same deletes
         * under the limit, and the next pass would carry them out unasked. While any are held,
         * further deletes join them, so the user gets one question about all of them.
         */
        private fun settleDeletes(steps: List<Step>, synced: Int): List<Step> {
            val deletes = steps.filter { it.action == SyncAction.DELETE_HERE }
            val (answered, open) = deletes.partition { answer != null && it.key in answer.paths }
            val restored = answered.takeIf { answer?.choice == HeldDeletesAnswer.Choice.RESTORE_TO_SERVER }.orEmpty()

            if (isMassDelete(open.size, synced) || open.any { it.base?.deleteHeld == true }) {
                open.mapTo(heldDeletes) { it.key }
            }
            for (key in baselines.paths) {
                val base = baselines[key] ?: continue
                baselines[key] = base.copy(deleteHeld = key in heldDeletes)
            }
            // With no baseline a file is new here, so it goes up even if this pass dies first.
            for (step in restored) baselines.remove(step.key)
            baselines.save()

            val restoredKeys = restored.mapTo(HashSet()) { it.key }
            return steps.mapNotNull { step ->
                when (step.key) {
                    in heldDeletes -> null
                    in restoredKeys -> step.copy(action = SyncAction.UPLOAD, base = null)
                    else -> step
                }
            }
        }

        /**
         * Whether the file missing from the listing at [serverPath] is really gone. The listing
         * alone is no proof, so this asks for the very file. False when it is there again, changed
         * since [base]; the next pass sees that.
         */
        private suspend fun isGone(serverPath: String, base: Baseline?): Boolean {
            val there = backend.stat(serverPath)
            if (there == null || there.isDir) return true
            if (there.revision == base?.revision) {
                throw SuspectListingException("The server's listing left out $serverPath")
            }
            return false
        }

        /** Downloads [entry] to [temp] and returns its hash. Safe to run beside the rest of the pass. */
        private suspend fun download(entry: RemoteEntry, temp: File): String {
            val hash = PerfTrace.asyncSection(PerfTrace.REMOTE_DOWNLOAD) {
                backend.get(entry.path) { stream -> temp.writeSynced { stream.sha256(it) } }
            }
            // Not every connection shows that it was cut short.
            if (temp.length() != entry.size) {
                throw RemoteFileException("Got ${temp.length()} of ${entry.size} bytes: ${entry.path}")
            }
            return hash
        }

        /** A file being downloaded to [temp]. A failure is kept in [hash] until the file's turn comes. */
        private inner class Download(val step: Step, val temp: File, val hash: Deferred<Result<String>>)

        /**
         * Runs the downloads of [steps] in [scope], a few ahead of the step being handled. At most
         * [requestsAtOnce] files are on their way or waiting for their turn, and no more than
         * [MAX_BYTES_AHEAD] in all, so that a pass that dies has few bytes to download again.
         */
        private inner class Downloads(private val scope: CoroutineScope, steps: List<Step>) {
            private val waiting = ArrayDeque(steps.filter { it.action == SyncAction.DOWNLOAD })
            private val ahead = ArrayDeque<Download>()

            fun startMore() {
                while (waiting.isNotEmpty() && ahead.size < requestsAtOnce) {
                    val step = waiting.first()
                    val bytes = ahead.sumOf { it.step.remote!!.size } + step.remote!!.size
                    if (ahead.isNotEmpty() && bytes > MAX_BYTES_AHEAD) return
                    waiting.removeFirst()
                    val temp = copy.newTemp()
                    ahead += Download(
                        step, temp,
                        scope.async {
                            try {
                                Result.success(download(step.remote, temp))
                            } catch (e: IOException) {
                                Result.failure(e)
                            }
                        },
                    )
                }
            }

            /** The download of [step], the first one not taken yet. */
            fun take(step: Step): Download = ahead.removeFirst().also { check(it.step === step) }
        }

        private inner class Step(
            /** What the baseline is stored under. */
            val key: String,
            /** The file here, spelled as it is here, or as it will be if it isn't there yet. */
            val path: String,
            /** The same for the server. */
            val serverPath: String,
            val action: SyncAction,
            val base: Baseline?,
            /** Hash of the file here when the pass was planned. */
            val local: String?,
            val remote: RemoteEntry?,
            /** For a move: the file this one was before. */
            val from: Step? = null,
        ) {
            fun copy(action: SyncAction, base: Baseline? = this.base, from: Step? = this.from) =
                Step(key, path, serverPath, action, base, local, remote, from)

            suspend fun run(downloads: Downloads) {
                when (action) {
                    SyncAction.NOTHING -> Unit
                    // Forgetting a file the listing only left out would bring it back here.
                    SyncAction.FORGET -> if (isGone(serverPath, base)) baselines.remove(key)
                    SyncAction.UPLOAD -> upload(expected = remote?.revision)
                    SyncAction.DOWNLOAD -> {
                        val download = downloads.take(this)
                        settle(remote!!, download.temp) { download.hash.await().getOrThrow() }
                    }
                    SyncAction.COMPARE -> fetch(remote!!)
                    SyncAction.DELETE_ON_SERVER -> deleteOnServer(remote!!.revision)
                    SyncAction.DELETE_HERE -> deleteHere()
                    SyncAction.MOVE_ON_SERVER -> moveOnServer(from!!)
                }
            }

            /**
             * Moves the server's file [from] here. Needs no look at the working copy: whatever was
             * edited or renamed again since planning still differs from the baselines this leaves.
             */
            private suspend fun moveOnServer(from: Step) {
                val expected = from.remote!!.revision
                val hash = local!!
                val outcome = try {
                    writer.move(from.serverPath, serverPath, expected, hash)
                } catch (_: RemoteFileException) {
                    null // Refused; if the file itself is the reason, the upload will say so.
                }
                when (outcome) {
                    is RemoteWriter.Outcome.Done -> {
                        baselines.remove(from.key)
                        agree(outcome.hash, outcome.revision)
                        changedOnServer += setOf(from.path, path)
                    }
                    is RemoteWriter.Outcome.ChangedAfterWrite -> {
                        changedDuringWrite += path
                        baselines.remove(from.key)
                        // An edit made there just before or after the move. It has the new name now,
                        // and nothing changed here, so the next pass downloads it.
                        if (outcome.now != null) agree(hash, expected)
                    }
                    is RemoteWriter.Outcome.ServerMoved, null -> {
                        // To a server that ignores case, both names may be this one file.
                        val sameFile = from.key.equals(key, ignoreCase = true)
                        if (sameFile) from.deleteOnServer(expected)
                        upload(expected = null)
                        if (!sameFile && baselines[key] != null) from.deleteOnServer(expected)
                    }
                }
            }

            private suspend fun upload(expected: String?, isRetry: Boolean = false) {
                when (val outcome = send(path, serverPath, expected)) {
                    null -> Unit // Gone since planning: the next pass sees a delete.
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

            private suspend fun fetch(entry: RemoteEntry, isRetry: Boolean = false) {
                val temp = copy.newTemp()
                settle(entry, temp, isRetry) { download(entry, temp) }
            }

            /**
             * Decides on the content of [entry], once [arrived] says that it is in [temp] and gives
             * its hash. It can show that the server's new revision isn't a change after all, or
             * that both sides made the same change.
             */
            private suspend fun settle(
                entry: RemoteEntry,
                temp: File,
                isRetry: Boolean = false,
                arrived: suspend () -> String,
            ) {
                try {
                    val hash = arrived()
                    when {
                        hash == local -> agree(hash, entry.revision)
                        // Only the revision moved, so what happened here is the only change.
                        hash == base?.hash -> when {
                            isRetry -> Unit // Still moving; the next pass takes it from the start.
                            local == null -> deleteOnServer(entry.revision, isRetry = true)
                            else -> upload(entry.revision, isRetry = true)
                        }
                        local == null || local == base?.hash -> install(temp, hash, entry.revision)
                        else -> raiseConflict(entry, temp, hash)
                    }
                } finally {
                    temp.delete()
                }
            }

            /**
             * Keeps the server's version, in [temp], beside the file, dated as on the server. From
             * here on the baseline is that version, so the user's choice goes up as an edit of
             * exactly that one.
             */
            private suspend fun raiseConflict(entry: RemoteEntry, temp: File, hash: String) {
                conflicts += path
                val time = LocalDateTime.ofInstant(Instant.ofEpochMilli(now()), ZoneId.systemDefault())
                val copyPath = ServerSyncScheme.copyName(path, time)
                // A name the copy can't be recognized by would make it a file of the user's.
                if (ServerSyncScheme.parse(copyPath)?.baseName != path) throw LocalFileException("Can't keep both versions of $path")
                val kept = vault().withWriteLock {
                    val unchanged = hashes.hashOf(path) == local
                    if (unchanged) {
                        copy.install(temp, copyPath)
                        copy.setModified(copyPath, httpDate(entry.modified) ?: 0)
                    }
                    unchanged
                }
                if (!kept) return // Saved here meanwhile; the next pass compares again.
                agree(hash, entry.revision)
                changedHere += copyPath
                onChangedHere(copyPath)
            }

            private suspend fun install(temp: File, hash: String, revision: String) {
                val installed = vault().withWriteLock {
                    val unchanged = hashes.hashOf(path) == local
                    if (unchanged) copy.install(temp, path)?.let { hashes.remember(it, hash) }
                    unchanged
                }
                if (!installed) return // Saved here meanwhile; the next pass compares the two.
                agree(hash, revision)
                changedHere += path
                onChangedHere(path)
            }

            private suspend fun deleteOnServer(expected: String, isRetry: Boolean = false) {
                if (copy.stat(path) != null) return // Created again since planning.
                val outcome = try {
                    writer.delete(serverPath, expected)
                } catch (e: RemoteFileException) {
                    val source = RemoteConflicts.source(path)
                    val base = baselines[key]
                    if (source != null && source != ConflictSource.SERVER_SYNC && base != null) {
                        baselines[key] = base.copy(refusal = base.refusal ?: DeleteRefusal.UNTOLD)
                    }
                    throw e
                }
                when (outcome) {
                    is RemoteWriter.Outcome.Done -> {
                        baselines.remove(key)
                        changedOnServer += path
                    }
                    // Edited there after the listing: the edit wins and comes back here.
                    is RemoteWriter.Outcome.ServerMoved -> when {
                        outcome.now == null -> baselines.remove(key)
                        !isRetry -> fetch(outcome.now, isRetry = true)
                    }
                    is RemoteWriter.Outcome.ChangedAfterWrite -> {
                        changedDuringWrite += path
                        // What is there now was never seen here, so the next pass downloads it.
                        baselines.remove(key)
                    }
                }
            }

            private suspend fun deleteHere() {
                if (!isGone(serverPath, base)) return
                val deleted = vault().withWriteLock {
                    val unchanged = hashes.hashOf(path) == local
                    if (unchanged) copy.delete(path)
                    unchanged
                }
                if (!deleted) return // Edited here meanwhile; the next pass uploads it.
                baselines.remove(key)
                changedHere += path
                onChangedHere(path)
            }

            /** Records that the server holds the content [hash] at [revision], and that it is kept here. */
            private fun agree(hash: String, revision: String) {
                baselines[key] = Baseline(hash, revision, serverPath)
            }
        }
    }

    /** One file for [uploadChanges] to send. [expected] is the server's revision of it, null for a new file. */
    private class Upload(val key: String, val path: String, val serverPath: String, val expected: String?)

    private companion object {
        /**
         * Files between saves of the baselines, and from 500 baselines on the share of them that
         * may be unsaved. A killed first sync has to compare that many again.
         */
        const val SAVE_EVERY = 50
        const val SAVE_SHARE = 10

        /** A larger file is downloaded alone. */
        const val MAX_BYTES_AHEAD = 32L * 1024 * 1024
    }
}

/** An HTTP date such as `Wed, 23 Dec 2026 08:44:48 GMT` in milliseconds, or null if it isn't one. */
private fun httpDate(text: String?): Long? = try {
    text?.let { ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }
} catch (_: DateTimeParseException) {
    null
}

/** One of the conflict copies [Reconciler] makes. They never sync. */
internal fun isOwnCopy(path: String): Boolean = ServerSyncScheme.parse(path) != null

/** Everything on the server outside dot-folders but macOS `._*` files, spelled as it is there. */
internal class ServerListing {
    val files = mutableListOf<RemoteEntry>()
    val folders = mutableListOf<String>()
}

/** Enough to hide most of the round trips, and few enough not to look like abuse to a server. */
private const val REQUESTS_AT_ONCE = 4

/**
 * Lists every folder, up to [atOnce] at a time. The answers are read in the order the folders were
 * found, whichever arrives first, so the listing is the same for any [atOnce]. One folder that can't
 * be listed fails the whole: its files would look deleted.
 */
internal suspend fun listServer(backend: RemoteBackend, atOnce: Int = REQUESTS_AT_ONCE): ServerListing = coroutineScope {
    val listing = ServerListing()
    val waiting = ArrayDeque(listOf(""))
    val asked = ArrayDeque<Pair<String, Deferred<List<RemoteEntry>>>>()
    while (true) {
        while (waiting.isNotEmpty() && asked.size < atOnce) {
            val dir = waiting.removeFirst()
            asked += dir to async { PerfTrace.asyncSection(PerfTrace.REMOTE_LIST_FOLDER) { backend.listFolder(dir) } }
        }
        val (dir, answer) = asked.removeFirstOrNull() ?: break
        for (entry in answer.await()) {
            val leaf = entry.path.substringAfterLast('/')
            if (!isPlainName(leaf) || entry.path != vaultPath(dir, leaf)) {
                throw IOException("The server listed a name outside the folder \"$dir\"")
            }
            when {
                !entry.isDir -> if (!isAppleDouble(leaf)) listing.files += entry
                !isSystemFolder(leaf) -> {
                    listing.folders += entry.path
                    waiting += entry.path
                }
            }
        }
    }
    listing
}

private fun pendingChanges(
    listed: Set<String>, baselines: BaselineStore, hashes: LocalHashes,
): Map<String, PendingChange> {
    val pending = sortedMapOf<String, PendingChange>()
    val gone = baselines.paths.toMutableSet()
    for (path in listed) {
        if (isOwnCopy(path)) continue
        val key = nameKey(path)
        val here = hashes.hashOf(path) ?: continue
        gone -= key
        when (baselines[key]?.hash) {
            here -> Unit
            null -> pending[path] = PendingChange.NEW
            else -> pending[path] = PendingChange.EDITED
        }
    }
    for (key in gone) {
        if (baselines[key]?.refusal == null) pending[key] = PendingChange.DELETED // Else only the user can end it.
    }
    return pending
}

/** What is known of a remote vault without its [RemoteSync], as in a build that can't sync it. */
data class StoredStatus(val pending: Map<String, PendingChange> = emptyMap(), val lastSyncedAt: Long? = null)

internal fun storedStatus(filesDir: File, vaultId: String) = StoredStatus(
    storedPendingChanges(filesDir, vaultId), LastSync(vaultSyncState(filesDir, vaultId)).at,
)

/**
 * [Reconciler.pendingChanges] of a vault that nothing syncs right now: its login is missing, or
 * this build can't sync it. While something does, what is on disk can be behind.
 */
internal fun storedPendingChanges(filesDir: File, vaultId: String): Map<String, PendingChange> {
    val copy = WorkingCopy(vaultWorkingCopy(filesDir, vaultId))
    if (!copy.exists()) return emptyMap()
    val state = vaultSyncState(filesDir, vaultId)
    return pendingChanges(copy.list(), BaselineStore(state), LocalHashes(state, copy, System::currentTimeMillis))
}
