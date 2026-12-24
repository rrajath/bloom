package com.rrajath.grove.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rrajath.grove.sync.remote.CopyProgress
import com.rrajath.grove.sync.remote.CopyQuestions
import com.rrajath.grove.sync.remote.FolderCopyException
import com.rrajath.grove.sync.remote.OnDifferent
import com.rrajath.grove.sync.remote.UnresolvedConflictsException
import com.rrajath.grove.sync.remote.VaultMover
import com.rrajath.grove.ui.vault.factory
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

/** Settings › Sync › Disconnect. */
class DisconnectViewModel(private val mover: VaultMover) : ViewModel() {
    val prompt = PendingChangesPrompt(viewModelScope, mover)

    fun disconnect() = prompt.ask(ServerChange.DISCONNECT, mover::disconnect)

    companion object {
        val Factory = factory { app -> DisconnectViewModel(app.vaultMover) }
    }
}

data class MoveOffState(
    /** Null until it is known. */
    val pending: Int? = null,
    val canSync: Boolean = false,
    val isSyncing: Boolean = false,
    /** Notes whose conflicts must be resolved first. */
    val conflicts: List<String> = emptyList(),
    /** Looking at the folder the user picked. */
    val isComparing: Boolean = false,
    /** What the user has to choose before anything is written; null when there is nothing to ask. */
    val questions: CopyQuestions? = null,
    /** Whether the folder's differing files are replaced. */
    val overwrite: Boolean = false,
    /** Of each case-only pair in [questions], the file that keeps its name. */
    val keepsName: List<String> = emptyList(),
    val progress: CopyProgress? = null,
    val failure: MoveOffFailure? = null,
    val isDone: Boolean = false,
) {
    val isBusy: Boolean get() = isComparing || isSyncing || progress != null
    val canPick: Boolean get() = pending != null && conflicts.isEmpty() && !isBusy
}

/** [path] is the file that couldn't be copied, if it was one. */
data class MoveOffFailure(val path: String?)

/** Settings › Sync › Move to a local folder. */
class MoveOffViewModel(private val mover: VaultMover) : ViewModel() {
    private val _state = MutableStateFlow(MoveOffState())
    val state: StateFlow<MoveOffState> = _state

    private var picked: VaultMover.MoveOff? = null
    private var job: Job? = null

    /** Looks at the vault again: the user may have resolved a conflict on another screen. */
    fun refresh() {
        if (_state.value.isBusy || _state.value.questions != null) return
        job?.cancel()
        job = viewModelScope.launch {
            readVault()
            if (_state.value.pending != 0 && mover.isServerReachable()) _state.update { it.copy(canSync = true) }
        }
    }

    private suspend fun readVault() {
        try {
            val conflicts = mover.conflicts()
            val pending = mover.pendingChanges().size
            _state.update { it.copy(conflicts = conflicts, pending = pending) }
        } catch (_: IOException) {
            _state.update { it.copy(failure = MoveOffFailure(null)) }
        }
    }

    fun syncNow() {
        if (!_state.value.canPick) return
        start {
            _state.update { it.copy(isSyncing = true) }
            mover.syncNow()
            readVault()
        }
    }

    fun pick(treeUri: String) {
        if (_state.value.isBusy) return
        start {
            // The process may have died behind the folder picker, so nothing is known yet.
            if (_state.value.pending == null) readVault()
            if (!_state.value.canPick) return@start
            _state.update { it.copy(isComparing = true) }
            val folder = mover.moveOff(treeUri).also { picked = it }
            val questions = folder.questions()
            if (questions == CopyQuestions()) return@start moveInto(folder)
            _state.update { state ->
                state.copy(questions = questions, overwrite = false, keepsName = questions.casePairs.map { it.first() })
            }
        }
    }

    fun setOverwrite(value: Boolean) = _state.update { it.copy(overwrite = value) }

    /** Lets [path] keep its name, and not the others of its case-only pair. */
    fun setKeepsName(path: String) = _state.update { state ->
        val pair = state.questions?.casePairs?.firstOrNull { path in it } ?: return@update state
        state.copy(keepsName = state.keepsName - pair.toSet() + path)
    }

    /** Moves with the choices made. */
    fun move() {
        val folder = picked ?: return
        if (_state.value.isBusy) return
        start { moveInto(folder) }
    }

    private suspend fun moveInto(folder: VaultMover.MoveOff) {
        val choices = _state.value
        _state.update { it.copy(isComparing = false, progress = CopyProgress("", 0, 0)) }
        folder.move(
            if (choices.overwrite) OnDifferent.OVERWRITE else OnDifferent.KEEP_BOTH, choices.keepsName.toSet(),
        ) { progress -> _state.update { it.copy(progress = progress) } }
        _state.update { it.copy(isDone = true) }
    }

    /** Back from the questions to picking a folder. */
    fun back() {
        job?.cancel()
        _state.update { it.copy(questions = null, failure = null) }
    }

    private fun start(block: suspend () -> Unit) {
        job?.cancel()
        _state.update { it.copy(failure = null) }
        job = viewModelScope.launch {
            try {
                block()
            } catch (e: UnresolvedConflictsException) {
                _state.update { it.copy(conflicts = e.notes, questions = null) }
            } catch (e: FolderCopyException) {
                _state.update { it.copy(failure = MoveOffFailure(e.path)) }
            } catch (_: IOException) {
                _state.update { it.copy(failure = MoveOffFailure(null)) }
            } finally {
                _state.update { it.copy(isSyncing = false, isComparing = false, progress = null) }
            }
        }
    }

    companion object {
        val Factory = factory { app -> MoveOffViewModel(app.vaultMover) }
    }
}
