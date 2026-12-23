package com.rrajath.grove.ui.editor

import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.linkednotes.LinkedNotesFeatures
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.Flow
import com.rrajath.grove.clock.ClockFix
import com.rrajath.grove.clock.ClockId
import com.rrajath.grove.clock.ClockResult
import com.rrajath.grove.clock.ClockService
import com.rrajath.grove.clock.FileWrite
import com.rrajath.grove.org.runningClock
import com.rrajath.grove.ui.clock.ClockAction
import com.rrajath.grove.ui.clock.ClockActions
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rrajath.grove.AppDispatchers
import com.rrajath.grove.R
import com.rrajath.grove.attach.AttachDirChange
import com.rrajath.grove.attach.AttachDirMoves
import com.rrajath.grove.attach.AttachFileContext
import com.rrajath.grove.attach.AttachMoveOutcome
import com.rrajath.grove.attach.AttachOwner
import com.rrajath.grove.attach.AttachmentFollow
import com.rrajath.grove.attach.AttachmentInventory
import com.rrajath.grove.attach.AttachmentLifecycle
import com.rrajath.grove.attach.orgIdsIn
import com.rrajath.grove.attach.FileRewrite
import com.rrajath.grove.attach.FollowAction
import com.rrajath.grove.attach.applyMoveOutcomeText
import com.rrajath.grove.attach.attachOwners
import com.rrajath.grove.attach.fileOwner
import com.rrajath.grove.attach.rewritesFor
import com.rrajath.grove.attach.withAttachedOwner
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.RoamNodeCreator
import com.rrajath.grove.capture.RoamNodeResult
import com.rrajath.grove.capture.TemplateKind
import com.rrajath.grove.capture.TemplatesRepository
import com.rrajath.grove.capture.hasUserDefinedTitle
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.org.OrgHeadline
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.org.OrgMutations
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.org.OrgTimestamp
import com.rrajath.grove.org.findLines
import com.rrajath.grove.org.newOrgId
import com.rrajath.grove.org.nextRepeatOccurrence
import com.rrajath.grove.settings.SettingsSource
import com.rrajath.grove.sync.ConflictResolution
import com.rrajath.grove.sync.ConflictResolver
import com.rrajath.grove.sync.SyncTrigger
import com.rrajath.grove.ui.util.UiText
import com.rrajath.grove.ui.util.markedDoneMessage
import com.rrajath.grove.ui.vault.LinkedReferencesLoader
import com.rrajath.grove.ui.vault.LinkedReferencesResult
import com.rrajath.grove.ui.vault.NoteRef
import com.rrajath.grove.ui.vault.OutlineSnack
import com.rrajath.grove.ui.vault.RefileNotebook
import com.rrajath.grove.ui.vault.factory
import com.rrajath.grove.ui.vault.headlineAtLine
import com.rrajath.grove.ui.vault.headlineFor
import com.rrajath.grove.vault.restoreUnchanged
import com.rrajath.grove.vault.UndoFile
import com.rrajath.grove.vault.AutoArchive
import com.rrajath.grove.vault.StateChangeResult
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.vault.VaultBackend
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Which scoped region of a file an [EditorViewModel] session is editing, if not a
 * headline subtree. [WHOLE_FILE] is the degenerate region covering every line: the
 * buffer is the file, written back verbatim (the whole-file editor behind `Routes.FILE`).
 */
enum class EditRegion { INTRO, PREFACE, FILE_PROPERTIES, HEADING_PROPERTIES, HEADING_LOGBOOK, BLOCK, WHOLE_FILE }

data class EditorUiState(
    val loading: Boolean = true,
    val fileName: String = "",
    val lineIndex: Int = 0,
    /** The whole file's file-level `:ID:` ([OrgDocument.fileId]), captured once at [EditorViewModel.load]
     *  time -- null for a non-roam file, and always null for a scoped [region] (loaded via
     *  [EditorViewModel.loadRegion], which never sets it): selection-triggered roam-node
     *  suggestions only ever apply to the main subtree editor. */
    val fileOrgId: String? = null,
    /** Non-null when this session edits a scoped region (see [EditorViewModel.loadRegion])
     *  rather than a headline's subtree. [lineIndex] anchors the headline for the
     *  HEADING_* regions and is meaningless for INTRO / PREFACE / FILE_PROPERTIES. */
    val region: EditRegion? = null,
    /** The line range the region was loaded from, markers included; the save path
     *  recomputes it from the fresh file and falls back to this. */
    val regionRange: IntRange? = null,
    /**
     * Subtree editor only: the file lines the buffer occupies on disk, as of
     * [loadedRevision]. Set to the subtree at load and to exactly the lines each
     * save wrote, so the next save replaces those lines and nothing else. The
     * subtree can't be re-derived from the file after a save: a top-level heading
     * typed into the buffer becomes a sibling on disk and would survive being
     * deleted from the buffer. Null (or a stale revision) falls back to the
     * subtree at [lineIndex].
     */
    val ownedSpan: IntRange? = null,
    /**
     * The file's text at [ownedSpan] as of [loadedRevision]. Delete finds the
     * subtree by these lines when the file changed since (another writer moved
     * them), and refuses rather than guess when they're gone or ambiguous.
     */
    val ownedLines: List<String>? = null,
    /** The note's subtree text being edited (or the scoped region's raw text, when [region] is set). */
    val buffer: String = "",
    /** Explicit initial cursor offset into [buffer], set only by [EditorViewModel.loadNewWholeFile]'s
     *  `%?`-placeholder seed; every other load path leaves this null and the field falls back to
     *  end-of-buffer on first load. */
    val cursor: Int? = null,
    val loadedRevision: String? = null,
    val keywords: OrgKeywords = OrgKeywords.DEFAULT,
    val dirty: Boolean = false,
    val error: UiText? = null,
    /** File changed on disk since load; offer overwrite (Force Save). */
    val staleFile: Boolean = false,
    /**
     * With [staleFile]: the vault is on a server, so the banner offers Compare instead of
     * Overwrite, which would replace the server's text unseen.
     */
    val comparesStale: Boolean = false,
    /** The texts to choose between, while the user compares them. */
    val compare: StaleCompare? = null,
    /**
     * Incremented on every [EditorViewModel.load] / [EditorViewModel.loadRegion]
     * completion so the editor re-seeds its text field on Reload even when a fast
     * disk read finishes within one frame and `StateFlow` conflates the
     * `loading: false -> true -> false` edge.
     */
    val loadRevision: Long = 0,
    val allTags: ImmutableList<String> = persistentListOf(),
    /**
     * Counts buffer rewrites that did *not* come from the text field: today
     * only the metadata sheet's mutations. The editor screen pushes the buffer
     * into the field when this changes, and never otherwise: inferring
     * "external rewrite" from the buffer text alone made fast typing race the
     * one-frame lag of the field→view-model report, and re-pushing the older
     * buffer swallowed the characters typed in between. Reset to 0 by [load].
     */
    val bufferRevision: Long = 0,
    /** When the buffer was last written to disk (auto-save or explicit Save), for the
     *  top bar's save icon. Tracked here (not per-screen `remember`) so both
     *  [EditorViewModel]'s own idle auto-save and an explicit save update it the same way. */
    val lastSavedAt: LocalDateTime? = null,
) {
    /**
     * 0-based file line of [buffer]'s first line, for the editor's line-number gutter:
     * 0 for the whole file, the region's first line for a scoped region, and the
     * subtree's owned span (falling back to its headline) otherwise.
     */
    val bufferFirstFileLine: Int
        get() = when (region) {
            EditRegion.WHOLE_FILE -> 0
            null -> ownedSpan?.first ?: lineIndex
            else -> regionRange?.takeUnless { it.isEmpty() }?.first ?: 0
        }
}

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

