package com.rrajath.grove.ui.editor

import com.rrajath.grove.R
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.ui.util.UiText
import com.rrajath.grove.ui.vault.RefileNotebook
import com.rrajath.grove.ui.vault.headlineAtLine
import com.rrajath.grove.vault.Vault
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * State for the toolbar's "insert a link" bottom sheet: a notebook drill-down
 * (browse mode) plus a vault-wide live search over [searchIndex].
 */
data class LinkPickerUiState(
    /** Null while the notebook list / search index is still loading. */
    val notebooks: ImmutableList<RefileNotebook>? = null,
    val pickedFile: String? = null,
    val pickedDoc: OrgDocument? = null,
    /** Drill-down trail of headline lineIndexes inside [pickedDoc]; empty = top level. */
    val path: ImmutableList<Int> = persistentListOf(),
    val query: String = "",
    /** Vault-wide flat index for [query] to filter; null while still loading. */
    val searchIndex: ImmutableList<LinkSearchItem>? = null,
)

/**
 * The toolbar's "insert a link" picker, owned by each view model whose editor
 * offers it ([EditorViewModel] and the capture editor's): a drill-down over the
 * vault (browse mode) plus a vault-wide live search. Always starts at the
 * notebook list, never the file being edited: unlike refile/archive there is no
 * "natural" source location to pre-pick here. At a file's top level the picker
 * links to the whole file; drilled into a heading it links to that heading. The
 * screen decides between an id link and a plain one once a target is committed
 * ([resolveLinkPick]).
 */
class LinkPickerController(
    private val scope: CoroutineScope,
    private val vaultFlow: StateFlow<Vault?>,
    private val database: GroveDatabase,
    /** Tells the user a picked file or heading couldn't be opened. */
    private val onFailed: (UiText) -> Unit,
) {
    private val _state = MutableStateFlow<LinkPickerUiState?>(null)

    /** Null while the picker is closed. */
    val state: StateFlow<LinkPickerUiState?> = _state

    fun start() {
        _state.value = LinkPickerUiState()
        scope.launch {
            // File names + counts + heading titles come from the Room index; opening
            // and re-parsing every .org file just to list/search them would be
            // O(files) work on every picker open instead of two indexed queries.
            // Cached across opens until the index changes (HeadingOutlineCache).
            val snapshot = database.headingOutlines.snapshot()
            val sortedNotebooks = snapshot.notebooks.sortedBy { it.fileName }
                .map { RefileNotebook(it.fileName, it.noteCount) }
                .toImmutableList()
            val searchIndex = snapshot.linkSearchIndex()
            _state.update { it?.copy(notebooks = sortedNotebooks, searchIndex = searchIndex) }
        }
    }

    fun queryChange(query: String) {
        _state.update { it?.copy(query = query) }
    }

    fun pickNotebook(fileName: String) {
        scope.launch {
            val doc = vaultFlow.value?.open(fileName) ?: run {
                onFailed(UiText.res(R.string.location_open_failed, fileName.removeSuffix(".org")))
                return@launch
            }
            _state.update {
                it?.copy(pickedFile = fileName, pickedDoc = doc, path = persistentListOf(), query = "")
            }
        }
    }

    fun drillInto(line: Int) {
        _state.update { it?.copy(path = (it.path + line).toImmutableList()) }
    }

    /** Pop one drill level, or return to the notebook list from a file's top level. */
    fun back() {
        _state.update { r ->
            r ?: return@update r
            if (r.path.isNotEmpty()) r.copy(path = r.path.dropLast(1).toImmutableList())
            else r.copy(pickedFile = null, pickedDoc = null)
        }
    }

    fun cancel() {
        _state.value = null
    }

    /**
     * A tap on a live-search result. A file drills into it, same as picking it
     * from the notebook list; a heading with sub-headings drills into it too
     * (jumping straight past whatever level the search skipped); a leaf heading
     * (no sub-headings) comes back ready to confirm right away instead of
     * drilling into an empty "no sub-headings" screen.
     */
    suspend fun selectSearchResult(item: LinkSearchItem): LinkPickerSearchOutcome {
        val vault = vaultFlow.value ?: return LinkPickerSearchOutcome.Failed
        val cur = _state.value
        val doc = cur?.takeIf { it.pickedFile == item.fileName }?.pickedDoc ?: vault.open(item.fileName)
        if (doc == null) {
            onFailed(UiText.res(R.string.location_open_failed, item.fileName.removeSuffix(".org")))
            return LinkPickerSearchOutcome.Failed
        }
        return when (item) {
            is LinkFileHit -> {
                _state.update {
                    it?.copy(pickedFile = item.fileName, pickedDoc = doc, path = persistentListOf(), query = "")
                }
                LinkPickerSearchOutcome.Drilled
            }
            is LinkHeadingHit -> {
                val heading = doc.headlineAtLine(item.lineIndex) ?: run {
                    onFailed(UiText.res(R.string.editor_link_heading_gone))
                    return LinkPickerSearchOutcome.Failed
                }
                if (doc.hasDescendants(heading)) {
                    val ancestry = generateSequence(heading, doc::parent).toList().asReversed()
                        .map { it.lineIndex }
                        .toImmutableList()
                    _state.update {
                        it?.copy(pickedFile = item.fileName, pickedDoc = doc, path = ancestry, query = "")
                    }
                    LinkPickerSearchOutcome.Drilled
                } else {
                    _state.update { it?.copy(pickedFile = item.fileName, pickedDoc = doc, query = "") }
                    LinkPickerSearchOutcome.ReadyToConfirm(doc, item.fileName, heading)
                }
            }
        }
    }
}
