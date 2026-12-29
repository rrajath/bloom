package com.rrajath.grove.sync.remote

import com.rrajath.grove.sync.SyncCoalescer
import com.rrajath.grove.sync.SyncProblem
import com.rrajath.grove.sync.SyncState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** What the user is told about a vault's server. Never logged. */
data class ServerInfo(val host: String, val isEncrypted: Boolean)

/**
 * Where a remote vault stands between passes. All of it but [failure] is worked out from what is
 * on disk, so it reads the same after the process died.
 */
data class RemoteStatus(
    /** Files with a change here that hasn't reached the server. */
    val pending: Map<String, PendingChange>,
    val lastSyncedAt: Long?,
    /** The mass delete waiting for the user's answer ([RemoteSync.answer]). */
    val heldDeletes: Set<String>,
    /** Settled conflict copies the user must delete on the server, until [RemoteSync.refusedDeletesTold]. */
    val refusedDeletes: Set<String> = emptySet(),
    /** Files that don't sync because of their names. */
    val collisions: List<NameCollision> = emptyList(),
    /** Why the last pass failed: a [SyncState.Problem] or [SyncState.Error]. Kept while the next one runs. */
    val failure: SyncState? = null,
)

/** What has to happen outside the app's own process or screens after a pass. */
interface RemoteSyncFollowUp {
    /**
     * A pass ended. [needsRetry]: it should run again without the user asking. [byRetryJob]: the
     * retry job itself ran it, and reschedules itself.
     */
    suspend fun onPassSettled(sync: RemoteSync, status: RemoteStatus?, needsRetry: Boolean, byRetryJob: Boolean)

    /** [sync] won't run again: the user changed the server or its login, or left it. */
    fun onClosed(sync: RemoteSync)

    object None : RemoteSyncFollowUp {
        override suspend fun onPassSettled(
            sync: RemoteSync, status: RemoteStatus?, needsRetry: Boolean, byRetryJob: Boolean,
        ) = Unit

        override fun onClosed(sync: RemoteSync) = Unit
    }
}

/**
 * Runs the server passes of one remote vault, one at a time, and says how the last one went. It
 * holds no lock of the app's while the network is busy, so saves and reindexing never wait for it.
 *
 * One instance per vault and login. [RemoteSyncs] makes and closes them.
 */
