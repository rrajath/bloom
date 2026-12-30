package com.rrajath.grove.ui.vault

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rrajath.grove.AppDispatchers
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.data.SyncLogEntity
import com.rrajath.grove.sync.ConflictResolution
import com.rrajath.grove.sync.ConflictSource
import com.rrajath.grove.sync.FileConflict
import com.rrajath.grove.sync.OrphanResolution
import com.rrajath.grove.sync.RemoteConflicts
import com.rrajath.grove.sync.SyncTrigger
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed class ConflictUiState {
    data object Loading : ConflictUiState()
    data object NoConflict : ConflictUiState()
    data class Loaded(
        val fileName: String,
        val currentText: String,
        val copyText: String,
        /** [currentText] against [copyText]; empty when they are the same. */
        val diff: ImmutableList<DiffRow>,
        val copyLabel: String,
        /** What made the copy. */
        val source: ConflictSource,
    ) : ConflictUiState()

    /**
     * The note or archive was deleted here while another device changed it: only the
     * other device's version (the conflict copy) is left to restore or discard.
     */
    data class Orphaned(
        val fileName: String,
        val copyText: String,
        val copyLabel: String,
        /** What made the copy. */
        val source: ConflictSource,
    ) : ConflictUiState()

    /** A file whose versions can't be compared line by line, such as an attachment. */
    data class File(val fileName: String, val conflict: FileConflict) : ConflictUiState()

    data object Resolved : ConflictUiState()
}

class ConflictViewModel(
    private val database: GroveDatabase,
    private val sync: SyncTrigger,
    private val dispatchers: AppDispatchers,
) : ViewModel() {

    private val _state = MutableStateFlow<ConflictUiState>(ConflictUiState.Loading)
    val state: StateFlow<ConflictUiState> = _state

    fun load(fileName: String) {
        viewModelScope.launch {
            val copyName = database.indexDao().conflictFileNameFor(fileName) ?: sync.ownCopyName(fileName)
            // Runs every scheme: whatever this vault's own schemes found is among them.
            val copy = copyName?.let(RemoteConflicts::parse)
            val texts = sync.conflictTexts(fileName)
            val file = if (texts == null) sync.fileConflict(fileName) else null
            _state.value = if (texts != null && copy != null) {
                ConflictUiState.Loaded(
                    fileName = fileName,
                    currentText = texts.first,
                    copyText = texts.second,
                    diff = withContext(dispatchers.default) { computeUnifiedDiff(texts.first, texts.second) },
                    copyLabel = copy.label,
                    source = copy.source,
                )
            } else if (file != null) {
                ConflictUiState.File(fileName, file)
            } else {
                val orphan = sync.orphanedConflict(fileName)
                val orphanCopy = orphan?.let { RemoteConflicts.parse(it.copyName) }
                if (orphan != null && orphanCopy != null) {
                    ConflictUiState.Orphaned(
                        fileName = fileName,
                        copyText = orphan.text,
                        copyLabel = orphanCopy.label,
                        source = orphanCopy.source,
                    )
                } else {
                    ConflictUiState.NoConflict
                }
            }
        }
    }

    fun resolve(fileName: String, resolution: ConflictResolution) {
        viewModelScope.launch {
            val applied = sync.resolveConflict(fileName, resolution)
            if (applied) {
                _state.value = ConflictUiState.Resolved
            } else {
                // The conflict copy vanished from under us (e.g. a background sync
                // or another client cleared it while the picker was open):
                // nothing was written. Reload instead of reporting success, so the
                // user sees the real state (no conflict, or a fresh copy to
                // resolve) rather than a silent no-op that looks like "kept
                // current".
                load(fileName)
            }
        }
    }

    /** Restore or discard an orphaned copy; reloads (like [resolve]) when nothing was written. */
    fun resolveOrphan(fileName: String, resolution: OrphanResolution) {
        viewModelScope.launch {
            if (sync.resolveOrphanedConflict(fileName, resolution)) {
                _state.value = ConflictUiState.Resolved
            } else {
                load(fileName)
            }
        }
    }

    companion object {
        val Factory = factory { ConflictViewModel(it.database, it.syncManager, it.dispatchers) }
    }
}

class SyncLogViewModel(database: GroveDatabase) : ViewModel() {
    private val limit = MutableStateFlow(PAGE_SIZE)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val entries: StateFlow<List<SyncLogEntity>> = limit
        .flatMapLatest { database.syncLogDao().recent(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val total: StateFlow<Int> = database.syncLogDao().count()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    fun loadMore() {
        limit.value += PAGE_SIZE
    }

    companion object {
        const val PAGE_SIZE = 50
        val Factory = factory { SyncLogViewModel(it.database) }
    }
}
