package com.rrajath.grove.sync.remote

import com.rrajath.grove.sync.SyncCoalescer
import com.rrajath.grove.sync.SyncState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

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
) {
    private val job = SupervisorJob(parent.coroutineContext[Job])
    private val scope = CoroutineScope(parent.coroutineContext + job)
    private val passMutex = Mutex()

    private val _state = MutableStateFlow<SyncState>(SyncState.Idle)

    /** [SyncState.Checking] during a pass, then [SyncState.Idle] or why it failed. */
    val state: StateFlow<SyncState> = _state

    /** Unique name of this vault's WorkManager job for trying again later. */
    val retryWorkName: String = "remote-sync-$vaultId"

    /** Tag of this vault's sync problem notification. Post it with [PROBLEM_NOTIFICATION_ID]. */
    val problemNotificationTag: String = "sync-problem-$vaultId"

    private val passes = SyncCoalescer(scope) { pass(it) }
    private val uploads = SyncCoalescer(scope, debounce = UPLOAD_DELAY) { passes.request(it) }

    /** Asks for a pass now. Requests made before it starts, or while one runs, share one pass. */
    fun request(reason: String) = passes.request(reason)

    /** Asks for a pass shortly, so that a burst of saves goes up together. */
    fun requestUpload(reason: String) = uploads.request(reason)

    /** Runs a pass and waits until it and its indexing are done. */
    suspend fun syncNow(reason: String) = scope.launch { pass(reason) }.join()

    /**
     * Stops a running pass and waits until it has let go of the vault's sync state. After this the
     * instance does nothing.
     */
    suspend fun close() = job.cancelAndJoin()

    private suspend fun pass(reason: String) = passMutex.withLock {
        _state.value = SyncState.Checking
        _state.value = try {
            val result = reconciler.reconcile()
            onPassDone(reason, result)
            result.error?.let { SyncState.Error(it.message) } ?: SyncState.Idle
        } catch (e: CancellationException) {
            _state.value = SyncState.Idle
            throw e
        } catch (e: Exception) { // A bug here must not take the app down; the notes are safe on disk.
            SyncState.Error(e.message)
        }
    }

    companion object {
        const val PROBLEM_NOTIFICATION_ID = 101

        /** Local changes must start uploading within 5 seconds. */
        private val UPLOAD_DELAY: Duration = 2.seconds
    }
}