class RemoteSync(
    val vaultId: String,
    parent: CoroutineScope,
    private val reconciler: Reconciler,
    /** Runs after each pass, before [state] leaves [SyncState.Checking]: brings the index up to date. */
    private val onPassDone: suspend (reason: String, result: ReconcileResult) -> Unit,
    val server: ServerInfo = ServerInfo(host = "", isEncrypted = true),
    /** Whether the device has a network at all. Asked only to name a failure, never to skip a pass. */
    private val isOnline: () -> Boolean = { true },
    /** Called now and then during a long pass that changes files here, so they can be opened before it ends. */
    private val onPartlyDone: () -> Unit = {},
    private val followUp: RemoteSyncFollowUp = RemoteSyncFollowUp.None,
) {
    private val job = SupervisorJob(parent.coroutineContext[Job])
    private val scope = CoroutineScope(parent.coroutineContext + job)
    private val passMutex = Mutex()

    private val _state = MutableStateFlow<SyncState>(SyncState.Idle)

    /**
     * [SyncState.Checking] while a pass looks for changes, [SyncState.Pulling] while it handles
     * them, then [SyncState.Idle] or why it failed.
     */
    val state: StateFlow<SyncState> = _state

    private val statusMutex = Mutex()
    private val _status = MutableStateFlow<RemoteStatus?>(null)

    /** Null until it has been read from disk, so nobody shows "all synced" before that is known. */
    val status: StateFlow<RemoteStatus?> = _status

    /** Unique name of this vault's WorkManager job for trying again later. */
    val retryWorkName: String = retryWorkName(vaultId)

    /** Tag of this vault's sync problem notification. Post it with [PROBLEM_NOTIFICATION_ID]. */
    val problemNotificationTag: String = "sync-problem-$vaultId"

    /** Whether the next pass has to be a whole one. Kept beside [passes], which merges requests of both kinds. */
    private val wholePassAsked = AtomicBoolean()
    private val passes = SyncCoalescer(scope) { pass(it, uploadsOnly = !wholePassAsked.getAndSet(false)) }
    private val uploads = SyncCoalescer(scope, debounce = UPLOAD_DELAY) { passes.request(it) }
    private val recounts = SyncCoalescer(scope, debounce = RECOUNT_DELAY) { readStatus() }

    init {
        scope.launch { readStatus() }
    }

    /** Asks for a pass now. Requests made before it starts, or while one runs, share one pass. */
    fun request(reason: String) {
        wholePassAsked.set(true) // First: the pass this request starts must see it.
        passes.request(reason)
    }

    /**
     * Asks for the changes made here to be uploaded shortly, so that a burst of saves goes up
     * together. Doesn't look for changes on the server ([Reconciler.uploadChanges]).
     */
    fun requestUpload(reason: String) = uploads.request(reason)

    /** [RemoteStatus.pending] read afresh, also after [close]. */
    suspend fun pendingNow(): Map<String, PendingChange> = reconciler.pendingChanges()

    /** A file changed here: brings [status] up to date. Doesn't talk to the server. */
    fun recountPending() = recounts.request("")

    /**
     * Runs a pass and waits until it and its indexing are done. True when it should be tried
     * again later; [byRetryJob] callers do that themselves.
     */
    suspend fun syncNow(reason: String, byRetryJob: Boolean = false): Boolean =
        scope.async { pass(reason, byRetryJob = byRetryJob) }.await()

    /**
     * Carries out the user's [answer] about a mass delete in a pass of its own. If that pass can't
     * get through, nothing happened to the files and [RemoteStatus.heldDeletes] shows them again.
     */
    fun answer(answer: HeldDeletesAnswer) {
        _status.update { it?.copy(heldDeletes = it.heldDeletes - answer.paths) }
        scope.launch { pass("deletes answered", answer) } // i18n: sync log, stays English
    }

    /** The user has read that [paths] have to be deleted on the server. */
    fun refusedDeletesTold(paths: Set<String>) {
        _status.update { it?.copy(refusedDeletes = it.refusedDeletes - paths) }
        scope.launch {
            try {
                reconciler.refusedDeletesTold(paths)
            } catch (_: IOException) { // Not stored, so the user is told again after a restart.
            }
        }
    }

    /**
     * Stops a running pass and waits until it has let go of the vault's sync state. After this the
     * instance does nothing.
     */
    suspend fun close() {
        job.cancelAndJoin()
        followUp.onClosed(this)
    }

    private suspend fun pass(
        reason: String,
        answer: HeldDeletesAnswer? = null,
        byRetryJob: Boolean = false,
        uploadsOnly: Boolean = false,
    ): Boolean = passMutex.withLock {
        _state.value = SyncState.Checking
        // Only a whole pass can tell that what failed the last one is over.
        val isWhole = !uploadsOnly || _status.value.let { it == null || it.failure != null }
        var waiting = emptySet<String>()
        val end = try {
            val result = reconcile(answer, isWhole)
            waiting = result.conflicts + result.collisions.flatMap { it.files }
            _state.value = SyncState.Checking
            onPassDone(reason, result)
            result.error?.let(::failureState) ?: SyncState.Idle
        } catch (e: CancellationException) {
            _state.value = SyncState.Idle
            throw e
        } catch (e: Exception) { // A bug here must not take the app down; the notes are safe on disk.
            SyncState.Error(e.message)
        }
        readStatus(passEnd = end)
        _state.value = end
        val status = _status.value
        val needsRetry = needsRetry(end, status?.pending?.keys.orEmpty().without(waiting))
        followUp.onPassSettled(this, status, needsRetry, byRetryJob)
        needsRetry
    }

    /** These files less [others], where the same name may be spelled the server's way. */
    private fun Set<String>.without(others: Set<String>): Set<String> {
        if (others.isEmpty()) return this
        val keys = others.mapTo(HashSet(), ::nameKey)
        return filterNotTo(HashSet()) { nameKey(it) in keys }
    }

    private suspend fun reconcile(answer: HeldDeletesAnswer?, isWhole: Boolean): ReconcileResult = coroutineScope {
        var announced = 0
        var announcing: Job? = null
        try {
            val onProgress: (ReconcileProgress) -> Unit = { progress ->
                _state.value = SyncState.Pulling(progress.path, progress.done, progress.total)
                if (progress.changedHere > announced && announcing?.isActive != true) {
                    announced = progress.changedHere
                    announcing = launch {
                        delay(PARTLY_DONE_INTERVAL)
                        onPartlyDone()
                    }
                }
            }
            if (isWhole) reconciler.reconcile(answer, onProgress) else reconciler.uploadChanges(onProgress)
        } finally {
            announcing?.cancel() // The end of the pass brings the index up to date anyway.
        }
    }

    private fun failureState(e: IOException): SyncState {
        val problem = (e as? RemoteProblemException)?.problem ?: return SyncState.Error(e.message)
        return SyncState.Problem(
            if (problem == SyncProblem.UNREACHABLE && !isOnline()) SyncProblem.OFFLINE else problem,
        )
    }

    /** [passEnd] is null outside a pass, which leaves the last pass's failure standing. */
    private suspend fun readStatus(passEnd: SyncState? = null) = statusMutex.withLock {
        val failure = if (passEnd == null) _status.value?.failure else passEnd.takeIf { it != SyncState.Idle }
        _status.value = try {
            RemoteStatus(
                reconciler.pendingChanges(), reconciler.lastSyncedAt(), reconciler.heldDeletes(),
                reconciler.refusedDeletes(), reconciler.collisions(), failure,
            )
        } catch (_: IOException) { // The working copy can't be read; the next pass reports that.
            _status.value?.copy(failure = failure)
        }
    }

    companion object {
        const val PROBLEM_NOTIFICATION_ID = 101

        fun retryWorkName(vaultId: String) = "remote-sync-$vaultId"

        /**
         * Whether to try again unasked. Not after a rejected sign-in: only a new password helps,
         * and repeating the old one can lock the account. [pending] leaves out conflicts and
         * colliding names, which wait for the user.
         */
        internal fun needsRetry(end: SyncState, pending: Set<String>): Boolean = when (end) {
            SyncState.Problem(SyncProblem.SIGN_IN_REJECTED) -> false
            is SyncState.Problem -> true
            else -> pending.isNotEmpty()
        }

        /** Local changes must start uploading within 5 seconds. */
        private val UPLOAD_DELAY: Duration = 2.seconds
        private val RECOUNT_DELAY: Duration = 300.milliseconds
        private val PARTLY_DONE_INTERVAL: Duration = 5.seconds
    }
}
