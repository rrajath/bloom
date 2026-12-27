package com.rrajath.grove.ui.screens.settings

import com.rrajath.grove.sync.remote.CopyProgress
import com.rrajath.grove.sync.remote.PendingChange
import com.rrajath.grove.sync.remote.UnsyncedChanges
import com.rrajath.grove.sync.remote.VaultMover
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

/** What the user is about to do with a vault on a server. */
enum class ServerChange {
    ADDRESS, ACCOUNT, LOCAL_FOLDER, DISCONNECT;

    /** The notes here make way for others in the same vault, so that all of them can be exported. */
    val replacesNotes: Boolean get() = this == ADDRESS || this == ACCOUNT
}

/** The question asked before [reason]. */
data class PendingPromptState(
    val reason: ServerChange,
    /** How many files have changes that aren't on the server. */
    val changes: Int,
    /** There is something to export. Deletes can't be. */
    val canExport: Boolean = false,
    /** The server answered, so that syncing first can help. */
    val canSync: Boolean = false,
    val isBusy: Boolean = false,
    /** Set while files are exported. */
    val progress: CopyProgress? = null,
    /** How many files were exported, once they were. */
    val exported: Int? = null,
    val failure: Failure? = null,
    /** Asking a second time, before changes are lost. */
    val confirmDiscard: Boolean = false,
) {
    enum class Failure { SYNC, EXPORT, CHANGE }

    /** Going ahead now would lose changes that exist nowhere else. */
    val losesChanges: Boolean get() = changes > 0 && exported == null
}

/**
 * Says what is lost before the user leaves a server or changes to another one, and lets them get
 * it out of the way. Lives in the [scope] of the screen's view model. If the process dies while it
 * asks, nothing has happened.
 */
class PendingChangesPrompt(private val scope: CoroutineScope, private val mover: VaultMover) {
    private val _state = MutableStateFlow<PendingPromptState?>(null)

    /** Null while there is nothing to ask. */
    val state: StateFlow<PendingPromptState?> = _state

    /** What the user was told. */
    private var told = UnsyncedChanges.NONE
    private var proceed: suspend (told: UnsyncedChanges) -> Boolean = { true }
    private var job: Job? = null
    private var probe: Job? = null

    /**
     * Asks about [reason] and then runs [proceed] with the changes the user was told about. If that
     * returns false, there are some the user doesn't know of yet, and the question comes again.
     * Without a question if nothing here would be lost or replaced; a disconnect always asks.
     */
    fun ask(reason: ServerChange, proceed: suspend (told: UnsyncedChanges) -> Boolean) {
        this.proceed = proceed
        run {
            try {
                val files = if (reason.replacesNotes) mover.fileCount() else 0
                told = mover.unsyncedChanges()
                val isNeeded = told.files.isNotEmpty() || files > 0 || reason == ServerChange.DISCONNECT
                if (isNeeded) show(reason, files) else finish(reason)
            } catch (_: IOException) {
                // Nobody knows what is pending. [proceed] checks again before anything is lost.
                told = UnsyncedChanges.NONE
                _state.value = PendingPromptState(reason, changes = 0, failure = PendingPromptState.Failure.CHANGE)
            }
        }
    }

    /**
     * Runs [attempt] on the answer the user gave already, and asks again if it returns false or
     * fails. [proceed] is what a new answer then leads to.
     */
    fun carryOut(
        reason: ServerChange,
        proceed: suspend (told: UnsyncedChanges) -> Boolean,
        attempt: suspend (told: UnsyncedChanges) -> Boolean,
    ) {
        this.proceed = proceed
        run {
            try {
                if (!attempt(told)) refresh(reason)
            } catch (_: IOException) {
                _state.value = PendingPromptState(reason, changes = 0)
                try {
                    refresh(reason)
                } catch (_: IOException) { // Still unknown; the next attempt checks.
                }
                _state.update { it?.copy(failure = PendingPromptState.Failure.CHANGE) }
            }
        }
    }

    private suspend fun refresh(reason: ServerChange) {
        val files = if (reason.replacesNotes) mover.fileCount() else 0
        told = mover.unsyncedChanges()
        show(reason, files)
    }

    private fun show(reason: ServerChange, files: Int) {
        val changes = told.files
        _state.value = PendingPromptState(
            reason, changes.size,
            canExport = if (reason.replacesNotes) files > 0 else changes.values.any { it != PendingChange.DELETED },
        )
        // On its own, because the user may choose something else before a dead server's timeout.
        probe?.cancel()
        if (changes.isNotEmpty()) {
            probe = scope.launch { if (mover.isServerReachable()) _state.update { it?.copy(canSync = true) } }
        }
    }

    fun syncNow() = whileBusy(PendingPromptState.Failure.SYNC) { asked ->
        mover.syncNow()
        refresh(asked.reason)
        if (told.files.isNotEmpty()) _state.update { it?.copy(failure = PendingPromptState.Failure.SYNC) }
    }

    /** Exports what would be lost: every file before a new address or account, else those not synced. */
    fun export(treeUri: String) = whileBusy(PendingPromptState.Failure.EXPORT) { asked ->
        val paths = if (asked.reason.replacesNotes) null else told.files.filterValues { it != PendingChange.DELETED }.keys
        val count = mover.export(paths, treeUri) { progress -> _state.update { it?.copy(progress = progress) } }
        _state.update { it?.copy(exported = count) }
    }

    /** Goes ahead. Asks once more before changes are lost, unless they were exported. */
    fun goAhead() {
        val asked = _state.value ?: return
        if (asked.losesChanges && !asked.confirmDiscard) {
            _state.value = asked.copy(confirmDiscard = true)
            return
        }
        whileBusy(PendingPromptState.Failure.CHANGE) { finish(asked.reason) }
    }

    private suspend fun finish(reason: ServerChange) {
        if (proceed(told)) _state.value = null else refresh(reason)
    }

    /** Also stops an export. Nothing else can be stopped halfway. */
    fun cancel() {
        val asked = _state.value ?: return
        if (asked.isBusy && asked.progress == null) return
        job?.cancel()
        probe?.cancel()
        told = UnsyncedChanges.NONE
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
                _state.update { it?.copy(isBusy = false, progress = null) }
            }
        }
    }

    private fun run(block: suspend () -> Unit) {
        val previous = job
        job = scope.launch {
            previous?.cancelAndJoin() // What it still says on its way out isn't about this question.
            block()
        }
    }
}
