package com.rrajath.grove.ui.screens.settings

import com.rrajath.grove.sync.remote.PendingChange
import com.rrajath.grove.sync.remote.VaultMover
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

/** What the user is about to do with a vault on a server. */
enum class ServerChange { ADDRESS, ACCOUNT, DISCONNECT }

/** The question asked before [reason]. */
data class PendingPromptState(
    val reason: ServerChange,
    /** How many files have changes that aren't on the server. 0 only for a disconnect, which is always confirmed. */
    val changes: Int,
    /** Deletes can't be exported. */
    val canExport: Boolean = false,
    /** The server answered, so that syncing first can help. */
    val canSync: Boolean = false,
    val isBusy: Boolean = false,
    /** How many files were exported, once they were. */
    val exported: Int? = null,
    val failure: Failure? = null,
    /** Asking a second time, before changes are lost. */
    val confirmDiscard: Boolean = false,
) {
    enum class Failure { SYNC, EXPORT, CHANGE }
}

/**
 * Says how many changes haven't reached the server before the user leaves it, and lets them get
 * those out of the way. Lives in the [scope] of the screen's view model. If the process dies while
 * it asks, nothing has happened.
 */
class PendingChangesPrompt(private val scope: CoroutineScope, private val mover: VaultMover) {
    private val _state = MutableStateFlow<PendingPromptState?>(null)

    /** Null while there is nothing to ask. */
    val state: StateFlow<PendingPromptState?> = _state

    private var pending: Map<String, PendingChange> = emptyMap()
    private var proceed: suspend (accepted: Set<String>) -> Boolean = { true }
    private var job: Job? = null
    private var probe: Job? = null

    /**
     * Asks about [reason] and then runs [proceed] with the files the user was told about. If that
     * returns false, there are changes the user doesn't know of yet, and the question comes again.
     * With nothing pending, a new address or account goes ahead without a question.
     */
    fun ask(reason: ServerChange, proceed: suspend (accepted: Set<String>) -> Boolean) {
        this.proceed = proceed
        run {
            try {
                show(reason)
            } catch (_: IOException) {
                // Nobody knows what is pending. [proceed] checks again before anything is lost.
                _state.value = PendingPromptState(reason, changes = 0, failure = PendingPromptState.Failure.CHANGE)
            }
        }
    }

    private suspend fun show(reason: ServerChange) {
        pending = mover.pendingChanges()
        if (pending.isEmpty() && reason != ServerChange.DISCONNECT) return finish()
        _state.value = PendingPromptState(
            reason, pending.size, canExport = pending.values.any { it != PendingChange.DELETED },
        )
        // On its own, because the user may choose something else before a dead server's timeout.
        probe?.cancel()
        if (pending.isNotEmpty()) {
            probe = scope.launch { if (mover.isServerReachable()) _state.update { it?.copy(canSync = true) } }
        }
    }

    fun syncNow() = whileBusy(PendingPromptState.Failure.SYNC) { asked ->
        mover.syncNow()
        show(asked.reason)
        if (pending.isNotEmpty()) _state.update { it?.copy(failure = PendingPromptState.Failure.SYNC) }
    }

    fun export(treeUri: String) = whileBusy(PendingPromptState.Failure.EXPORT) {
        val count = mover.export(pending.filterValues { it != PendingChange.DELETED }.keys, treeUri)
        _state.update { it?.copy(exported = count) }
    }

    /**
     * Goes ahead. Asks once more before a disconnect that loses changes, unless they were exported.
     * A new address or account loses none: they go to the new server.
     */
    fun goAhead() {
        val asked = _state.value ?: return
        val isLoss = asked.reason == ServerChange.DISCONNECT && asked.changes > 0 && asked.exported == null
        if (isLoss && !asked.confirmDiscard) {
            _state.value = asked.copy(confirmDiscard = true)
            return
        }
        whileBusy(PendingPromptState.Failure.CHANGE) { finish() }
    }

    private suspend fun finish() {
        val reason = _state.value?.reason
        if (proceed(pending.keys) || reason == null) _state.value = null else show(reason)
    }

    fun cancel() {
        if (_state.value?.isBusy == true) return
        job?.cancel()
        probe?.cancel()
        _state.value = null
    }

    private fun whileBusy(failure: PendingPromptState.Failure, block: suspend (PendingPromptState) -> Unit) {
        val asked = _state.value?.takeIf { !it.isBusy } ?: return
        _state.value = asked.copy(isBusy = true, failure = null)
        run {
            try {
                block(asked)
            } catch (_: IOException) {
                _state.update { it?.copy(failure = failure) }
            } finally {
                _state.update { it?.copy(isBusy = false) }
            }
        }
    }

    private fun run(block: suspend () -> Unit) {
        job?.cancel()
        job = scope.launch { block() }
    }
}
