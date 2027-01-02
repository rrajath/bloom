package com.rrajath.grove.sync

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.rrajath.grove.R
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.data.RoomNoteIndex
import com.rrajath.grove.data.SyncLogEntity
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.SyncMode
import com.rrajath.grove.sync.remote.ReconcileResult
import com.rrajath.grove.sync.remote.RemoteSync
import com.rrajath.grove.sync.remote.freeName
import com.rrajath.grove.sync.remote.parentOf
import com.rrajath.grove.vault.FileEntry
import com.rrajath.grove.vault.FileStore
import com.rrajath.grove.vault.RemoteVaultStore
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.vault.VaultBackend
import com.rrajath.grove.vault.vaultPath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

/** Conflict resolution choices (PRD §6.4). */
enum class ConflictResolution { KEEP_CURRENT, KEEP_CONFLICT_COPY, KEEP_BOTH }

/**
 * Choices for a conflict copy whose notebook was deleted here while another
 * device changed it: bring the notebook back with the copy's text, or drop the copy.
 */
enum class OrphanResolution { RESTORE, DISCARD }

/** An orphaned conflict copy: its vault-relative [copyName] and its [text]. */
data class OrphanedConflictCopy(val copyName: String, val text: String)

/** A conflicted file by what tells its versions apart without opening them. [here] is null once it is deleted here. */
data class FileConflict(val here: FileVersion?, val server: FileVersion)

/** [modifiedAt] is null when the server gave no date. */
data class FileVersion(val size: Long, val modifiedAt: Long?)

/**
 * Android-side orchestration around [SyncEngine]: triggers (manual, lifecycle,
 * periodic work, continuous polling), sync log, conflict notification and
 * resolution.
 */
class SyncManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val database: GroveDatabase,
    private val keywords: () -> com.rrajath.grove.org.OrgKeywords = { com.rrajath.grove.org.OrgKeywords.DEFAULT },
    /** Notified right after each notebook is (re)indexed during a sync (see [RoomNoteIndex]). */
    private val onNotebookIndexed: suspend (fileName: String, doc: com.rrajath.grove.org.OrgDocument) -> Unit = { _, _ -> },
    /**
     * Notified after a sync completes, for cheap DB-only catch-up passes. The
     * argument is the pass's [SyncResult], or null when the sync failed or the
     * caller did a targeted single-file reindex (no directory diff, so no
     * removals to reconcile against).
     */
    private val onSyncCompleted: suspend (result: SyncResult?) -> Unit = {},
    /**
     * Runs a vault write under [Vault.withWriteLock], so resolving a conflict
     * can't interleave with an in-app writer on the same file. SyncManager only
     * holds the [FileStore], so the app passes the lock in.
     */
    private val withVaultWriteLock: suspend (block: suspend () -> Unit) -> Unit = { it() },
    /**
     * Runs at the start of every full pass, before the vault is listed. Returning true ends
     * the pass without indexing: the app re-reads `.orgzlyignore` here, and a changed file
     * rebuilds the store, whose [attach] then syncs under the new rules.
     */
    private val beforeSyncPass: suspend (store: FileStore, log: (String) -> Unit) -> Boolean = { _, _ -> false },
    /** The user's sync mode, for the server passes nobody asked for by hand. */
    private val syncMode: suspend () -> SyncMode = { GroveSettings().syncMode },
) : SyncTrigger {
    private val mutex = Mutex()
    private var engine: SyncEngine? = null
    private val attachedStore = MutableStateFlow<FileStore?>(null)
    private val store: FileStore? get() = attachedStore.value

    /** Syncs the vault with its server; null for a local folder. */
    private val remoteSync = MutableStateFlow<RemoteSync?>(null)
    private val remote: RemoteSync? get() = remoteSync.value
    private val isAttached = MutableStateFlow(false)
    private val conflictAlertState = SyncConflictAlertState(context)

    // All full-sync triggers funnel through here so overlapping ones coalesce
    // into a single pass instead of running back to back (PERFORMANCE_AUDIT
    // 2026-08-27 #3). Still takes [mutex] so it can't interleave with
    // [requestReindex] / [clearAndResync].
    private val coalescer = SyncCoalescer(scope) { reason ->
        mutex.withLock { runSyncPass(reason) }
    }

    private val _state = MutableStateFlow<SyncState>(SyncState.Idle)
    override val state: StateFlow<SyncState> = _state

    private val _lastResult = MutableStateFlow<SyncResult?>(null)
    override val lastResult: StateFlow<SyncResult?> = _lastResult

    private val _localChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** The app changed a file of a remote vault, also one whose sync is paused. */
    val localChanges: SharedFlow<Unit> = _localChanges

    private var pollJob: Job? = null
    private var stateJob: Job? = null

    fun attach(store: FileStore?) {
        attachedStore.value = store
        engine = store?.let {
            SyncEngine(it, RoomNoteIndex(database, keywords, onNotebookIndexed)) { System.currentTimeMillis() }
        }
        isAttached.value = store != null
        followState()
        if (store != null) requestSync("folder configured")
    }

    /** The vault is gone from this device: forgets its index too, which nothing would clear otherwise. */
    suspend fun detach() {
        attach(null)
        mutex.withLock {
            database.indexDao().clearAll()
            onSyncCompleted(null)
        }
    }

    /**
     * Another vault, over [store], has taken the place of the one that was attached. Its files may
     * have the same names, so nothing indexed so far is kept. [clear] drops what else was derived
     * from the old notes; no pass runs meanwhile, so it can't drop anything of the new ones.
     */
    suspend fun startOver(store: FileStore, clear: suspend () -> Unit) {
        mutex.withLock {
            attach(store) // Asks for a pass, which has to wait until everything is cleared.
            database.indexDao().clearAll()
            clear()
            onSyncCompleted(null)
        }
    }

    /**
     * Sets what syncs the vault with its server: null for a local folder. The working copy itself
     * is [attach]ed like any other store.
     *
     * Server passes run outside [mutex], in [remote]'s own time. They come back here only to index
     * what they changed ([onServerPassDone]).
     */
    fun attachRemote(remote: RemoteSync?) {
        remoteSync.value = remote
        followState()
        if (remote != null) requestAutomaticServerPass(remote, "server configured") // i18n: sync log, stays English
    }

    /**
     * The sync of the remote vault [vaultId] once it can run, for a job that may have just started
     * the process. Null when it isn't there within [ATTACH_TIMEOUT_MS]: the vault was changed, or
     * its login is missing.
     */
    suspend fun awaitRemote(vaultId: String): RemoteSync? = withTimeoutOrNull(ATTACH_TIMEOUT_MS) {
        combine(remoteSync, isAttached) { remote, attached ->
            remote?.takeIf { attached && it.vaultId == vaultId }
        }.filterNotNull().first()
    }

    /** The retry job's pass. True when it should be tried again. */
    suspend fun retryServerPass(vaultId: String): Boolean {
        if (syncMode() == SyncMode.MANUAL) return false
        val remote = awaitRemote(vaultId) ?: return false
        return remote.syncNow("retry", byRetryJob = true) // i18n: sync log, stays English
    }

    private fun requestAutomaticServerPass(remote: RemoteSync, reason: String) {
        scope.launch { if (syncMode() != SyncMode.MANUAL) remote.request(reason) }
    }

    @Synchronized
    private fun followState() {
        stateJob?.cancel()
        val engine = engine ?: return
        val remote = remote
        stateJob = scope.launch {
            combine(engine.state, remote?.state ?: flowOf(SyncState.Idle), ::shownState).collect { _state.value = it }
        }
    }

    /**
     * After a server pass: logs it, and indexes what it changed. A full pass over the working copy
     * rather than one file at a time, since it also finds deletes, conflict copies and new ignore
     * rules, and writes the index in batches.
     */
    suspend fun onServerPassDone(reason: String, result: ReconcileResult) {
        logBatch(serverPassLog(reason, result))
        // The pass listed the working copy already, so the index needn't walk it for copies.
        engine?.let { e -> result.ownCopies?.let(e::knowOwnCopies) ?: e.forgetOwnCopies() }
        if (result.changedHere.isNotEmpty()) mutex.withLock { runSyncPass("changed on the server") } // i18n: sync log, stays English
    }

    /**
     * The app changed a file of a remote vault. Counts it as pending, and uploads it shortly unless
     * the user syncs by hand. Never waits, so a writer can call this under the vault's write lock.
     */
    fun onLocalChange() {
        _localChanges.tryEmit(Unit)
        val remote = remote ?: return
        remote.recountPending()
        scope.launch { if (syncMode() != SyncMode.MANUAL) remote.requestUpload("changed here") } // i18n: sync log, stays English
    }

    override fun requestSync(reason: String) {
        if (engine == null) return
        coalescer.request(reason)
    }

    override fun requestServerSync(reason: String) {
        requestSync(reason)
        remote?.request(reason)
    }

    /**
     * Runs one full sync pass right now and suspends until it (and its
     * catch-up side effects) are done, instead of merely enqueueing it on
     * [coalescer]. For [SyncWorker.doWork]: WorkManager considers the job done
     * the instant `doWork` returns, and the process becomes eligible to be
     * killed — returning before the debounced pass even started meant the
     * periodic sync could be skipped entirely (PERFORMANCE_AUDIT_2026-09-16 F3).
     */
    suspend fun syncNow(reason: String) {
        if (engine == null) return
        remote?.syncNow(reason)
        mutex.withLock { runSyncPass(reason) }
    }

    /** One full sync pass. Serialized by [coalescer] (and [mutex]); never run concurrently. */
    private suspend fun runSyncPass(reason: String) {
        val engine = engine ?: return
        val store = store ?: return
        val messages = java.util.concurrent.ConcurrentLinkedQueue<String>()
        messages.add("sync started ($reason)")  // i18n: sync log, stays English
        if (beforeSyncPass(store) { messages.add(it) }) {
            messages.add("sync ended early: ignore rules changed")  // i18n: sync log, stays English
            logBatch(messages.toList())
            return
        }
        val result = engine.sync(log = { msg -> messages.add(msg) })
        if (result != null) {
            _lastResult.value = result
            messages.add("sync done: ${result.pulled.size} pulled, ${result.conflicts.size + result.fileConflicts.size} conflicts")  // i18n: sync log, stays English
            notifyConflicts(result)
        }
        logBatch(messages.toList())
        database.syncLogDao().trim()
        onSyncCompleted(result)
    }

    /**
     * Reindex a single file the caller just wrote to the vault, straight into
     * Room, skipping the full SAF directory list + per-file revision diff that
     * [requestSync] runs. For the local single-note save path (the editor, and
     * any other in-app edit that already knows exactly which one file changed):
     * a full [requestSync] there pays O(vault size) to rediscover the one file
     * it was just handed (PERFORMANCE_AUDIT_2026-08-27 #1).
     *
     * Runs under the same [mutex] as [requestSync] so it can't interleave with
     * an in-flight full sync's delete+reinsert of the same rows, and still fires
     * the sync log + [onSyncCompleted] catch-up (overdue reminders, widget
     * refresh) a full pass would. Unlike [GroveApplication.reindexNow] (widget
     * path, deliberately mutex-free so it works before [attach]), this is only
     * safe to call once a store is attached.
     */
    override fun requestReindex(fileName: String, text: String, reason: String) {
        // Non-.org files (an `agenda.org_archive` archive target) stay out of the index, like a full sync.
        if (!fileName.endsWith(".org")) return
        val engine = engine ?: return
        val store = store ?: return
        scope.launch {
            mutex.withLock {
                // A caller's `inbox.org` may be the vault's `Inbox.org` (case-insensitive
                // storage): index it under the real name, never as a second notebook.
                val name = store.canonicalName(fileName)
                val messages = mutableListOf("reindex started ($reason): $name")  // i18n: sync log, stays English
                try {
                    engine.reindexOne(name, text, database.indexDao().conflictFileNameFor(name))
                    messages.add("reindexed $name")  // i18n: sync log, stays English
                } catch (e: Exception) {
                    messages.add("reindex failed for $name: ${e.message}")  // i18n: sync log, stays English
                }
                logBatch(messages)
                database.syncLogDao().trim()
                onSyncCompleted(null)
            }
        }
    }

    /**
     * Wipe the index and rebuild it from scratch (todo-keyword config changed,
     * which affects how every file parses). Clearing under the same mutex as
     * [requestSync] keeps it from racing an in-flight sync's [SyncEngine.sync],
     * which would otherwise see a half-cleared table mid-read.
     */
    override fun clearAndResync(reason: String) {
        val engine = engine ?: return
        scope.launch {
            mutex.withLock {
                database.indexDao().clearAll()
                val messages = java.util.concurrent.ConcurrentLinkedQueue<String>()
                messages.add("sync started ($reason)")  // i18n: sync log, stays English
                val result = engine.sync(log = { msg -> messages.add(msg) })
                if (result != null) {
                    _lastResult.value = result
                    messages.add("sync done: ${result.pulled.size} pulled, ${result.conflicts.size + result.fileConflicts.size} conflicts")  // i18n: sync log, stays English
                    notifyConflicts(result)
                }
                logBatch(messages.toList())
                database.syncLogDao().trim()
                onSyncCompleted(result)
            }
        }
    }

    // --- conflict resolution ---

    override suspend fun conflictTexts(baseName: String): Pair<String, String>? {
        val store = store ?: return null
        if (!isOrgText(baseName)) return null
        val copy = conflictCopyFor(store, baseName) ?: return null
        if (!store.exists(baseName)) return null
        return store.read(baseName) to store.read(copy)
    }

    override suspend fun fileConflict(baseName: String): FileConflict? {
        val store = store ?: return null
        if (isOrgText(baseName)) return null
        val copy = ownCopyFor(store, baseName)?.let { store.statRaw(it) } ?: return null
        return FileConflict(here = store.statRaw(baseName)?.toVersion(), server = copy.toVersion())
    }

    override suspend fun ownCopyName(baseName: String): String? = store?.let { ownCopyFor(it, baseName) }

    private fun FileEntry.toVersion() = FileVersion(size, lastModified.takeIf { it > 0 })

    /** The conflict copy of [baseName]: the index knows a notebook's, the disk that of any other file. */
    private suspend fun conflictCopyFor(store: FileStore, baseName: String): String? =
        database.indexDao().conflictFileNameFor(baseName) ?: ownCopyFor(store, baseName)

    /** The server's version that sync put beside [baseName], in a remote vault. */
    private suspend fun ownCopyFor(store: FileStore, baseName: String): String? {
        if (store !is RemoteVaultStore) return null
        return OwnConflicts.detect(store.listDirRaw(parentOf(baseName)).map { it.name })[baseName]
    }

    /**
     * Applies [resolution] to [baseName]'s pending conflict copy. Returns false
     * (and touches nothing) if there is no store attached or the conflict copy
     * or [baseName] itself has already disappeared by the time this runs (e.g. a
     * background sync or another client cleared it while the picker was open).
     * Callers MUST check this rather than assume the resolution was applied,
     * otherwise a no-op reads to the user as "Keep both" silently doing nothing
     * (indistinguishable from "kept current").
     */
    override suspend fun resolveConflict(baseName: String, resolution: ConflictResolution): Boolean {
        val store = store ?: return false
        val copyName = conflictCopyFor(store, baseName) ?: return false
        var applied = false
        withVaultWriteLock {
            // A server pass can delete the copy after it was looked up.
            if (!store.exists(copyName) || !store.exists(baseName)) return@withVaultWriteLock
            when (resolution) {
                ConflictResolution.KEEP_CURRENT -> Unit
                ConflictResolution.KEEP_CONFLICT_COPY -> takeOver(store, copyName, baseName)

                ConflictResolution.KEEP_BOTH -> if (!isOrgText(baseName)) {
                    // A rename, so the copy is gone and the second file complete at the same moment.
                    applied = store.renameRaw(copyName, serverVersionLeaf(store, baseName))
                    return@withVaultWriteLock
                } else {
                    store.write(
                        baseName,
                        ConflictResolver.keepBoth(
                            mainText = store.read(baseName),
                            conflictText = store.read(copyName),
                        ),
                    )
                }
            }
            store.delete(copyName)
            applied = true
        }
        if (!applied) return false
        log("conflict on $baseName resolved: ${resolution.name.lowercase()}")
        requestSync("conflict resolved")
        return true
    }

    /** What "Keep both" calls the server's version of the attachment [baseName]: `photo (server version).jpg`. */
    private suspend fun serverVersionLeaf(store: FileStore, baseName: String): String {
        val dir = parentOf(baseName)
        val leaf = baseName.substringAfterLast('/')
        val dot = leaf.lastIndexOf('.').takeIf { it > 0 } ?: leaf.length
        val wanted = context.getString(R.string.conflict_server_version_file, leaf.substring(0, dot), leaf.substring(dot))
        return freeName(vaultPath(dir, wanted), store.listDirRaw(dir).map { it.name }).substringAfterLast('/')
    }

    /**
     * The conflict copy on disk for [baseName] when [baseName] itself is gone,
     * else null. Reads the store, not [lastResult], so a copy Syncthing removed
     * or a notebook it brought back since the last pass is seen.
     */
    private suspend fun orphanCopyFor(store: FileStore, baseName: String): String? {
        val names = store.list().map { it.name }
        if (baseName in names || store.exists(baseName)) return null
        return conflictSchemesOf(store).detect(names)[baseName] ?: ownCopyFor(store, baseName)
    }

    override suspend fun orphanedConflict(baseName: String): OrphanedConflictCopy? {
        val store = store ?: return null
        if (store is RemoteVaultStore && !isOrgText(baseName)) return null // [fileConflict] has it.
        val copy = orphanCopyFor(store, baseName) ?: return null
        return OrphanedConflictCopy(copy, store.read(copy))
    }

    /**
     * Restores [baseName] from its orphaned conflict copy, or discards the copy.
     * Returns false (and writes nothing) when there is no store, the copy is gone,
     * or [baseName] exists again: restoring then would overwrite it, and the pair
     * is a regular conflict for [resolveConflict] to handle instead.
     */
    override suspend fun resolveOrphanedConflict(baseName: String, resolution: OrphanResolution): Boolean {
        val store = store ?: return false
        var applied = false
        withVaultWriteLock {
            val copyName = orphanCopyFor(store, baseName) ?: return@withVaultWriteLock
            when (resolution) {
                OrphanResolution.RESTORE -> {
                    // create() refuses an existing file, so a notebook that came
                    // back between the check above and here is never overwritten.
                    if (!store.create(baseName)) return@withVaultWriteLock
                    takeOver(store, copyName, baseName)
                }
                OrphanResolution.DISCARD -> Unit
            }
            store.delete(copyName)
            applied = true
        }
        if (!applied) return false
        log("orphaned conflict on $baseName resolved: ${resolution.name.lowercase()}")  // i18n: sync log, stays English
        requestSync("conflict resolved")
        return true
    }

    /**
     * Gives the existing file [baseName] the content of [copyName]. In a remote vault byte for byte:
     * reading and writing as text can change line endings, and then the server's own version would
     * count as an edit made here and go up again.
     */
    private suspend fun takeOver(store: FileStore, copyName: String, baseName: String) {
        if (store is RemoteVaultStore) {
            store.openInput(copyName).use { from -> store.openOutput(baseName).use { from.copyTo(it) } }
        } else {
            store.write(baseName, store.read(copyName))
        }
    }

    /** Force Load: drop the cached index for this notebook and re-pull from disk. */
    override suspend fun forceReload(fileName: String) {
        database.indexDao().removeNotebook(fileName)
        requestSync("force reload $fileName")
    }

    // --- triggers ---

    fun onAppForeground(mode: SyncMode) {
        if (mode != SyncMode.MANUAL) requestServerSync("app foregrounded") // i18n: sync log, stays English
        if (mode == SyncMode.CONTINUOUS) startPolling()
    }

    fun onAppBackground(mode: SyncMode) {
        stopPolling()
        if (mode != SyncMode.MANUAL) requestServerSync("app backgrounded") // i18n: sync log, stays English
    }

    private fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            attachedStore.collectLatest { store ->
                // Only the app and its sync write a remote vault's working copy, and both index
                // what they change, so a poll could find nothing new there.
                if (store != null && store !is RemoteVaultStore) poll(store)
            }
        }
    }

    /**
     * Fingerprints the vault each tick and only kicks off a sync when a file was added, removed,
     * renamed or changed size/mtime. The listing is one cheap SAF cursor query; this skips the
     * Room diff, the SyncEngine pass and the sync-log writes on the common quiet tick. The first
     * tick just seeds the fingerprint, since [onAppForeground] and [attach] already synced.
     * PERFORMANCE_AUDIT_2026-08-27 #2.
     */
    private suspend fun poll(store: FileStore) {
        var lastFingerprint: Long? = null
        while (true) {
            delay(POLL_INTERVAL_MS)
            val entries = runCatching { store.list() }.getOrNull() ?: continue
            val fingerprint = directoryFingerprint(entries)
            if (lastFingerprint != null && fingerprint != lastFingerprint) {
                requestSync("change poll")
            }
            lastFingerprint = fingerprint
        }
    }

    private fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    fun schedulePeriodic(mode: SyncMode, minutes: Int) {
        val wm = WorkManager.getInstance(context)
        if (mode == SyncMode.PERIODIC) {
            // WorkManager floors periodic intervals at 15 minutes.
            val request = PeriodicWorkRequestBuilder<SyncWorker>(
                minutes.coerceAtLeast(15).toLong(), TimeUnit.MINUTES,
            )
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                .build()
            wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        } else {
            wm.cancelUniqueWork(WORK_NAME)
        }
    }

    // --- log + notification ---

    private fun log(message: String) {
        scope.launch {
            database.syncLogDao().insert(
                SyncLogEntity(timestamp = System.currentTimeMillis(), level = "info", message = message)
            )
        }
    }

    /** Inserts a whole pass's log lines in one transaction (PERFORMANCE_AUDIT_2026-09-16 F4). */
    private suspend fun logBatch(messages: List<String>) {
        if (messages.isEmpty()) return
        val now = System.currentTimeMillis()
        database.syncLogDao().insertAll(
            messages.map { SyncLogEntity(timestamp = now, level = "info", message = it) }
        )
    }

    /**
     * [result] has the full current set of files with an unresolved conflict. Edge-triggered: only the
     * 0 -> 1+ transition posts a notification. While the set stays nonzero
     * (growing, shrinking, or unchanged) nothing is posted or updated, even if
     * the user dismissed it — it stays suppressed for the rest of this
     * conflict episode. Once the set empties, the notification is cancelled
     * and the episode flag clears, so the next new conflict re-notifies.
     * [conflictAlertState] (not the live [NotificationManager] state) is the
     * source of truth for which case applies, so this survives the process
     * dying between sync passes (e.g. periodic WorkManager runs).
     */
    private fun notifyConflicts(result: SyncResult) {
        val names = result.conflicts.keys + result.orphanedConflicts.keys + result.fileConflicts.keys
        val onlyNotebooks = result.fileConflicts.isEmpty()
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (names.isEmpty()) {
            nm.cancel(NOTIFICATION_ID)
            conflictAlertState.setActive(false)
            return
        }
        if (conflictAlertState.isActive()) {
            return
        }
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, context.getString(R.string.sync_conflict_channel), NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val pending = PendingIntent.getActivity(
            context, 0, launch ?: Intent(),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = names.size
        val text = context.resources.getQuantityString(
            if (onlyNotebooks) R.plurals.sync_conflict_notification_text else R.plurals.sync_conflict_notification_files, n, n,
        )
        val details = context.resources.getQuantityString(
            if (onlyNotebooks) R.plurals.sync_conflict_notification_details else R.plurals.sync_conflict_notification_files_details,
            n, n, context.getString(R.string.app_name),
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setContentTitle(context.getString(R.string.sync_conflict_notification_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(details))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        nm.notify(NOTIFICATION_ID, notification)
        conflictAlertState.setActive(true)
    }

    companion object {
        private const val WORK_NAME = "grove-periodic-sync"
        private const val CHANNEL_ID = "sync-conflicts"
        private const val NOTIFICATION_ID = 100
        private const val POLL_INTERVAL_MS = 10_000L
        private const val ATTACH_TIMEOUT_MS = 30_000L
    }
}

/**
 * What the UI shows for a vault with a server: how far the transfers are, then indexing progress,
 * then the server pass while it looks for changes or once it failed, else how the last indexing
 * pass ended.
 */
private fun shownState(index: SyncState, server: SyncState): SyncState = when {
    server is SyncState.Pulling -> server
    index is SyncState.Checking || index is SyncState.Pulling -> index
    server is SyncState.Idle -> index
    else -> server
}

/** Sync log lines of one server pass. Error messages never name the server or the login. */
private fun serverPassLog(reason: String, result: ReconcileResult): List<String> = buildList {
    add("server sync ($reason): ${result.changedHere.size} changed here, ${result.changedOnServer.size} on the server") // i18n: sync log, stays English
    result.conflicts.forEach { add("changed here and on the server: $it") } // i18n: sync log, stays English
    result.changedDuringWrite.forEach { add("changed on the server while uploading: $it") } // i18n: sync log, stays English
    result.collisions.forEach { add("not synced, names differ only in Unicode form: ${it.files.joinToString()}") } // i18n: sync log, stays English
    if (result.heldDeletes.isNotEmpty()) add("${result.heldDeletes.size} deletes on the server wait for an answer") // i18n: sync log, stays English
    result.failed.forEach { (path, e) -> add("not synced: $path: ${e.message}") } // i18n: sync log, stays English
    result.error?.let { add("server sync failed: ${it.message}") } // i18n: sync log, stays English
}

/**
 * A cheap, order-independent hash of a vault directory listing: it changes iff
 * a file is added, removed, renamed, or its size / last-modified time changes.
 * Lets the continuous-mode poll ([SyncManager.startPolling]) skip a full sync
 * pass on ticks where nothing on disk moved (PERFORMANCE_AUDIT_2026-08-27 #2).
 * A hash collision only ever costs one delayed sync (the next real change, or
 * the periodic worker, still catches it), so 64 bits of FNV-1a is plenty.
 */
internal fun directoryFingerprint(entries: List<FileEntry>): Long {
    var hash = -3750763034362895579L // FNV-1a 64-bit offset basis
    for (entry in entries.sortedBy { it.name }) {
        hash = (hash xor entry.name.hashCode().toLong()) * 1099511628211L
        hash = (hash xor entry.lastModified) * 1099511628211L
        hash = (hash xor entry.size) * 1099511628211L
    }
    return hash
}

class SyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? com.rrajath.grove.GroveApplication ?: return Result.failure()
        // This job may have just started the process, before the vault's server is attached.
        app.settingsRepository.current().vault
            ?.takeIf { it.backend is VaultBackend.Remote && !it.isSyncPaused }
            ?.let { app.syncManager.awaitRemote(it.id) }
        app.syncManager.syncNow("periodic work")
        return Result.success()
    }
}
