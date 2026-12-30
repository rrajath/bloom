package com.rrajath.grove.ui.vault

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rrajath.grove.settings.SyncMode
import com.rrajath.grove.sync.SyncProblem
import com.rrajath.grove.sync.SyncResult
import com.rrajath.grove.sync.SyncState
import com.rrajath.grove.sync.remote.HeldDeletesAnswer
import com.rrajath.grove.sync.remote.NameCollision
import com.rrajath.grove.sync.remote.PendingChange
import com.rrajath.grove.sync.remote.RemoteSync
import com.rrajath.grove.sync.remote.RemoteSyncs
import com.rrajath.grove.sync.remote.StoredStatus
import com.rrajath.grove.sync.remote.storedStatus
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.GeneralSecurityException

data class PendingFile(val path: String, val change: PendingChange)

/** [done] of [total] files are transferred; [path] is next. */
data class SyncProgress(val done: Int, val total: Int, val path: String)

/** How a vault on a server stands with it. */
data class ServerSyncState(
    val host: String = "",
    val isEncrypted: Boolean = true,
    val pending: ImmutableList<PendingFile> = persistentListOf(),
    val lastSyncedAt: Long? = null,
    /** Files the server deleted that wait for the user's answer. */
    val heldDeletes: ImmutableList<String> = persistentListOf(),
    /** Settled conflict copies the server won't delete; the user has to. */
    val refusedDeletes: ImmutableList<String> = persistentListOf(),
    /** Files that don't sync because their names can't be told apart. */
    val collisions: ImmutableList<NameCollision> = persistentListOf(),
    val isBusy: Boolean = false,
    val progress: SyncProgress? = null,
    val problem: SyncProblem? = null,
    /** Sync failed for a reason with no name of its own. */
    val hasFailed: Boolean = false,
    /** Address and password are gone, so [problem] can't be ended with a new password alone. */
    val isLoginMissing: Boolean = false,
    /** This build can't sync the vault. [pending] and [lastSyncedAt] are all that is known then. */
    val isPaused: Boolean = false,
    /** False in Manual mode, where Bloom must not promise to sync by itself. */
    val isAutomatic: Boolean = true,
    /** Files with a conflict the user has to settle, deleted ones included. */
    val conflicts: ImmutableList<String> = persistentListOf(),
)

enum class SignInResult { DONE, NOT_SAVED }

/** Every file with a conflict: the [notebooks] the index marks, and those only the [lastResult] of a sync names. */
internal fun conflictedFiles(notebooks: Flow<List<String>>, lastResult: Flow<SyncResult?>): Flow<List<String>> =
    combine(notebooks, lastResult) { marked, last ->
        (marked + last?.orphanedConflicts?.keys.orEmpty() + last?.fileConflicts?.keys.orEmpty()).distinct().sorted()
    }

