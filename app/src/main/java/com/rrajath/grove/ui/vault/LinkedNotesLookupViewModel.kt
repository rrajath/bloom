package com.rrajath.grove.ui.vault

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rrajath.grove.AppDispatchers
import com.rrajath.grove.PerfTrace
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.data.HeadingOutlineCache
import com.rrajath.grove.linkednotes.LinkedNotesFeatures
import com.rrajath.grove.linkednotes.LinkedNotesLookupStore
import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.linkednotes.LookupSection
import com.rrajath.grove.settings.SettingsSource
import com.rrajath.grove.ui.editor.AutoLinkFileSuggestion
import com.rrajath.grove.ui.editor.AutoLinkHeadingSuggestion
import com.rrajath.grove.ui.editor.autoLinkIndex
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the Linked Notes Lookup sheet shows. [Loading] until both the node index and the store's memory are read. */
sealed interface LookupUiState {
    data object Loading : LookupUiState

    data class Ready(val content: LookupContent) : LookupUiState
}

/** Where a picked node opens, resolved by its `:ID:` at tap time (design D6). */
sealed interface LookupTarget {
    /** A file node: the same route as a notebook tap, so "Open small files as one note" applies. */
    data class File(val fileName: String) : LookupTarget

    /** A heading as a note in Read mode ("Open small files as one note" on). */
    data class Note(val ref: NoteRef) : LookupTarget

    /** A heading's file outline narrowed to it ("Open small files as one note" off). */
    data class NarrowedOutline(val fileName: String, val lineIndex: Int) : LookupTarget

    /** The node no longer exists; its Recent entry has been removed. */
    data object NotFound : LookupTarget
}

/**
 * State for the Linked Notes Lookup sheet: the node index split into sections
 * ([buildLookupSections], built on [AppDispatchers.default] once per index snapshot,
 * folder and Dailies location), filtered by the query ([sectionNodes]) with the
 * store's Recent ids and collapsed sections. Reads the vault only; never writes it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LinkedNotesLookupViewModel(
    private val vaultFlow: StateFlow<Vault?>,
    private val database: GroveDatabase,
    private val settings: SettingsSource,
    private val linkedNotesScope: StateFlow<LinkedNotesScope>,
    private val store: LinkedNotesLookupStore,
    private val dispatchers: AppDispatchers,
) : ViewModel() {

    private val query = MutableStateFlow("")
    val queryText: StateFlow<String> = query

    // Bumped by [refresh] so a reopened sheet re-reads the (cached) index snapshot.
    private val refreshTick = MutableStateFlow(0)

    private data class Where(val scope: LinkedNotesScope, val folder: String, val dailiesDir: String?)

    private val where = combine(linkedNotesScope, settings.settings) { scope, s ->
        Where(scope, scope.folder.orEmpty(), s.orgRoamDailiesDirectory?.let(scope::resolve))
    }.distinctUntilChanged()

    private val sections = combine(where, refreshTick) { w, _ -> w }
        .mapLatest { w ->
            val snapshot = database.headingOutlines.snapshot()
            withContext(dispatchers.default) {
                snapshot.derived(SectionsKey(w.scope, w.folder, w.dailiesDir)) {
                    PerfTrace.section(PerfTrace.LINKED_NOTES_LOOKUP_SECTIONS) {
                        buildLookupSections(it.autoLinkIndex(w.scope), w.folder, w.dailiesDir, fileTitles(it))
                    }
                }
            }
        }

    val state: StateFlow<LookupUiState> = combine(sections, store.prefs, query) { s, prefs, q ->
        PerfTrace.section(PerfTrace.LINKED_NOTES_LOOKUP_FILTER) {
            LookupUiState.Ready(sectionNodes(s, prefs.recent, q, prefs.collapsed)) as LookupUiState
        }
    }
        .flowOn(dispatchers.default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LookupUiState.Loading)

    private val _events = MutableSharedFlow<LookupTarget>(extraBufferCapacity = 1)

    /** One event per pick: where to go, or [LookupTarget.NotFound]. */
    val events: SharedFlow<LookupTarget> = _events

    fun setQuery(text: String) {
        query.value = text
    }

    /** Called when the sheet opens: a fresh query, and the latest index snapshot. */
    fun refresh() {
        query.value = ""
        refreshTick.value++
    }

    fun toggleSection(section: LookupSection) {
        viewModelScope.launch {
            val collapsed = section in store.prefs.first().collapsed
            store.setCollapsed(section, !collapsed)
        }
    }

    /** Resolves [row] by id, records it in Recent when found (removes it when not), then emits the target. */
    fun pick(row: LookupRow) {
        viewModelScope.launch { _events.emit(open(row)) }
    }

    /** The open path [pick] runs; exposed so tests exercise exactly what a tap does. */
    suspend fun open(row: LookupRow): LookupTarget {
        val target = resolve(row)
        if (target == LookupTarget.NotFound) store.removeRecent(row.node.id) else store.recordPick(row.node.id)
        return target
    }

    private suspend fun resolve(row: LookupRow): LookupTarget = when (val node = row.node) {
        is AutoLinkFileSuggestion -> resolveFile(node.fileName, node.id)
        is AutoLinkHeadingSuggestion -> resolveHeading(node.fileName, node.id)
    }

    private suspend fun resolveFile(fileName: String, id: String): LookupTarget {
        val vault = vaultFlow.value ?: return LookupTarget.NotFound
        suspend fun exists(file: String) = withContext(dispatchers.io) { vault.revision(file) } != null
        if (exists(fileName)) return LookupTarget.File(fileName)
        // Renamed or moved since the index was built: the index may already know where the id went.
        val moved = database.indexDao().notebookByOrgId(id)?.takeIf { it != fileName && exists(it) }
        return moved?.let { LookupTarget.File(it) } ?: LookupTarget.NotFound
    }

    private suspend fun resolveHeading(fileName: String, id: String): LookupTarget {
        val wholeFile = LinkedNotesFeatures.of(linkedNotesScope.value, settings.current()).openWholeFile
        fun target(file: String, line: Int): LookupTarget =
            if (wholeFile) LookupTarget.Note(NoteRef(file, line, id)) else LookupTarget.NarrowedOutline(file, line)

        val vault = vaultFlow.value ?: return LookupTarget.NotFound
        // The indexed line may have drifted: find the heading by its id in the file as it is now.
        withContext(dispatchers.io) { vault.open(fileName) }?.findById(id)?.let { return target(fileName, it.lineIndex) }
        // Moved to another file since the index was built: ask the index where the id lives now.
        val moved = database.indexDao().noteLocationByOrgId(id)?.fileName?.takeIf { it != fileName }
            ?: return LookupTarget.NotFound
        return withContext(dispatchers.io) { vault.open(moved) }?.findById(id)?.let { target(moved, it.lineIndex) }
            ?: LookupTarget.NotFound
    }

    private data class SectionsKey(val scope: LinkedNotesScope, val folder: String, val dailiesDir: String?)

    private object FileTitlesKey

    private fun fileTitles(snapshot: HeadingOutlineCache.Snapshot): Map<String, String> =
        snapshot.derived(FileTitlesKey) { snap ->
            snap.notebooks.associate { nb ->
                nb.fileName to (nb.title?.takeIf { it.isNotBlank() } ?: nb.fileName.substringAfterLast('/').removeSuffix(".org"))
            }
        }

    companion object {
        val Factory = factory {
            LinkedNotesLookupViewModel(
                it.vault, it.database, it.settingsRepository, it.linkedNotesScopeSource.scope,
                it.linkedNotesLookupStore, it.dispatchers,
            )
        }
    }
}