class EditorViewModel(
    private val vaultFlow: StateFlow<Vault?>,
    private val sync: SyncTrigger,
    private val database: GroveDatabase,
    private val settings: SettingsSource,
    private val keywords: StateFlow<OrgKeywords>,
    private val dispatchers: AppDispatchers,
    private val templatesRepository: TemplatesRepository,
    private val attachFollow: AttachmentFollow = AttachmentFollow.None,
    private val attachDirMoves: AttachDirMoves = AttachDirMoves.None,
    private val attachmentLifecycle: () -> AttachmentLifecycle? = { null },
    /** A fresh vault-unique `:ID:` ([com.rrajath.grove.org.OrgIdAllocator] in the app). */
    private val orgIds: suspend () -> String = { newOrgId() },
    /** Clocking in the buffer; null leaves the editor without clock actions. */
    private val clockService: ClockService? = null,
    /**
     * The app's process lifecycle ([androidx.lifecycle.ProcessLifecycleOwner] in
     * the app): its ON_STOP writes a dirty buffer, see [saveOnBackground]. Null
     * leaves only the idle auto-save.
     */
    private val appLifecycle: Lifecycle? = null,
    /** Which files take part in linked notes ([com.rrajath.grove.linkednotes.LinkedNotesScopeSource] in the app). */
    private val linkedNotesScope: Flow<LinkedNotesScope> = flowOf(LinkedNotesScope.Off),
    /** Each file a sync with the server just changed ([com.rrajath.grove.GroveApplication.changedBySync]). */
    private val changedBySync: Flow<String> = emptyFlow(),
) : ViewModel() {

    private val _state = MutableStateFlow(EditorUiState())
    val state: StateFlow<EditorUiState> = _state

    /** Serializes writes so an idle auto-save and an explicit save can't race. */
    private val saveMutex = Mutex()

    /**
     * Attach owners (`:ID:` / `:DIR:`) of [attachBaselineFile] as of the last
     * explicit save (or the load), plus owners an attach just gave an `:ID:`.
     * An explicit save compares the file against it to find attach dirs a
     * `:DIR:` edit moved; idle auto-saves don't, so a half-typed `:DIR:` never
     * moves anything.
     */
    private var attachBaseline: List<AttachOwner> = emptyList()
    private var attachBaselineFile: String? = null

    /**
     * The buffer as of the load or the last explicit save: what Discard puts
     * back when an idle auto-save (or a keyword change) wrote since. Null for a
     * brand-new whole file, which had nothing on disk to go back to.
     */
    private var lastExplicitBuffer: String? = null
    private var autoSavedSinceExplicit = false

    /** True once an explicit save went through in this session. */
    var explicitlySaved = false
        private set

    private val _attachDirNotice = MutableStateFlow<AttachDirNotice?>(null)
    /** Attach dirs an explicit save moved (or orphaned), waiting for the user's OK. */
    val attachDirNotice: StateFlow<AttachDirNotice?> = _attachDirNotice

    private val _snack = MutableStateFlow<OutlineSnack?>(null)
    val snack: StateFlow<OutlineSnack?> = _snack
    private var eventId = 0L

    /** Backlinks/mentions for the Backlinks bar+sheet; refreshed by [loadLinkedReferences]. */
    private val linkedRefs = LinkedReferencesLoader(viewModelScope, database, settings, dispatchers, linkedNotesScope)
    val linkedReferences: StateFlow<LinkedReferencesResult> = linkedRefs.result

    /** See [LinkedReferencesLoader.load] -- same loader as `DocumentViewModel`, own copy of the state. */
    fun loadLinkedReferences(fileName: String, lineIndex: Int, targetId: String?, title: String) =
        linkedRefs.load(fileName, lineIndex, targetId, title)

    /** Empties Backlinks (and cancels a pending load) for a target whose bar can't show. */
    fun clearLinkedReferences() = linkedRefs.clear()

    /** Everything needed to put the buffer back where [changeKeyword]'s auto-archive found it. */
    private data class ArchiveUndo(
        val files: List<UndoFile>,
        val fileName: String,
        val lineIndex: Int,
        val buffer: String,
        val ownedSpan: IntRange?,
        val ownedLines: List<String>?,
    )

    private var archiveUndo: ArchiveUndo? = null

    // Idle auto-save (Settings § Notes → Auto-save notes): waits for a 5s pause
    // after an edit, then saves if the buffer is still dirty. Lives here instead
    // of a per-screen `LaunchedEffect(state.buffer, autoSaveNotes)` so typing
    // doesn't restart a Compose effect on every keystroke (PERFORMANCE_AUDIT
    // 2026-09-16 C3); EditNoteScreen and EditRegionScreen share this ViewModel
    // class, so one collector covers both the subtree and scoped-region editors.
    init {
        viewModelScope.launch {
            state
                .map { it.buffer to it.dirty }
                .distinctUntilChanged()
                .collectLatest { (_, dirty) ->
                    if (!dirty) return@collectLatest
                    delay(5_000)
                    if (settings.settings.first().autoSaveNotes) save(explicit = false)
                }
        }
    }

    // Watched at the process level, not per screen: the buffer outlives Edit mode
    // (the NOTE and FILE routes and Dailies hoist this view model so Read can
    // render it), so no one screen is on top whenever it is dirty.
    private val backgroundObserver = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_STOP) saveOnBackground()
    }

    init {
        appLifecycle?.addObserver(backgroundObserver)
    }

    override fun onCleared() {
        appLifecycle?.removeObserver(backgroundObserver)
    }

    // A clock write elsewhere in this file (another heading's clock closed from
    // here, the notification, the sidebar) would otherwise make the next save
    // ask to reload; when it missed the lines this buffer owns, move onto it.
    init {
        clockService?.let { service ->
            viewModelScope.launch { service.writes.collect { onClockWrites(it) } }
        }
    }

    // Launched per event: the sync pass waits for whoever collects this.
    init {
        viewModelScope.launch {
            changedBySync.collect { name -> if (name == _state.value.fileName) launch { followServer(name) } }
        }
    }

    private fun showSnack(message: UiText, undoable: Boolean = true) {
        val s = OutlineSnack(message, ++eventId, undoable)
        _snack.value = s
        viewModelScope.launch {
            delay(4200)
            if (_snack.value?.id == s.id) _snack.value = null
        }
    }

    /** Reverts the auto-archive move (state change + refile) from the most recent [changeKeyword]. */
    fun undo() {
        val snap = archiveUndo ?: return
        archiveUndo = null
        _snack.value = null
        viewModelScope.launch {
            val vault = vaultFlow.value ?: return@launch
            // Refused when a file changed since the archive: restoring would drop that change.
            val (rewrites, revision) = vault.withWriteLock {
                val rewrites = vault.rewritesFor(snap.files.map { it.fileName to it.before })
                if (!vault.restoreUnchanged(snap.files)) null else rewrites to vault.revision(snap.fileName)
            } ?: return@launch showSnack(UiText.res(R.string.undo_file_changed), undoable = false)
            snap.files.forEach { sync.requestReindex(it.fileName, it.before, "note undo") }
            attachFollow.filesRewritten(rewrites, FollowAction.Undone)
            _state.update {
                it.copy(
                    fileName = snap.fileName,
                    lineIndex = snap.lineIndex,
                    buffer = snap.buffer,
                    ownedSpan = snap.ownedSpan,
                    ownedLines = snap.ownedLines,
                    dirty = false,
                    loadedRevision = revision,
                    bufferRevision = it.bufferRevision + 1,
                )
            }
        }
    }

    fun load(ref: NoteRef) {
        // Republished as loading first so a re-load (the stale-file banner's
        // "Reload") is a visible false→true→false transition: that edge is what
        // makes the editor screen re-seed its text field from the fresh buffer.
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val vault = vaultFlow.value ?: run {
                _state.value = EditorUiState(loading = false, error = UiText.res(R.string.editor_error_no_vault))
                return@launch
            }
            // Before the text: a write in between then reads as a change to it, not as part of it.
            val revision = vault.revision(ref.fileName)
            val doc = vault.open(ref.fileName) ?: run {
                _state.value = EditorUiState(loading = false, error = UiText.res(R.string.editor_error_file_not_found, ref.fileName))
                return@launch
            }
            // Resolve by customId first (survives an external edit shifting ref.lineIndex);
            // headline.lineIndex below is then the current, correct line, not ref's possibly
            // stale snapshot — every later lookup in this session (save, delete, keyword
            // change) keys off state.lineIndex, so this is where drift gets healed.
            val headline = doc.headlineFor(ref) ?: run {
                _state.value = EditorUiState(loading = false, error = UiText.res(R.string.editor_error_note_not_found))
                return@launch
            }
            val tags = database.indexDao().allTagStrings()
                .flatMap { it.split(':') }
                .filter { it.isNotEmpty() }
                .distinct()
                .sorted()
                .toImmutableList()
            setAttachBaseline(ref.fileName, doc)
            startExplicitBaseline(OrgMutations.subtreeText(doc, headline))
            _state.value = EditorUiState(
                loading = false,
                fileName = ref.fileName,
                lineIndex = headline.lineIndex,
                fileOrgId = doc.fileId,
                buffer = OrgMutations.subtreeText(doc, headline),
                ownedSpan = headline.lineIndex until doc.subtreeEndLine(headline),
                ownedLines = linesIn(doc.lines, headline.lineIndex until doc.subtreeEndLine(headline)),
                loadedRevision = revision,
                loadRevision = _state.value.loadRevision + 1,
                keywords = keywords.value,
                allTags = tags,
            )
            followServer(ref.fileName) // A sync may have written it while this was loading.
        }
    }

    /**
     * Loads a scoped [region] of [fileName] for the intro / preface / drawer editors, opened
     * via a double-tap on the matching section. Unlike [load] there may be no headline subtree
     * to anchor to: [writeBuffer] detects [EditorUiState.region] and splices the buffer back
     * over the region's line range via [OrgMutations.replaceLines] instead.
     *
     * [noteId] is the encoded [NoteRef] of the owning headline, required for the HEADING_*
     * regions and ignored otherwise.
     */
    fun loadRegion(fileName: String, noteId: String?, region: EditRegion, blockLine: Int = -1) {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val vault = vaultFlow.value ?: run {
                _state.value = EditorUiState(loading = false, error = UiText.res(R.string.editor_error_no_vault))
                return@launch
            }
            val revision = vault.revision(fileName) // Before the text, as in [load].
            val doc = vault.open(fileName) ?: run {
                _state.value = EditorUiState(loading = false, error = UiText.res(R.string.editor_error_file_not_found, fileName))
                return@launch
            }
            var lineIndex = 0
            val (buffer, range) = when (region) {
                EditRegion.INTRO -> {
                    val r = OrgMutations.introRange(doc) ?: run {
                        _state.value = EditorUiState(loading = false, error = UiText.res(R.string.editor_error_note_gone))
                        return@launch
                    }
                    OrgMutations.regionText(doc, r) to r
                }
                EditRegion.PREFACE -> {
                    val r = OrgMutations.prefaceRange(doc) ?: run {
                        _state.value = EditorUiState(loading = false, error = UiText.res(R.string.editor_error_no_preface))
                        return@launch
                    }
                    OrgMutations.regionText(doc, r) to r
                }
                EditRegion.FILE_PROPERTIES -> {
                    val r = OrgMutations.fileDrawerRange(doc) ?: run {
                        _state.value = EditorUiState(loading = false, error = UiText.res(R.string.editor_error_no_file_drawer))
                        return@launch
                    }
                    OrgMutations.regionText(doc, r) to r
                }
                EditRegion.HEADING_PROPERTIES, EditRegion.HEADING_LOGBOOK -> {
                    val ref = noteId?.let { NoteRef.decode(it) } ?: run {
                        _state.value = EditorUiState(loading = false, error = UiText.res(R.string.editor_error_note_not_found))
                        return@launch
                    }
                    val headline = doc.headlineFor(ref) ?: run {
                        _state.value = EditorUiState(loading = false, error = UiText.res(R.string.editor_error_note_not_found))
                        return@launch
                    }
                    val marker = if (region == EditRegion.HEADING_LOGBOOK) ":LOGBOOK:" else ":PROPERTIES:"
                    val r = OrgMutations.headingDrawerRange(doc, headline, marker) ?: run {
                        _state.value = EditorUiState(loading = false, error = UiText.res(R.string.editor_error_drawer_gone))
                        return@launch
                    }
                    lineIndex = headline.lineIndex
                    OrgMutations.regionText(doc, r) to r
                }
                EditRegion.BLOCK -> {
                    val r = OrgMutations.blockRange(doc, blockLine) ?: run {
                        _state.value = EditorUiState(loading = false, error = UiText.res(R.string.editor_error_block_gone))
                        return@launch
                    }
                    OrgMutations.regionText(doc, r) to r
                }
                // The whole buffer, exactly as on disk; the range is informational
                // only (writeBuffer replaces the file rather than splicing a range).
                EditRegion.WHOLE_FILE -> doc.text to doc.lines.indices
            }
            setAttachBaseline(fileName, doc)
            startExplicitBaseline(buffer)
            regionHeading = doc.headlineAtLine(lineIndex)
            regionLines = buffer.split("\n")
            _state.value = EditorUiState(
                loading = false,
                fileName = fileName,
                lineIndex = lineIndex,
                region = region,
                regionRange = range,
                buffer = buffer,
                loadedRevision = revision,
                loadRevision = _state.value.loadRevision + 1,
                keywords = keywords.value,
            )
            followServer(fileName)
        }
    }

    /**
     * Seed a brand-new whole-file editing session for [fileName], which does not
     * exist on disk yet, with [seedText] and a cursor at [cursor]. Starts clean
     * (not dirty): the seed is just a template, not something the user asked to
     * save, so nothing should hit disk -- and the idle auto-save timer shouldn't
     * even start -- until [onBufferChange] reports a real edit. The first [save]
     * (auto or manual) after that creates the file — see [writeBuffer]'s
     * WHOLE_FILE branch, which no longer requires [Vault.open] to succeed.
     */
    fun loadNewWholeFile(fileName: String, seedText: String, cursor: Int) {
        attachBaseline = emptyList()
        attachBaselineFile = fileName
        startExplicitBaseline(null)
        _state.value = EditorUiState(
            loading = false,
            fileName = fileName,
            lineIndex = 0,
            region = EditRegion.WHOLE_FILE,
            regionRange = IntRange.EMPTY,
            buffer = seedText,
            cursor = cursor,
            loadedRevision = null,
            keywords = keywords.value,
            dirty = false,
        )
    }

    /**
     * Drop the current session without saving, back to a fresh not-yet-loaded state.
     * For a screen that reuses this ViewModel across files (Dailies switches days in
     * place): without it, a buffer the user chose to discard would stay dirty and the
     * idle auto-save below would still write it 5s later.
     */
    fun reset() {
        attachBaseline = emptyList()
        attachBaselineFile = null
        startExplicitBaseline(null)
        _state.value = EditorUiState()
    }

    /** The text field reporting the user's own typing; never echoed back to it. */
    fun onBufferChange(text: String) {
        _state.update { it.copy(buffer = text, dirty = true) }
    }

    /**
     * Read mode folded one of its own mutations (a checkbox tap, a metadata-sheet
     * edit) into this still-unsaved buffer rather than writing the file. Bumps
     * [EditorUiState.bufferRevision] so the editor field picks the text up the next
     * time it composes; the buffer stays dirty, since nothing reached disk.
     */
    fun onBufferChangedExternally(text: String) {
        _state.update {
            if (it.buffer == text) it
            else it.copy(buffer = text, dirty = true, bufferRevision = it.bufferRevision + 1)
        }
    }

    /**
     * A read-mode mutation restructured the file and carried this buffer to disk
     * with it (see `DocumentViewModel.saveDoc`). The buffer is now what the file
     * holds, so clear [EditorUiState.dirty] rather than let a later save write a
     * stale subtree back over the result.
     */
    fun onBufferPersistedElsewhere() {
        viewModelScope.launch {
            val fileName = _state.value.fileName
            val revision = vaultFlow.value?.revision(fileName)
            // The mutation may have moved the buffer's lines; fall back to the subtree.
            _state.update { it.copy(dirty = false, loadedRevision = revision, ownedSpan = null, ownedLines = null) }
        }
    }

    // Memoize the most recent parse so repeated currentHeadline reads and the
    // metadata mutations don't re-parse the same buffer over and over.
    private var parsedBuffer: String? = null
    private var parsedKeywords: OrgKeywords? = null
    private var parsedResult: Pair<OrgDocument, OrgHeadline>? = null

    /** Parse the buffer alone; its first headline is the note being edited. */
    private fun bufferHeadline(): Pair<OrgDocument, OrgHeadline>? {
        val buffer = _state.value.buffer
        val keywords = _state.value.keywords
        if (buffer == parsedBuffer && keywords == parsedKeywords) return parsedResult
        val doc = OrgParser.parse(buffer, keywords)
        val result = doc.headlines.firstOrNull()?.let { doc to it }
        parsedBuffer = buffer
        parsedKeywords = keywords
        parsedResult = result
        return result
    }

    val currentHeadline: OrgHeadline?
        get() = bufferHeadline()?.second

    /** Metadata-sheet edits: rewrite the buffer outside the text field, and bump
     *  [EditorUiState.bufferRevision] so the screen mirrors it into the field. */
    private fun mutateBuffer(block: (OrgDocument, OrgHeadline) -> String) {
        val (doc, h) = bufferHeadline() ?: return
        _state.update {
            it.copy(buffer = block(doc, h), dirty = true, bufferRevision = it.bufferRevision + 1)
        }
    }

    /**
     * Metadata sheet's state chips: routes through [OrgMutations.changeKeyword] so
     * picking a plain (non-done) keyword away from a done state also clears the
     * stale CLOSED stamp, the same as `OrgMutations.reopen`.
     *
     * Picking a done-type keyword may auto-archive (Settings § Notes), which needs the
     * vault and Settings and so can't stay inside the synchronous [mutateBuffer] path
     * every other chip uses; it flushes the buffer to disk first (auto-archive resolves
     * against the on-disk file, not the in-memory buffer) and, on a successful archive,
     * repoints [EditorUiState.fileName]/[EditorUiState.lineIndex] at the note's new
     * location so editing continues transparently.
     */
    fun changeKeyword(keyword: String?) {
        val (bufDoc, bufHeadline) = bufferHeadline() ?: return
        if (bufHeadline.keyword == keyword) return
        val maybeArchives = keyword != null && bufDoc.keywords.isDone(keyword)
        if (!maybeArchives) {
            mutateBuffer { d, h -> OrgMutations.changeKeyword(d, h, keyword, d.keywords, LocalDateTime.now()) }
            return
        }
        viewModelScope.launch {
            val vault = vaultFlow.value
            if (vault == null) {
                mutateBuffer { d, h -> OrgMutations.changeKeyword(d, h, keyword, d.keywords, LocalDateTime.now()) }
                return@launch
            }
            val remote = isRemoteVault()
            if (remote) followServer(_state.value.fileName)
            val written = saveMutex.withLock { writeBuffer(force = !remote, explicit = false) }
            // Changed on the server too: the banner is up, and the choice there comes first.
            if (remote && !written) return@launch
            val s = _state.value
            val currentSettings = settings.settings.first()
            val outcome = vault.withWriteLock {
                val doc = vault.open(s.fileName)
                val headline = doc?.headlines?.firstOrNull { it.lineIndex == s.lineIndex }
                if (doc == null || headline == null) return@withWriteLock null
                // Sync replaced the file since the save above: the line may be another note's now.
                if (remote && vault.revision(s.fileName) != s.loadedRevision) return@withWriteLock null
                when (
                    val result = AutoArchive.apply(vault, currentSettings, doc, s.fileName, headline, keyword, LocalDateTime.now())
                ) {
                    is StateChangeResult.Plain -> {
                        vault.save(s.fileName, result.text)
                        Triple(doc, headline, result to vault.revision(s.fileName))
                    }
                    is StateChangeResult.Archived -> {
                        vault.save(s.fileName, result.sourceText)
                        if (result.destFile != s.fileName) {
                            vault.save(result.destFile, result.destText)
                        }
                        Triple(doc, headline, result to vault.revision(result.destFile))
                    }
                }
            }
            if (outcome == null) {
                mutateBuffer { d, h -> OrgMutations.changeKeyword(d, h, keyword, d.keywords, LocalDateTime.now()) }
                return@launch
            }
            val (doc, headline, resultAndRev) = outcome
            val (result, revision) = resultAndRev
            when (result) {
                is StateChangeResult.Plain -> {
                    sync.requestReindex(s.fileName, result.text, "note state set")
                    val newHeadline = result.doc.headlines.firstOrNull { it.lineIndex == s.lineIndex }
                    _state.update {
                        it.copy(
                            buffer = newHeadline?.let { h -> OrgMutations.subtreeText(result.doc, h) } ?: it.buffer,
                            ownedSpan = newHeadline?.let { h -> h.lineIndex until result.doc.subtreeEndLine(h) },
                            ownedLines = newHeadline?.let { h -> linesIn(result.doc.lines, h.lineIndex until result.doc.subtreeEndLine(h)) },
                            dirty = false,
                            loadedRevision = revision,
                            bufferRevision = it.bufferRevision + 1,
                        )
                    }
                    // A recurring task keeps its keyword and just moves its date, so say where it went.
                    val next = newHeadline?.let { nextRepeatOccurrence(headline, it) }
                    if (next != null) {
                        archiveUndo = ArchiveUndo(
                            files = listOf(UndoFile(s.fileName, doc.text, result.text)),
                            fileName = s.fileName,
                            lineIndex = s.lineIndex,
                            buffer = s.buffer,
                            ownedSpan = s.ownedSpan,
                            ownedLines = s.ownedLines,
                        )
                        showSnack(markedDoneMessage(next, LocalDate.now()))
                    }
                }
                is StateChangeResult.Archived -> {
                    archiveUndo = ArchiveUndo(
                        files = if (result.sourceFile == result.destFile) {
                            listOf(UndoFile(result.sourceFile, doc.text, result.sourceText))
                        } else {
                            listOf(
                                UndoFile(s.fileName, doc.text, result.sourceText),
                                UndoFile(result.destFile, result.destTextBefore, result.destText),
                            )
                        },
                        fileName = s.fileName,
                        lineIndex = s.lineIndex,
                        buffer = s.buffer,
                        ownedSpan = s.ownedSpan,
                        ownedLines = s.ownedLines,
                    )
                    sync.requestReindex(s.fileName, result.sourceText, "note state set")
                    if (result.destFile != s.fileName) {
                        sync.requestReindex(result.destFile, result.destText, "note state set")
                        attachFollow.filesRewritten(
                            listOf(
                                FileRewrite(s.fileName, doc.text, result.sourceText),
                                FileRewrite(result.destFile, result.destTextBefore, result.destText),
                            ),
                            FollowAction.Archived,
                        )
                    }
                    val destDoc = OrgParser.parse(result.destText, doc.keywords)
                    val destHeadline = destDoc.headlines.firstOrNull { it.lineIndex == result.destLineIndex }
                    _state.update {
                        it.copy(
                            fileName = result.destFile,
                            lineIndex = result.destLineIndex,
                            buffer = destHeadline?.let { h -> OrgMutations.subtreeText(destDoc, h) } ?: it.buffer,
                            ownedSpan = destHeadline?.let { h -> h.lineIndex until destDoc.subtreeEndLine(h) },
                            ownedLines = destHeadline?.let { h -> linesIn(destDoc.lines, h.lineIndex until destDoc.subtreeEndLine(h)) },
                            dirty = false,
                            loadedRevision = revision,
                            bufferRevision = it.bufferRevision + 1,
                        )
                    }
                    showSnack(UiText.res(R.string.snack_marked_done_refiled, result.label))
                }
            }
        }
    }
    fun setPriority(priority: Char?) = mutateBuffer { d, h -> OrgMutations.setPriority(d, h, priority) }
    fun setTags(tags: List<String>) = mutateBuffer { d, h -> OrgMutations.setTags(d, h, tags) }
    fun setScheduled(ts: OrgTimestamp?) = mutateBuffer { d, h -> OrgMutations.setScheduled(d, h, ts) }
    fun setDeadline(ts: OrgTimestamp?) = mutateBuffer { d, h -> OrgMutations.setDeadline(d, h, ts) }

    /** Planning dates + the dedicated active line in one edit: what the Dates screen commits. */
    fun setPlanningDates(
        scheduled: OrgTimestamp?,
        deadline: OrgTimestamp?,
        active: List<OrgTimestamp>,
    ) = mutateBuffer { d, h -> OrgMutations.setPlanningAndActiveTimestamps(d, h, scheduled, deadline, active) }

    /** Metadata sheet's "Add note": org's C-c C-z, logged into the LOGBOOK drawer. */
    fun addNote(note: String) {
        if (note.isBlank()) return
        val now = LocalDateTime.now()
        val stamp = OrgTimestamp(now.toLocalDate(), time = now.toLocalTime().withSecond(0).withNano(0), active = false)
        mutateBuffer { d, h -> OrgMutations.appendLogbookNote(d, h, note.trim(), stamp) }
    }

    // --- clocking (buffer only) ---

    /** The switch and resolve dialogs a clock-in from this buffer waits on; shown by `ClockDialogsHost`. */
    val clockActions = ClockActions()

    private val _clockMessages = MutableSharedFlow<UiText>(extraBufferCapacity = 4)

    /** What to tell the user after a clock action, shown as a toast (an Undo here would have nothing to undo). */
    val clockMessages: SharedFlow<UiText> = _clockMessages

    /** The buffer's parsed document and heading the clock strip shows, or null when clocking is off. */
    val clockTarget: Pair<OrgDocument, OrgHeadline>?
        get() = if (clockService == null) null else bufferHeadline()

    /**
     * Clock in on the buffer's heading (`org-clock-in`) in the buffer only: the
     * new clock is saved with the buffer, never on its own. A clock running in
     * another file, or elsewhere in this one, is closed on disk once the switch
     * (or resolve) dialog is answered; [fixes] and [switchConfirmed] carry those
     * answers. The buffer changes as any metadata-sheet edit does.
     */
    fun clockIn(fixes: Map<ClockId, ClockFix> = emptyMap(), switchConfirmed: Boolean = false) {
        val service = clockService ?: return
        viewModelScope.launch {
            val (doc, h) = bufferHeadline() ?: return@launch
            val fileName = _state.value.fileName.ifEmpty { null }
            val result = service.clockInBuffer(fileName, doc, h.lineIndex, fixes, switchConfirmed)
            if (clockActions.offer(result, h.title) { f, confirmed -> clockIn(f, confirmed) }) return@launch
            if (result is ClockResult.Done) onClockWrites(result.writes)
            applyClockBuffer(doc.text, result, ClockAction.IN)
        }
    }

    /** Clock out the buffer's heading (`org-clock-out`), in the buffer only. */
    fun clockOut() {
        val service = clockService ?: return
        viewModelScope.launch {
            val (doc, h) = bufferHeadline() ?: return@launch
            val start = doc.runningClock(h)?.start ?: return@launch
            val text = service.clockOutBuffer(doc, h.lineIndex)
            val result = ClockActions.bufferResult(text)
            val minutes = ClockActions.loggedMinutes(text, doc.keywords, start)
            applyClockBuffer(doc.text, result, ClockAction.OUT, minutes)
        }
    }

    /** Cancel the buffer's running clock (`org-clock-cancel`), in the buffer only. */
    fun cancelClock() {
        val service = clockService ?: return
        val (doc, h) = bufferHeadline() ?: return
        val result = ClockActions.bufferResult(service.cancelBuffer(doc, h.lineIndex))
        applyClockBuffer(doc.text, result, ClockAction.CANCEL)
    }

    /**
     * Put a clock action's buffer into the field, when the buffer is still the
     * [from] it was computed on (a keystroke in between would be lost otherwise).
     */
    private fun applyClockBuffer(from: String, result: ClockResult, action: ClockAction, minutes: Int? = null) {
        val buffer = (result as? ClockResult.Done)?.buffer
        var applied = buffer == null
        if (buffer != null) {
            _state.update {
                if (it.buffer != from) return@update it
                applied = true
                if (buffer == from) it else it.copy(buffer = buffer, dirty = true, bufferRevision = it.bufferRevision + 1)
            }
        }
        val message = if (applied) ClockActions.message(action, result, minutes) else ClockActions.message(action, ClockResult.NotFound)
        message?.let { _clockMessages.tryEmit(it) }
    }

    /**
     * A clock action saved [writes]. When one is this subtree editor's file, at
     * the revision it loaded, and missed the lines it owns, the editor moves to
     * the new revision (shifting its span when lines landed above it), so the
     * next save splices in cleanly instead of asking to reload. A write that hit
     * its lines leaves it on the old revision, and the save asks as before.
     */
    private suspend fun onClockWrites(writes: List<FileWrite>) = saveMutex.withLock {
        val s = _state.value
        if (s.region != null || s.error != null) return@withLock
        val w = writes.firstOrNull { it.fileName == s.fileName } ?: return@withLock
        if (w.revisionBefore == null || w.revisionBefore != s.loadedRevision) return@withLock
        val before = w.before.split("\n")
        val span = s.ownedSpan ?: OrgParser.parse(w.before, s.keywords).let { d ->
            d.headlines.firstOrNull { it.lineIndex == s.lineIndex }?.let { it.lineIndex until d.subtreeEndLine(it) }
        } ?: return@withLock
        val moved = rebaseSpanAfterWrite(before, w.after.split("\n"), span) ?: return@withLock
        _state.update { cur ->
            if (cur.fileName != s.fileName || cur.loadedRevision != w.revisionBefore) return@update cur
            cur.copy(
                loadedRevision = w.revisionAfter,
                ownedSpan = cur.ownedSpan?.let { moved },
                lineIndex = if (cur.lineIndex >= 0) cur.lineIndex + (moved.first - span.first) else cur.lineIndex,
            )
        }
    }

    /** Metadata sheet's "Generate org-id": writes a fresh `:ID:` into the heading's PROPERTIES drawer. */
    fun generateId() {
        viewModelScope.launch {
            val id = orgIds()
            mutateBuffer { d, h -> OrgMutations.upsertProperty(d, h, "ID", id) }
        }
    }

    /**
     * Write the buffer back into the file. Refuses (sets [EditorUiState.staleFile])
     * if the file changed on disk since load, unless [force].
     *
     * A save runs concurrently with typing (idle auto-save fires on a timer, and
     * the write itself is slow SAF I/O), so it must never publish a snapshot of
     * the state it captured when it started: doing so would rewind the buffer
     * to the pre-save text and drop whatever was typed in between. Every write
     * back into [_state] therefore goes through `update`, touching only the
     * fields this save actually owns, and [dirty] is recomputed by comparing the
     * text that reached disk against the text the buffer holds *now*.
     *
     * [explicit] (Save, the leave paths) also checks for attach dirs a `:DIR:`
     * edit moved, even when nothing is dirty; the idle auto-save passes false.
     */
    fun save(force: Boolean = false, explicit: Boolean = true, onSaved: () -> Unit = {}) {
        val initial = _state.value
        if (initial.error != null || (!explicit && !initial.dirty)) {
            onSaved()
            return
        }
        if (!initial.dirty) {
            // An idle auto-save may already have written a `:DIR:` edit.
            checkAttachDirs(onSaved)
            return
        }
        viewModelScope.launch {
            // Serialized: two overlapping saves would both compute a new file
            // text from the same on-disk revision, and the slower one would
            // silently undo the faster one.
            val saved = saveMutex.withLock { writeBuffer(force, explicit) }
            if (saved) if (explicit) checkAttachDirs(onSaved) else onSaved()
        }
    }

    /**
     * The screen went to the background (ON_STOP): write a dirty buffer now, as
     * an auto-save, so a process kill before the idle timer fires can't lose it.
     * Runs even with Auto-save notes off: a background process can be killed at
     * any time, and Discard still reverts what this wrote (see [discardChanges]).
     */
    fun saveOnBackground() = save(explicit = false)

    /** A fresh session: [buffer] is what's on disk, nothing auto-saved yet. */
    private fun startExplicitBaseline(buffer: String?) {
        lastExplicitBuffer = buffer
        autoSavedSinceExplicit = false
        explicitlySaved = false
    }

    /**
     * Discard: drop the unsaved buffer and, when an auto-save wrote since the
     * load or the last explicit save, write that state back so nothing the user
     * discarded (a `:DIR:` edit included) stays on disk. If the file changed
     * underneath (the stale case) it's left alone. Then runs [then].
     */
    fun discardChanges(then: () -> Unit) {
        viewModelScope.launch {
            saveMutex.withLock {
                val base = lastExplicitBuffer
                if (autoSavedSinceExplicit && base != null && _state.value.error == null) {
                    _state.update { it.copy(buffer = base, dirty = true) }
                    writeBuffer(force = false, explicit = true)
                }
                // Never let the idle auto-save write the discarded text afterwards.
                _state.update { it.copy(dirty = false, staleFile = false, compare = null) }
            }
            then()
        }
    }

    /** Off Main: [attachOwners] is linear but still walks every heading of the file. */
    private suspend fun setAttachBaseline(fileName: String, doc: OrgDocument) {
        attachBaseline = withContext(dispatchers.default) { doc.attachOwners() }
        attachBaselineFile = fileName
    }

    /** An attach gave [owner] its `:ID:` (or used it): a later `:DIR:` edit must move its files. */
    fun noteAttachedOwner(owner: AttachOwner) {
        if (attachBaselineFile == null) attachBaselineFile = _state.value.fileName
        attachBaseline = withAttachedOwner(attachBaseline, owner)
    }

    /**
     * After an explicit save: finds attach dirs a `:DIR:` edit moved away from
     * their files. None runs [then] now; otherwise the notice waits for OK
     * ([acknowledgeAttachDirNotice]), which moves the files and runs [then].
     */
    private fun checkAttachDirs(then: () -> Unit) {
        viewModelScope.launch {
            val changes = runCatching { detectAttachDirChanges() }.getOrDefault(emptyList())
            if (changes.isEmpty()) then() else _attachDirNotice.value = AttachDirNotice(changes, then)
        }
    }

    private suspend fun detectAttachDirChanges(): List<AttachDirChange> {
        val s = _state.value
        if (s.error != null || s.fileName.isEmpty()) return emptyList()
        val vault = vaultFlow.value ?: return emptyList()
        val doc = vault.open(s.fileName) ?: return emptyList()
        if (attachBaselineFile != s.fileName) {
            // The note moved to another file (refile): start over from there.
            setAttachBaseline(s.fileName, doc)
            return emptyList()
        }
        val changes = attachDirMoves.detect(s.fileName, attachBaseline, doc)
        setAttachBaseline(s.fileName, doc)
        return changes
    }

    /** OK on the attach-dir notice: move the files, then continue (e.g. leave the editor). */
    fun acknowledgeAttachDirNotice() {
        val notice = _attachDirNotice.value ?: return
        if (notice.busy) return
        _attachDirNotice.value = notice.copy(busy = true)
        viewModelScope.launch {
            val outcome = attachDirMoves.apply(notice.changes)
            if (outcome.editsText) applyMoveText(outcome)
            _attachDirNotice.value = null
            notice.then()
        }
    }

    /**
     * After a dir move: point links at files renamed on a clash, and give a
     * heading left with no folder its new `:ID:` (see [AttachMoveOutcome]), on
     * disk and in this buffer. Renames keep the lines; an `:ID:` inserts lines,
     * so the buffer's span (and any line after an insertion) shifts with it.
     * When the buffer can't be patched, the editor is left on the old revision,
     * so the next save asks to reload instead of overwriting the new `:ID:`.
     */
    private suspend fun applyMoveText(outcome: AttachMoveOutcome) = saveMutex.withLock {
        val s = _state.value
        val vault = vaultFlow.value ?: return@withLock
        var before: String? = null
        var after: String? = null
        val (doc, edit) = vault.withWriteLock {
            before = vault.revision(s.fileName)
            val doc = vault.open(s.fileName) ?: return@withLock
            val edit = applyMoveOutcomeText(doc, outcome)
            if (edit.text == doc.text) return@withLock
            vault.save(s.fileName, edit.text)
            after = vault.revision(s.fileName)
            doc to edit
        }
        sync.requestReindex(s.fileName, edit.text, "attachment moved")
        setAttachBaseline(s.fileName, OrgParser.parse(edit.text, doc.keywords))
        val hint = s.ownedSpan?.first ?: s.regionRange?.first
        val patch = patchBufferForEdit(s.buffer, doc.lines, edit.text.split("\n"), edit.insertions, hint)
        _state.update { cur ->
            if (cur.fileName != s.fileName || cur.loadedRevision != before) return@update cur
            val untouched = cur.buffer == s.buffer
            if (patch == null || (!untouched && patch.buffer != s.buffer)) {
                // Lines moved or the buffer changed meanwhile: only the old in-place
                // rename case can keep the buffer as is.
                return@update if (edit.insertions.isEmpty()) cur.copy(loadedRevision = after) else cur
            }
            val buffer = if (untouched) patch.buffer else cur.buffer
            val shift = { line: Int -> line + edit.insertions.filter { (at, _) -> at < line }.sumOf { it.second } }
            cur.copy(
                loadedRevision = after,
                buffer = buffer,
                bufferRevision = if (buffer != cur.buffer) cur.bufferRevision + 1 else cur.bufferRevision,
                ownedSpan = cur.ownedSpan?.let { patch.start until patch.start + patch.count },
                ownedLines = cur.ownedSpan?.let { linesIn(edit.text.split("\n"), patch.start until patch.start + patch.count) },
                regionRange = cur.regionRange?.let { patch.start until patch.start + patch.count },
                lineIndex = if (cur.lineIndex >= 0) shift(cur.lineIndex) else cur.lineIndex,
            )
        }
        // The edit is now part of the saved state Discard returns to.
        if (lastExplicitBuffer == s.buffer && patch != null) lastExplicitBuffer = patch.buffer
    }

    /** @return true when the buffer is on disk (including "already was"). */
    private suspend fun writeBuffer(force: Boolean, explicit: Boolean): Boolean {
        val s = _state.value
        if (s.error != null) return false
        // Another save (e.g. the idle auto-save that fired while the leave
        // dialog was up) got there first; the caller's "then leave" follow-up
        // is still owed.
        if (!s.dirty) return true
        val vault = vaultFlow.value ?: return false
        val remote = isRemoteVault()
        // The exact text this save is responsible for. Anything typed after
        // this line belongs to the next save, not this one.
        val savedBuffer = s.buffer
        // Subtree editor: the file lines this save wrote, which become the next ownedSpan.
        var writtenSpan: IntRange? = null
        val saved: Pair<String, String?>? = vault.withWriteLock {
            val currentRevision = vault.revision(s.fileName)
            if (!force && currentRevision != s.loadedRevision) {
                _state.update { it.copy(staleFile = true, comparesStale = remote) }
                return@withWriteLock null
            }
            // Parsing and the subtree splice are pure CPU on a whole file; keep them
            // off the main thread so a large notebook can't stall the keyboard
            // mid-keystroke while an auto-save runs.
            val newText = if (s.region == EditRegion.WHOLE_FILE) {
                // The buffer *is* the file: nothing to open, nothing to splice —
                // and, for a brand-new file (see loadNewWholeFile), there is
                // nothing to open yet either.
                savedBuffer
            } else withContext(dispatchers.default) {
                val doc = vault.open(s.fileName) ?: return@withContext null
                // Extreme edge case for every branch below: the region/note vanished
                // from the file (heavy external edit) and no stored range survives;
                // append the buffer at the end rather than lose the user's work.
                val appendFallback = doc.text.trimEnd('\n') + "\n" + savedBuffer.trimEnd('\n') + "\n"
                when (s.region) {
                    EditRegion.INTRO -> {
                        val range = OrgMutations.introRange(doc) ?: s.regionRange
                        if (range != null) OrgMutations.replaceLines(doc, range, savedBuffer) else appendFallback
                    }
                    EditRegion.PREFACE -> {
                        val range = OrgMutations.prefaceRange(doc) ?: s.regionRange
                        if (range != null) OrgMutations.replaceLines(doc, range, savedBuffer) else appendFallback
                    }
                    EditRegion.FILE_PROPERTIES -> {
                        val range = OrgMutations.fileDrawerRange(doc) ?: s.regionRange
                        if (range != null) OrgMutations.replaceLines(doc, range, savedBuffer) else appendFallback
                    }
                    EditRegion.HEADING_PROPERTIES, EditRegion.HEADING_LOGBOOK -> {
                        val marker = if (s.region == EditRegion.HEADING_LOGBOOK) ":LOGBOOK:" else ":PROPERTIES:"
                        val headline = doc.headlines.firstOrNull { it.lineIndex == s.lineIndex }
                        val range = headline?.let { OrgMutations.headingDrawerRange(doc, it, marker) } ?: s.regionRange
                        if (range != null) OrgMutations.replaceLines(doc, range, savedBuffer) else appendFallback
                    }
                    EditRegion.BLOCK -> {
                        val range = s.regionRange?.first?.let { OrgMutations.blockRange(doc, it) } ?: s.regionRange
                        if (range != null) OrgMutations.replaceLines(doc, range, savedBuffer) else appendFallback
                    }
                    null -> {
                        val span = ownedSpanNow(doc, s, currentRevision)
                            ?: doc.headlines.firstOrNull { it.lineIndex == s.lineIndex }
                                ?.let { it.lineIndex until doc.subtreeEndLine(it) }
                        if (span != null) {
                            val (text, count) = OrgMutations.replaceSpan(doc, span.first, span.last + 1, savedBuffer)
                            writtenSpan = span.first until span.first + count
                            text
                        } else {
                            // Own the appended lines so the next save replaces them
                            // instead of appending another copy.
                            val start = doc.text.trimEnd('\n').split("\n").size
                            writtenSpan = start until start + savedBuffer.trimEnd('\n').split("\n").size
                            appendFallback
                        }
                    }
                    // Unreachable: handled by the outer `if` above, before this
                    // withContext block (and its vault.open) ever runs.
                    EditRegion.WHOLE_FILE -> error("WHOLE_FILE is handled before this withContext block")
                }
            } ?: return@withWriteLock null
            vault.save(s.fileName, newText)
            newText to vault.revision(s.fileName)
        }
        val (newText, newRevision) = saved ?: return false
        regionLines = savedBuffer.split("\n")
        // Only this one file changed and we hold its new text: reindex it
        // directly instead of a full-vault list+diff (PERFORMANCE_AUDIT #1).
        sync.requestReindex(s.fileName, newText, "note saved")
        _state.update { current ->
            current.copy(
                // Still dirty if the user typed while the write was in flight:
                // those characters are only in memory, and the idle timer (keyed
                // on the buffer) will have already re-armed for them.
                dirty = current.buffer != savedBuffer,
                lineIndex = writtenSpan?.first ?: current.lineIndex,
                ownedSpan = writtenSpan ?: current.ownedSpan,
                ownedLines = writtenSpan?.let { linesIn(newText.split("\n"), it) } ?: current.ownedLines,
                staleFile = false,
                loadedRevision = newRevision,
                lastSavedAt = LocalDateTime.now(),
            )
        }
        if (explicit) {
            lastExplicitBuffer = savedBuffer
            explicitlySaved = true
            autoSavedSinceExplicit = false
        } else {
            autoSavedSinceExplicit = true
        }
        return true
    }

    /**
     * Intro attach: writes file-level `:ID: [id]` into [path] on disk (a no-op when
     * the file already has an `:ID:` or `:DIR:`). Runs under the save lock, and
     * when the file was still the revision this editor loaded, moves the editor to
     * the new revision so the next save of the Intro isn't flagged as stale.
     */
    suspend fun addFileId(path: String, id: String): Boolean = saveMutex.withLock {
        val vault = vaultFlow.value ?: return@withLock false
        var before: String? = null
        var after: String? = null
        val newText = vault.withWriteLock {
            before = vault.revision(path)
            val doc = withContext(dispatchers.default) { vault.open(path) } ?: return@withLock false
            val owner = doc.fileOwner()
            if (owner.id != null || owner.dirProperty != null) return@withLock true
            val newText = withContext(dispatchers.default) { OrgMutations.upsertFileProperty(doc, "ID", id) }
            vault.save(path, newText)
            after = vault.revision(path)
            newText
        }
        sync.requestReindex(path, newText, "attach file id")
        _state.update { s ->
            if (s.fileName == path && s.loadedRevision == before) s.copy(loadedRevision = after) else s
        }
        true
    }

    /**
     * For attach in the single-heading editor: the file on disk and the lines the
     * buffer replaces on save (the same span [writeBuffer] uses), so owners
     * resolve against the whole file. Null for a region or whole-file editor,
     * or when the file or heading can't be found.
     */
    suspend fun attachFileContext(): AttachFileContext? {
        val s = _state.value
        if (s.region != null || s.error != null || s.fileName.isEmpty()) return null
        val vault = vaultFlow.value ?: return null
        val doc = withContext(dispatchers.default) { vault.open(s.fileName) } ?: return null
        val span = ownedSpanNow(doc, s, vault.revision(s.fileName))
            ?: doc.headlines.firstOrNull { it.lineIndex == s.lineIndex }?.let { it.lineIndex until doc.subtreeEndLine(it) }
            ?: return null
        return AttachFileContext(doc.text, span)
    }

    /**
     * The file lines the edited subtree occupies in [doc] (read at [revision]),
     * or null when they can't be found for sure. Unchanged file:
     * [EditorUiState.ownedSpan], else the subtree at [EditorUiState.lineIndex].
     * Changed since load (a sync, the clock, a widget): wherever
     * [EditorUiState.ownedLines] still match, since a remembered line number may
     * now point at a different heading. Delete refuses on null; Force Save and the
     * attach context fall back to the heading at [EditorUiState.lineIndex].
     */
    private fun ownedSpanNow(doc: OrgDocument, s: EditorUiState, revision: String?): IntRange? {
        if (revision == s.loadedRevision) {
            return s.ownedSpan?.takeIf { it.first >= 0 && it.last < doc.lines.size }
                ?: doc.headlines.firstOrNull { it.lineIndex == s.lineIndex }?.let { it.lineIndex until doc.subtreeEndLine(it) }
        }
        val owned = s.ownedLines ?: return null
        val start = findLines(doc.lines, owned, s.ownedSpan?.first ?: s.lineIndex) ?: return null
        return start until start + owned.size
    }

    // --- a note that sync changed while it is open ---

    /** Region editors: the heading owning the drawer, as loaded, to find it again after a change. */
    private var regionHeading: OrgHeadline? = null

    /** Region editors: the region's lines as last read or written. */
    private var regionLines: List<String> = emptyList()

    private suspend fun isRemoteVault(): Boolean = settings.settings.first().vault?.backend is VaultBackend.Remote

    private fun anchorOf(s: EditorUiState): NoteAnchor {
        if (s.region != null) return NoteAnchor(s.region, regionHeading, regionLines, s.regionRange?.first ?: 0)
        val lines = s.ownedLines ?: s.buffer.split("\n")
        val first = s.ownedSpan?.first ?: s.lineIndex
        val heading = OrgParser.parse(lines.joinToString("\n"), s.keywords).headlines.firstOrNull()
        return NoteAnchor(null, heading?.copy(lineIndex = first), lines, first)
    }

    /**
     * Brings the editor up to date with a file that sync may have changed under it: without unsaved
     * edits it takes the new text, with some it keeps them and raises the banner. Does nothing when
     * the file is as this editor last saw it, or in a local vault, where a save finds out instead.
     */
    private suspend fun followServer(fileName: String) {
        if (!isRemoteVault()) return
        saveMutex.withLock {
            val s = _state.value
            if (s.fileName != fileName || s.loading || s.error != null) return@withLock
            if (vaultFlow.value?.revision(fileName) == s.loadedRevision) return@withLock
            if (s.dirty) {
                _state.update { it.copy(staleFile = true, comparesStale = true) }
            } else if (reread(s, discard = false)) {
                showSnack(UiText.res(R.string.editor_updated_from_server), undoable = false)
            }
        }
    }

    /**
     * Puts the note's text as it is on disk now into the editor. Typing that began since [s] wins,
     * unless the user chose to [discard] it. Returns whether the editor's text changed.
     */
    private suspend fun reread(
        s: EditorUiState,
        discard: Boolean,
        find: (OrgDocument) -> NotePlace? = anchorOf(s)::find,
    ): Boolean {
        val vault = vaultFlow.value ?: return false
        val revision = vault.revision(s.fileName)
        val doc = vault.open(s.fileName)
        val at = doc?.let {
            withContext(dispatchers.default) { find(it)?.withAddedChildren(it) }
        }
        if (doc == null || at == null) {
            val error = if (doc == null) UiText.res(R.string.editor_error_file_not_found, s.fileName)
            else UiText.res(R.string.editor_error_note_gone)
            _state.update {
                if (it.dirty && !discard) it.copy(staleFile = true, comparesStale = true)
                else EditorUiState(loading = false, error = error)
            }
            return false
        }
        val buffer = doc.bufferAt(s.region, at)
        var taken = false
        _state.update {
            taken = it.fileName == s.fileName && (discard || (!it.dirty && it.buffer == s.buffer))
            if (!taken) {
                it.copy(staleFile = true, comparesStale = true)
            } else {
                it.copy(
                    lineIndex = at.lineIndex,
                    regionRange = if (s.region != null) at.lines else null,
                    ownedSpan = if (s.region == null) at.lines else null,
                    ownedLines = if (s.region == null) linesIn(doc.lines, at.lines) else null,
                    fileOrgId = if (s.region == null) doc.fileId else null,
                    buffer = buffer,
                    bufferRevision = it.bufferRevision + if (buffer != it.buffer) 1 else 0,
                    loadedRevision = revision,
                    dirty = false,
                    staleFile = false,
                    compare = null,
                )
            }
        }
        if (!taken) return false
        regionHeading = doc.headlineAtLine(at.lineIndex)
        regionLines = buffer.split("\n")
        setAttachBaseline(s.fileName, doc)
        if (buffer != s.buffer) {
            // Discard goes back to what the server sent, never to a text older than it.
            lastExplicitBuffer = buffer
            autoSavedSinceExplicit = false
        }
        return buffer != s.buffer
    }

    /** The banner's Reload in a remote vault: drops the unsaved edits for the note as it is now. */
    fun reloadFromServer() {
        viewModelScope.launch { saveMutex.withLock { reread(_state.value, discard = true) } }
    }

    /** The banner's Compare: shows both texts ([EditorUiState.compare]). */
    fun compareStale() {
        viewModelScope.launch { saveMutex.withLock { showCompare() } }
    }

    private suspend fun showCompare() {
        val s = _state.value
        val vault = vaultFlow.value ?: return
        val revision = vault.revision(s.fileName)
        val doc = vault.open(s.fileName)
        val compare = if (doc == null) {
            StaleCompare(mine = s.buffer, theirs = "", revision = null)
        } else {
            val place = withContext(dispatchers.default) { anchorOf(s).find(doc) }
            StaleCompare(mine = doc.withBuffer(s.buffer, s.region, place), theirs = doc.text, revision = revision, place = place)
        }
        _state.update { it.copy(compare = compare) }
    }

    /** Leaves the comparison undecided: the edits stay unsaved and the banner stays up. */
    fun closeCompare() = _state.update { it.copy(compare = null) }

    /**
     * Saves the user's choice between this editor's text ([ConflictResolution.KEEP_CURRENT]) and
     * the server's ([ConflictResolution.KEEP_CONFLICT_COPY]), or both. If the file changed again
     * since it was shown, nothing is written and the new text is shown instead.
     */
    fun resolveStale(resolution: ConflictResolution) {
        viewModelScope.launch {
            saveMutex.withLock {
                val s = _state.value
                val compare = s.compare ?: return@withLock
                val vault = vaultFlow.value ?: return@withLock
                val text = when (resolution) {
                    ConflictResolution.KEEP_CURRENT -> compare.mine
                    ConflictResolution.KEEP_CONFLICT_COPY -> null
                    ConflictResolution.KEEP_BOTH -> withContext(dispatchers.default) {
                        ConflictResolver.keepBoth(mainText = compare.mine, conflictText = compare.theirs)
                    }
                }
                val current = vault.withWriteLock {
                    val unchanged = vault.revision(s.fileName) == compare.revision
                    if (unchanged && text != null) vault.save(s.fileName, text)
                    unchanged
                }
                if (!current) return@withLock showCompare()
                if (text == null) {
                    reread(s, discard = true)
                    return@withLock
                }
                sync.requestReindex(s.fileName, text, "note compared and saved")
                explicitlySaved = true
                reread(s, discard = true) { doc ->
                    if (doc.text == text) compare.placeIn(text) else anchorOf(s).find(doc)
                }
                _state.update { it.copy(lastSavedAt = LocalDateTime.now()) }
            }
        }
    }

    fun dismissStale() {
        _state.update { it.copy(staleFile = false) }
    }

    fun isCurrentHeadingBlank(): Boolean = currentHeadline?.title.isNullOrBlank()

    /**
     * Attachment folders owned by the edited subtree on disk, for the Delete
     * confirmation sheet. Empty when attachments are off or none exist.
     */
    suspend fun headingDeleteAttachments(): AttachmentInventory {
        val lifecycle = attachmentLifecycle() ?: return AttachmentInventory.Empty
        val s = _state.value
        val vault = vaultFlow.value ?: return AttachmentInventory.Empty
        return withContext(dispatchers.io) {
            val doc = vault.open(s.fileName) ?: return@withContext AttachmentInventory.Empty
            val span = ownedSpanNow(doc, s, vault.revision(s.fileName))
                ?: return@withContext AttachmentInventory.Empty
            runCatching { lifecycle.inventoryForSubtrees(s.fileName, doc, setOf(span.first)) }
                .getOrDefault(AttachmentInventory.Empty)
        }
    }

    /**
     * Remove the edited subtree from the file without saving the buffer.
     * Used when discarding a freshly created blank note or deleting a heading
     * from the editor's metadata sheet.
     */
    fun deleteSubtree(
        attachments: AttachmentInventory? = null,
        onRefused: () -> Unit = {},
        onDeleted: () -> Unit = {},
    ) {
        val s = _state.value
        viewModelScope.launch {
            val vault = vaultFlow.value ?: run { onDeleted(); return@launch }
            var refused = false
            val newText = vault.withWriteLock {
                val doc = vault.open(s.fileName) ?: return@withWriteLock null
                val span = ownedSpanNow(doc, s, vault.revision(s.fileName))
                    ?: run { refused = true; return@withWriteLock null }
                doc.lines.filterIndexed { i, _ -> i !in span }.joinToString("\n").also { vault.save(s.fileName, it) }
            }
            if (refused) {
                showSnack(UiText.res(R.string.editor_delete_note_changed), undoable = false)
                onRefused()
                return@launch
            }
            if (newText != null) {
                sync.requestReindex(s.fileName, newText, "note deleted")
                val lifecycle = attachmentLifecycle()
                if (lifecycle != null && attachments != null && !attachments.isEmpty) {
                    withContext(dispatchers.io) {
                        val remainingIds = orgIdsIn(newText)
                        runCatching {
                            lifecycle.deleteDirs(s.fileName, attachments) { id ->
                                id in remainingIds || lifecycle.heldInDir(s.fileName, id)
                            }
                        }
                    }
                }
            }
            onDeleted()
        }
    }

    // --- link picker (toolbar link flyout: "File or heading") ---
    // A drill-down over the vault (browse mode) plus a vault-wide live search.
    // Always starts at the notebook list, never the file being edited: unlike
    // refile/archive there is no "natural" source location to pre-pick here. At
    // a file's top level the picker links to the whole file; drilled into a
    // heading it links to that heading. EditNoteScreen decides between an id
    // link and a plain one once a target is committed.

    private val _linkPicker = MutableStateFlow<LinkPickerUiState?>(null)
    val linkPicker: StateFlow<LinkPickerUiState?> = _linkPicker

    // --- inline auto-link suggester ---
    // Index of linked-notes nodes, loaded once when the editor opens (not lazily
    // on first keystroke) so the strip can appear the moment a 3-character word
    // is typed. Null while still loading, and whenever the file being edited is
    // outside the linked notes folder: suggestions only run inside it.
    private val _autoLinkIndex = MutableStateFlow<ImmutableList<AutoLinkSuggestion>?>(null)

    /** The scope while Settings § Linked Notes suggestions are running, else null. */
    private val suggestionScope: Flow<LinkedNotesScope?> =
        combine(settings.settings, linkedNotesScope) { s, scope ->
            scope.takeIf { LinkedNotesFeatures.of(scope, s).suggestions }
        }.distinctUntilChanged()

    /** Whether the file being edited takes link suggestions: suggestions running and the file in scope. */
    private val fileTakesSuggestions: Flow<Boolean> =
        combine(suggestionScope, _state.map { it.fileName }.distinctUntilChanged()) { scope, file ->
            scope != null && file.isNotEmpty() && scope.inScope(file)
        }.distinctUntilChanged()

    val autoLinkIndex: StateFlow<ImmutableList<AutoLinkSuggestion>?> =
        combine(_autoLinkIndex, fileTakesSuggestions) { index, takes -> index.takeIf { takes } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Eager load for the typing suggester; a no-op unless Linked Notes suggestions are running. */
    fun loadAutoLinkIndex() {
        viewModelScope.launch {
            val scope = suggestionScope.first() ?: return@launch
            _autoLinkIndex.value = fetchAutoLinkIndex(scope)
        }
    }

    private suspend fun fetchAutoLinkIndex(
        scope: LinkedNotesScope? = null,
    ): ImmutableList<AutoLinkSuggestion> {
        val s = scope ?: suggestionScope.first() ?: return persistentListOf()
        return database.headingOutlines.snapshot().autoLinkIndex(s)
    }

    // Property-key suggestions: how often the vault uses each drawer key, loaded
    // when a property key is first typed (rememberPropertyKeySuggestions), not on
    // open. Cached vault-wide in HeadingOutlineCache, so a reload is a map lookup
    // unless the index changed. Not settings-gated.
    private val _propertyKeyCounts = MutableStateFlow<Map<String, Int>>(emptyMap())
    val propertyKeyCounts: StateFlow<Map<String, Int>> = _propertyKeyCounts
    private var propertyKeyCountsJob: Job? = null

    fun loadPropertyKeyCounts() {
        if (propertyKeyCountsJob?.isActive == true) return
        propertyKeyCountsJob = viewModelScope.launch {
            _propertyKeyCounts.value = database.headingOutlines.propertyKeyCounts()
        }
    }

    // --- selection-triggered roam-node suggestions ---
    // Parallel to the typing-triggered auto-link suggester above: offers to
    // turn a non-collapsed selection into a link to a new or existing roam
    // node. See capture/NodeSuggest.kt.

    /** Roam-kind templates whose title the user actually types (see [hasUserDefinedTitle]).
     *  Empty unless Linked Notes suggestions are running and the file being edited is
     *  inside the linked notes folder: the same gate as the typing-triggered [autoLinkIndex]. */
    val roamNodeSuggestionTemplates: StateFlow<List<CaptureTemplate>> = combine(
        templatesRepository.templates,
        fileTakesSuggestions,
    ) { all, suggestionsActive ->
        if (!suggestionsActive) emptyList()
        // ROAM_NODE only: a suggestion creates a node named by the selection (not a Dailies day).
        else all.filter { it.kind == TemplateKind.ROAM_NODE && it.hasUserDefinedTitle() }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * Selection-triggered chip tap: links [selectedTitle] to an already-existing
     * same-titled node, or expands [template] into a brand-new one. Refreshes
     * [autoLinkIndex] after a create so a second identical selection later in
     * this session hits the match branch instead of duplicating the node.
     */
    suspend fun createOrLinkRoamNode(template: CaptureTemplate, selectedTitle: String): RoamNodeResult? {
        val vault = vaultFlow.value ?: return null
        // The eager load may not have landed yet (or the screen never asked for it);
        // build it now, on the one tap that needs it, so an existing same-titled node still matches.
        val index = autoLinkIndex.value ?: fetchAutoLinkIndex()
        val result = RoamNodeCreator.createOrLink(
            vault, sync, template, selectedTitle, index, LocalDateTime.now(), linkedNotesScope.first(), orgIds,
        )
        if (result is RoamNodeResult.Created) {
            database.headingOutlines.invalidate()
            _autoLinkIndex.value = fetchAutoLinkIndex()
        }
        return result
    }

    fun startLinkPicker() {
        _linkPicker.value = LinkPickerUiState()
        viewModelScope.launch {
            // File names + counts + heading titles come from the Room index; opening
            // and re-parsing every .org file just to list/search them would be
            // O(files) work on every picker open instead of two indexed queries.
            // Cached across opens until the index changes (HeadingOutlineCache).
            val snapshot = database.headingOutlines.snapshot()
            val sortedNotebooks = snapshot.notebooks.sortedBy { it.fileName }
                .map { RefileNotebook(it.fileName, it.noteCount) }
                .toImmutableList()
            val searchIndex = snapshot.linkSearchIndex()
            _linkPicker.update { it?.copy(notebooks = sortedNotebooks, searchIndex = searchIndex) }
        }
    }

    fun linkPickerQueryChange(query: String) {
        _linkPicker.update { it?.copy(query = query) }
    }

    fun linkPickerPickNotebook(fileName: String) {
        viewModelScope.launch {
            val doc = vaultFlow.value?.open(fileName) ?: run {
                showSnack(UiText.res(R.string.location_open_failed, fileName.removeSuffix(".org")), undoable = false)
                return@launch
            }
            _linkPicker.update {
                it?.copy(pickedFile = fileName, pickedDoc = doc, path = persistentListOf(), query = "")
            }
        }
    }

    fun linkPickerDrillInto(line: Int) {
        _linkPicker.update { it?.copy(path = (it.path + line).toImmutableList()) }
    }

    /** Pop one drill level, or return to the notebook list from a file's top level. */
    fun linkPickerBack() {
        _linkPicker.update { r ->
            r ?: return@update r
            if (r.path.isNotEmpty()) r.copy(path = r.path.dropLast(1).toImmutableList())
            else r.copy(pickedFile = null, pickedDoc = null)
        }
    }

    fun linkPickerCancel() {
        _linkPicker.value = null
    }

    /**
     * A tap on a live-search result. A file drills into it, same as picking it
     * from the notebook list; a heading with sub-headings drills into it too
     * (jumping straight past whatever level the search skipped); a leaf heading
     * (no sub-headings) comes back ready to confirm right away instead of
     * drilling into an empty "no sub-headings" screen.
     */
    suspend fun linkPickerSelectSearchResult(item: LinkSearchItem): LinkPickerSearchOutcome {
        val vault = vaultFlow.value ?: return LinkPickerSearchOutcome.Failed
        val cur = _linkPicker.value
        val doc = cur?.takeIf { it.pickedFile == item.fileName }?.pickedDoc ?: vault.open(item.fileName)
        if (doc == null) {
            showSnack(UiText.res(R.string.location_open_failed, item.fileName.removeSuffix(".org")), undoable = false)
            return LinkPickerSearchOutcome.Failed
        }
        return when (item) {
            is LinkFileHit -> {
                _linkPicker.update {
                    it?.copy(pickedFile = item.fileName, pickedDoc = doc, path = persistentListOf(), query = "")
                }
                LinkPickerSearchOutcome.Drilled
            }
            is LinkHeadingHit -> {
                val heading = doc.headlineAtLine(item.lineIndex) ?: run {
                    showSnack(UiText.res(R.string.editor_link_heading_gone), undoable = false)
                    return LinkPickerSearchOutcome.Failed
                }
                if (doc.hasDescendants(heading)) {
                    val ancestry = generateSequence(heading, doc::parent).toList().asReversed()
                        .map { it.lineIndex }
                        .toImmutableList()
                    _linkPicker.update {
                        it?.copy(pickedFile = item.fileName, pickedDoc = doc, path = ancestry, query = "")
                    }
                    LinkPickerSearchOutcome.Drilled
                } else {
                    _linkPicker.update { it?.copy(pickedFile = item.fileName, pickedDoc = doc, query = "") }
                    LinkPickerSearchOutcome.ReadyToConfirm(doc, item.fileName, heading)
                }
            }
        }
    }

    companion object {
        val Factory = factory {
            EditorViewModel(
                it.vault, it.syncManager, it.database, it.settingsRepository, it.keywords, it.dispatchers,
                it.templatesRepository,
                attachFollow = it.attachmentFollow,
                attachDirMoves = it.attachDirMoves,
                attachmentLifecycle = it::attachmentLifecycle,
                orgIds = it.orgIdAllocator::next,
                clockService = it.clockService,
                appLifecycle = ProcessLifecycleOwner.get().lifecycle,
                linkedNotesScope = it.linkedNotesScopeSource.scope,
                changedBySync = it.changedBySync,
            )
        }
    }
}

/** Attach dir changes found by an explicit save, and what to do once the user taps OK. */
data class AttachDirNotice(
    val changes: List<AttachDirChange>,
    val then: () -> Unit,
    /** OK was tapped: files are moving. */
    val busy: Boolean = false,
)

/**
 * Where [span] (lines of [before]) sits in [after], when the change between
 * them, found as the run between their common prefix and suffix, lies wholly
 * before or after it: shifted by the line count change when before, the same
 * when after. Null when the change touched [span], so its lines aren't the ones
 * it had.
 */
internal fun rebaseSpanAfterWrite(before: List<String>, after: List<String>, span: IntRange): IntRange? {
    if (span.isEmpty() || span.last >= before.size) return null
    val max = minOf(before.size, after.size)
    var prefix = 0
    while (prefix < max && before[prefix] == after[prefix]) prefix++
    var suffix = 0
    while (suffix < max - prefix && before[before.size - 1 - suffix] == after[after.size - 1 - suffix]) suffix++
    if (prefix == before.size && prefix == after.size) return span
    val changedEnd = before.size - suffix // exclusive, in [before]
    val moved = when {
        changedEnd <= span.first -> span.first + (after.size - before.size)..span.last + (after.size - before.size)
        prefix > span.last -> span
        else -> return null
    }
    // The run found may not be the edit itself when lines repeat; only trust it
    // when the span's lines really are where it says.
    return moved.takeIf { it.last < after.size && after.subList(it.first, it.last + 1) == before.subList(span.first, span.last + 1) }
}

/** [patchBufferForEdit]'s result: the new buffer and the file lines it now occupies. */
internal data class BufferPatch(val buffer: String, val start: Int, val count: Int)

/**
 * [buffer] (a run of [oldFile]'s lines) as it reads in [newFile], where
 * [newFile] is [oldFile] with lines changed in place and, per
 * [insertions] entry (old line, count), that many lines inserted right after
 * the old line. An insertion after a buffer line lands in the buffer. [hint]
 * picks the buffer's place when its lines appear more than once. Null when the
 * buffer can't be placed.
 */
internal fun patchBufferForEdit(
    buffer: String,
    oldFile: List<String>,
    newFile: List<String>,
    insertions: List<Pair<Int, Int>>,
    hint: Int? = null,
): BufferPatch? {
    val lines = buffer.split("\n")
    // A trailing newline leaves an empty last element that needn't match.
    val trailing = lines.size > 1 && lines.last().isEmpty()
    val n = if (trailing) lines.size - 1 else lines.size
    fun fits(k: Int) = k >= 0 && k + n <= oldFile.size && (0 until n).all { lines[it] == oldFile[k + it] }
    val k = hint?.takeIf(::fits) ?: (0..(oldFile.size - n)).firstOrNull(::fits) ?: return null
    val start = k + insertions.filter { (at, _) -> at < k }.sumOf { it.second }
    val count = n + insertions.filter { (at, _) -> at in k until k + n }.sumOf { it.second }
    if (start + count > newFile.size) return null
    val out = newFile.subList(start, start + count).joinToString("\n")
    return BufferPatch(if (trailing) out + "\n" else out, start, count)
}

/** The [lines] [span] covers; empty for an empty span. */
private fun linesIn(lines: List<String>, span: IntRange): List<String> =
    if (span.isEmpty()) emptyList() else lines.subList(span.first, span.last + 1)