/** The server side of the vault: sync status, the mass-delete question, and signing in again. */
class ServerSyncViewModel(
    private val syncs: RemoteSyncs,
    /** What the sync indicator shows, with indexing included ([com.rrajath.grove.sync.SyncTrigger.state]). */
    shown: StateFlow<SyncState>,
    syncMode: Flow<SyncMode>,
    /** Fires after each change the app makes to the vault ([com.rrajath.grove.sync.SyncManager.localChanges]). */
    private val localChanges: SharedFlow<Unit> = MutableSharedFlow(),
    /** Reads what the disk says of the vault with this ID, for when its sync is paused. */
    private val storedStatus: suspend (vaultId: String) -> StoredStatus = { StoredStatus() },
    conflicts: Flow<List<String>> = flowOf(emptyList()),
    private val requestSync: () -> Unit,
) : ViewModel() {

    /** Null for a local folder, and until the status has been read from disk. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<ServerSyncState?> = combine(
        combine(syncs.current, syncs.pausedVault, ::Pair).flatMapLatest { (sync, pausedVault) ->
            when {
                sync != null -> statusOf(sync)
                pausedVault != null -> pausedStatusOf(pausedVault)
                else -> flowOf(null)
            }
        },
        syncs.loginMissing,
        // Per file, this only ever changes the name; the server's own state has the progress.
        shown.map { Shown(it is SyncState.Checking || it is SyncState.Pulling, it is SyncState.Error) }
            .distinctUntilChanged(),
        syncMode.map { it != SyncMode.MANUAL }.distinctUntilChanged(),
        conflicts.distinctUntilChanged().map { it.toImmutableList() },
    ) { status, loginMissing, shown, automatic, conflicted ->
        when {
            loginMissing -> ServerSyncState(
                problem = SyncProblem.SIGN_IN_REJECTED, isLoginMissing = true, isAutomatic = automatic,
                conflicts = conflicted,
            )
            else -> status?.copy(
                isBusy = status.isBusy || shown.busy,
                hasFailed = status.hasFailed || shown.failed,
                isAutomatic = automatic,
                conflicts = conflicted,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private data class Shown(val busy: Boolean, val failed: Boolean)

    private fun pausedStatusOf(vaultId: String): Flow<ServerSyncState?> = flow {
        var stored = StoredStatus()
        localChanges.onSubscription { emit(Unit) }.conflate().collect {
            stored = try {
                storedStatus(vaultId)
            } catch (_: IOException) {
                stored // Saying that sync is off matters more than the count.
            }
            emit(ServerSyncState(pending = stored.pending.toFiles(), lastSyncedAt = stored.lastSyncedAt, isPaused = true))
        }
    }

    private fun Map<String, PendingChange>.toFiles() =
        map { (path, change) -> PendingFile(path, change) }.toImmutableList()

    private fun statusOf(sync: RemoteSync): Flow<ServerSyncState?> {
        // Converted once per change of status, not once per file of a pass.
        val settled = sync.status.map { status ->
            status?.let {
                ServerSyncState(
                    host = sync.server.host,
                    isEncrypted = sync.server.isEncrypted,
                    pending = it.pending.toFiles(),
                    lastSyncedAt = it.lastSyncedAt,
                    heldDeletes = it.heldDeletes.toImmutableList(),
                    refusedDeletes = it.refusedDeletes.toImmutableList(),
                    collisions = it.collisions.toImmutableList(),
                    problem = (it.failure as? SyncState.Problem)?.problem,
                    hasFailed = it.failure is SyncState.Error,
                )
            }
        }
        return combine(settled, sync.state) { status, now ->
            status?.copy(
                isBusy = now is SyncState.Checking || now is SyncState.Pulling,
                progress = (now as? SyncState.Pulling)?.let { SyncProgress(it.index, it.total, it.fileName) },
            )
        }
    }

    fun syncNow() = requestSync()

    /** Answers for exactly [paths], the files the user was shown. */
    fun answerDeletes(paths: List<String>, choice: HeldDeletesAnswer.Choice) {
        syncs.current.value?.answer(HeldDeletesAnswer(paths.toSet(), choice))
    }

    /** The user has read that [path] has to be deleted on the server. */
    fun refusedDeleteTold(path: String) {
        syncs.current.value?.refusedDeletesTold(setOf(path))
    }

    private val _signInResult = MutableStateFlow<SignInResult?>(null)

    /** Whether the new password was stored. Whether the server takes it, the next pass shows. */
    val signInResult: StateFlow<SignInResult?> = _signInResult

    fun signIn(password: String) {
        _signInResult.value = null
        viewModelScope.launch {
            _signInResult.value = try {
                if (syncs.signIn(password)) SignInResult.DONE else SignInResult.NOT_SAVED
            } catch (_: IOException) {
                SignInResult.NOT_SAVED
            } catch (_: GeneralSecurityException) {
                SignInResult.NOT_SAVED
            }
        }
    }

    companion object {
        val Factory = factory { app ->
            ServerSyncViewModel(
                syncs = app.remoteSyncs,
                shown = app.syncManager.state,
                syncMode = app.settingsRepository.settings.map { it.syncMode },
                localChanges = app.syncManager.localChanges,
                storedStatus = { vaultId ->
                    withContext(app.dispatchers.io) { storedStatus(app.filesDir, vaultId) }
                },
                conflicts = conflictedFiles(
                    app.database.indexDao().conflictedNotebooksFlow(), app.syncManager.lastResult,
                ),
                requestSync = { app.syncManager.requestServerSync("manual") }, // i18n: sync log, stays English
            )
        }
    }
}
