package com.rrajath.grove.ui.capture

import kotlinx.collections.immutable.persistentListOf
import com.rrajath.grove.clock.ClockFix
import com.rrajath.grove.clock.ClockId
import com.rrajath.grove.clock.ClockResult
import com.rrajath.grove.clock.ClockService
import com.rrajath.grove.org.CookieRecount
import com.rrajath.grove.org.runningClock
import com.rrajath.grove.ui.clock.ClockAction
import com.rrajath.grove.ui.clock.ClockActions
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.rrajath.grove.AppDispatchers
import com.rrajath.grove.R
import com.rrajath.grove.attach.AttachFileContext
import com.rrajath.grove.attach.AttachMoveOutcome
import com.rrajath.grove.attach.AttachOwner
import com.rrajath.grove.attach.applyMoveOutcomeText
import com.rrajath.grove.attach.fileOwner
import com.rrajath.grove.attach.ownerOf
import com.rrajath.grove.attach.relocateOwner
import com.rrajath.grove.attach.withAttachTag
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.capture.CaptureContext
import com.rrajath.grove.capture.CaptureInserter
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.CaptureWriter
import com.rrajath.grove.capture.RoamFileId
import com.rrajath.grove.capture.RoamHead
import com.rrajath.grove.capture.withLinkedNotesFolders
import com.rrajath.grove.capture.forPicker
import com.rrajath.grove.linkednotes.LinkedNotesFeatures
import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.capture.RoamNodeCreator
import com.rrajath.grove.capture.RoamNodeResult
import com.rrajath.grove.capture.TemplateKind
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.capture.TemplatesRepository
import com.rrajath.grove.capture.hasUserDefinedTitle
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.org.OrgMutations
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.settings.SettingsSource
import com.rrajath.grove.sync.SyncTrigger
import com.rrajath.grove.ui.editor.AddedHeadingMarks
import com.rrajath.grove.ui.editor.AutoLinkSuggestion
import com.rrajath.grove.ui.editor.DiskHeadingMarks
import com.rrajath.grove.ui.editor.LinkPickerController
import com.rrajath.grove.ui.editor.autoLinkIndex
import com.rrajath.grove.ui.util.UiText
import com.rrajath.grove.ui.vault.sortedFolderDirs
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.vault.VaultProvider
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import com.rrajath.grove.ui.vault.IgnoredTarget
import java.time.LocalDate
import java.time.LocalDateTime

sealed class SaveState {
    data object Idle : SaveState()
    data object Saving : SaveState()
    /** [ignored]: the ignore rules hide [filePath], so it won't show in the app's lists. */
    data class Saved(val filePath: String, val ignored: Boolean = false) : SaveState()
    data class Failed(val message: UiText) : SaveState()
}

class CaptureViewModel(
    private val templatesRepository: TemplatesRepository,
    private val database: GroveDatabase,
    private val sync: SyncTrigger,
    private val vaultFlow: StateFlow<Vault?>,
    private val settings: SettingsSource,
    private val dispatchers: AppDispatchers,
    /** A fresh vault-unique `:ID:` ([com.rrajath.grove.org.OrgIdAllocator] in the app). */
    private val orgIds: suspend () -> String = { com.rrajath.grove.org.newOrgId() },
    /** Clocking in the draft; null leaves Capture without clock actions. */
    private val clockService: ClockService? = null,
    /** Which files take part in linked notes ([com.rrajath.grove.linkednotes.LinkedNotesScopeSource] in the app). */
    private val linkedNotesScope: Flow<LinkedNotesScope> = flowOf(LinkedNotesScope.Off),
) : ViewModel() {

    // --- clocking (draft only) ---

    /** The switch and resolve dialogs a clock-in from the draft waits on; shown by `ClockDialogsHost`. */
    val clockActions = ClockActions()

    private val _messages = MutableSharedFlow<UiText>(extraBufferCapacity = 4)

    /** What to tell the user after a clock action on the draft or a failed link pick, shown as a toast. */
    val messages: SharedFlow<UiText> = _messages

    /** The toolbar's `[[]]` long-press picker. */
    val linkPicker = LinkPickerController(viewModelScope, vaultFlow, database) { _messages.tryEmit(it) }

    /** Whether Capture offers clock actions at all. */
    val clocking: Boolean get() = clockService != null

    /**
     * Clock in on the draft's heading, in the draft only: it's written when the
     * capture is. A clock running anywhere in the vault is closed on disk once
     * the switch (or resolve) dialog is answered. [draft] reads the field now;
     * [replace] swaps its text for the result when it still reads `from`.
     */
    fun clockInDraft(
        draft: () -> OrgDocument,
        replace: (from: String, to: String) -> Boolean,
        fixes: Map<ClockId, ClockFix> = emptyMap(),
        switchConfirmed: Boolean = false,
    ) {
        val service = clockService ?: return
        viewModelScope.launch {
            val doc = draft()
            val h = doc.headlines.firstOrNull() ?: return@launch
            val result = service.clockInBuffer(null, doc, h.lineIndex, fixes, switchConfirmed)
            if (clockActions.offer(result, h.title) { f, confirmed -> clockInDraft(draft, replace, f, confirmed) }) return@launch
            finishDraftClock(doc.text, result, ClockAction.IN, replace)
        }
    }

    /** Clock out the draft heading's running clock, in the draft only. */
    fun clockOutDraft(draft: () -> OrgDocument, replace: (from: String, to: String) -> Boolean) {
        val service = clockService ?: return
        viewModelScope.launch {
            val doc = draft()
            val h = doc.headlines.firstOrNull() ?: return@launch
            val start = doc.runningClock(h)?.start ?: return@launch
            val text = service.clockOutBuffer(doc, h.lineIndex)
            val minutes = ClockActions.loggedMinutes(text, doc.keywords, start)
            finishDraftClock(doc.text, ClockActions.bufferResult(text), ClockAction.OUT, replace, minutes)
        }
    }

    /** Cancel the draft heading's running clock, in the draft only. */
    fun cancelClockDraft(draft: () -> OrgDocument, replace: (from: String, to: String) -> Boolean) {
        val service = clockService ?: return
        val doc = draft()
        val h = doc.headlines.firstOrNull() ?: return
        finishDraftClock(doc.text, ClockActions.bufferResult(service.cancelBuffer(doc, h.lineIndex)), ClockAction.CANCEL, replace)
    }

    private fun finishDraftClock(
        from: String,
        result: ClockResult,
        action: ClockAction,
        replace: (from: String, to: String) -> Boolean,
        minutes: Int? = null,
    ) {
        val buffer = (result as? ClockResult.Done)?.buffer
        val applied = buffer == null || buffer == from || replace(from, buffer)
        val message = if (applied) ClockActions.message(action, result, minutes) else ClockActions.message(action, ClockResult.NotFound)
        message?.let { _messages.tryEmit(it) }
    }

    /**
     * The templates as captured with, folders resolved to vault paths inside the linked
     * notes folder ([withLinkedNotesFolders]): a node template's own folder, and for a
     * Dailies template the current Settings § Linked Notes Dailies location, never the
     * folder stored with it.
     */
    private val captureTemplates: Flow<List<CaptureTemplate>> = combine(
        templatesRepository.templates,
        settings.settings.map { it.orgRoamDailiesDirectory }.distinctUntilChanged(),
        linkedNotesScope,
    ) { all, dailiesDirectory, scope -> all.withLinkedNotesFolders(scope, dailiesDirectory) }

    val templates: StateFlow<List<CaptureTemplate>> = captureTemplates
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * Whether Settings § Linked Notes has a Dailies location. While it doesn't, a capture
     * with a Dailies template asks for one and writes nothing (the save paths check it
     * again, so a stale value here can never write).
     */
    val dailiesLocationSet: StateFlow<Boolean> = settings.settings
        .map { it.orgRoamDailiesDirectory != null }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    /**
     * [templates] the picker offers: node templates only while the linked notes folder is
     * picked, Dailies templates only while the Dailies location is set too.
     */
    val pickerTemplates: StateFlow<List<CaptureTemplate>> = combine(
        captureTemplates,
        settings.settings,
        linkedNotesScope,
    ) { all, s, scope ->
        all.forPicker(LinkedNotesFeatures.of(scope, s))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _saveState = MutableStateFlow<SaveState>(SaveState.Idle)
    val saveState: StateFlow<SaveState> = _saveState

    // Snapshot for the metadata sheet's tag autocomplete, loaded once per screen
    // visit (same as EditorViewModel.load), not kept live: a capture draft is
    // short-lived, so a tag added by another edit mid-capture is not worth the
    // cost of a reactive query here.
    private val _allTags = MutableStateFlow<List<String>>(emptyList())
    val allTags: StateFlow<List<String>> = _allTags

    init {
        viewModelScope.launch {
            _allTags.value = database.indexDao().allTagStrings()
                .flatMap { it.split(':') }
                .filter { it.isNotEmpty() }
                .distinct()
                .sorted()
        }
    }

    // Inline auto-link suggester (Settings § Linked Notes): the same node index
    // as EditorViewModel.loadAutoLinkIndex, loaded once when the capture screen
    // opens. Null while loading, and whenever the draft's target folder is
    // outside the linked notes folder: suggestions only run inside it.
    private val _autoLinkIndex = MutableStateFlow<ImmutableList<AutoLinkSuggestion>?>(null)

    /** Vault-relative folder the draft's file will be created in; null until [loadAutoLinkIndex]. */
    private val suggestionFolder = MutableStateFlow<String?>(null)

    /** The scope while Settings § Linked Notes suggestions are running, else null. */
    private val suggestionScope: Flow<LinkedNotesScope?> =
        combine(settings.settings, linkedNotesScope) { s, scope ->
            scope.takeIf { LinkedNotesFeatures.of(scope, s).suggestions }
        }.distinctUntilChanged()

    /** Whether the draft takes link suggestions: suggestions running and its target folder in scope. */
    private val targetTakesSuggestions: Flow<Boolean> =
        combine(suggestionScope, suggestionFolder) { scope, folder ->
            scope != null && folder != null && scope.folderInScope(folder)
        }.distinctUntilChanged()

    val autoLinkIndex: StateFlow<ImmutableList<AutoLinkSuggestion>?> =
        combine(_autoLinkIndex, targetTakesSuggestions) { index, takes -> index.takeIf { takes } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * Eager load for the typing suggester while capturing with [template] (a node or
     * Dailies template). A no-op unless Linked Notes suggestions are running.
     */
    fun loadAutoLinkIndex(template: CaptureTemplate) {
        suggestionFolder.value = template.roamDirectory.trim('/')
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

    // Selection-triggered roam-node suggestions inside a Roam-kind capture
    // draft -- same mechanism as EditorViewModel's, see capture/NodeSuggest.kt.

    /** Roam-kind templates whose title the user actually types (see [hasUserDefinedTitle]).
     *  Empty unless Linked Notes suggestions are running and the draft's target folder is
     *  inside the linked notes folder: the same gate as the typing-triggered [autoLinkIndex]. */
    val roamNodeSuggestionTemplates: StateFlow<List<CaptureTemplate>> = combine(
        templatesRepository.templates,
        targetTakesSuggestions,
    ) { all, suggestionsActive ->
        if (!suggestionsActive) emptyList()
        // ROAM_NODE only, not isFilePerTarget: a suggestion creates a node named by the
        // selected text, which a Dailies template (named by date) can't do.
        else all.filter { it.kind == TemplateKind.ROAM_NODE && it.hasUserDefinedTitle() }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Selection-triggered chip tap inside the capture draft; see EditorViewModel.createOrLinkRoamNode. */
    suspend fun createOrLinkRoamNode(template: CaptureTemplate, selectedTitle: String): RoamNodeResult? {
        val vault = vaultFlow.value ?: return null
        // See EditorViewModel.createOrLinkRoamNode: built on demand if the eager load hasn't landed.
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

    fun template(id: String): CaptureTemplate? = templates.value.firstOrNull { it.id == id }

    // Tracks the currently autosaved draft (if any) so the next autosave or the
    // final Save replaces it in place instead of inserting a duplicate copy.
    private var draftInsertion: CaptureInserter.Insertion? = null

    /**
     * Set once an explicit Save wrote the capture. Later autosaves are dropped:
     * the screen can stay open after Save (the attach-folder notice), and an
     * autosave then would find no tracked draft and insert a second copy.
     */
    private var committed = false

    // Draft writes are read-modify-write over the whole target file and are
    // triggered from two places (the 5s idle autosave and the Save button), so
    // they must not interleave: the loser would re-insert against a stale
    // `draftInsertion` and leave a duplicate entry behind.
    private val writeMutex = Mutex()

    /**
     * Insert [entryText] into the template's target file, creating the file
     * if it doesn't exist yet. [bodyOnly]: see [CaptureInserter.isBodyOnly].
     */
    fun save(template: CaptureTemplate, entryText: String, context: CaptureContext, bodyOnly: Boolean = false) {
        if (entryText.isBlank()) {
            _saveState.value = SaveState.Failed(UiText.res(R.string.capture_nothing_to_save))
            return
        }
        _saveState.value = SaveState.Saving
        viewModelScope.launch {
            try {
                val (fileName, newText) = writeMutex.withLock {
                    upsertEntry(template, entryText, context, bodyOnly).also {
                        draftInsertion = null
                        committed = true
                    }
                }
                sync.requestReindex(fileName, newText, "capture saved")
                _saveState.value = SaveState.Saved(fileName, IgnoredTarget.isIgnored(vaultFlow.value, fileName))
            } catch (e: Exception) {
                _saveState.value = SaveState.Failed(failureText(e))
            }
        }
    }

    /**
     * Silently persist the in-progress capture so it survives the app being
     * killed mid-edit. Replaces the previous autosave in place (never
     * duplicates it) by stripping it out before re-inserting.
     */
    fun autosave(template: CaptureTemplate, entryText: String, context: CaptureContext, bodyOnly: Boolean = false) {
        if (entryText.isBlank()) return
        viewModelScope.launch {
            try {
                writeMutex.withLock { if (!committed) upsertEntry(template, entryText, context, bodyOnly) }
            } catch (_: Exception) {
                // Best-effort: a failed autosave just waits for the next tick
                // or the explicit Save tap, which surfaces errors to the user.
            }
        }
    }

    /** Remove a draft this session autosaved, e.g. when the user discards the capture. */
    fun discardDraft(template: CaptureTemplate) {
        val prev = draftInsertion ?: return
        draftInsertion = null
        viewModelScope.launch {
            writeMutex.withLock {
                val vault = vaultFlow.value ?: return@withLock
                val newText = vault.withWriteLock {
                    // The vault's parse, so the recount counts with its keywords; all CPU work off Main.
                    val doc = withContext(dispatchers.default) { vault.open(template.targetFile) }
                        ?: return@withLock
                    withContext(dispatchers.default) {
                        CookieRecount.recount(doc, CaptureInserter.removeInsertion(doc.text, prev))
                    }.also { vault.save(template.targetFile, it) }
                }
                sync.requestReindex(template.targetFile, newText, "capture discarded")
            }
        }
    }

    /**
     * Capture discard with "Also delete attachments": takes back the file-level
     * `:ID:` [addFileId] wrote into [path], dropping the drawer too when that
     * leaves it empty. Left alone when the file's ID is no longer [id].
     */
    fun removeAddedFileId(path: String, id: String) {
        viewModelScope.launch {
            writeMutex.withLock {
                val vault = vaultFlow.value ?: return@withLock
                val newText = vault.withWriteLock {
                    withContext(dispatchers.default) {
                        val text = vault.open(path)?.text ?: return@withContext null
                        withoutFileId(text, id)?.also { vault.save(path, it) }
                    }
                } ?: return@withLock
                sync.requestReindex(path, newText, "capture discarded")
            }
        }
    }

    /**
     * Gives [path] a file-level `:ID:` for an attach that fell back to the
     * capture's target file (no heading in the snippet). Runs under the draft
     * lock and shifts the autosaved draft's line offsets by the lines the drawer
     * added, so the next autosave still replaces the draft in place. True when
     * the file has an ID afterwards; false when it doesn't exist.
     */
    suspend fun addFileId(path: String, id: String): Boolean = writeMutex.withLock {
        val vault = vaultFlow.value ?: return@withLock false
        val saved = vault.withWriteLock {
            withContext(dispatchers.default) {
                val text = vault.open(path)?.text ?: return@withContext null
                val doc = OrgParser.parse(text)
                if (doc.fileOwner().id != null) return@withContext text to text
                val newText = OrgMutations.upsertFileProperty(doc, "ID", id)
                vault.save(path, newText)
                text to newText
            }
        } ?: return@withLock false
        val (old, new) = saved
        if (old != new) {
            val shift = shiftForEdit(old, new)
            draftInsertion = draftInsertion?.let(shift)
            roamDraft = roamDraft?.let { d ->
                if (d.path == path && d.insertion != null) d.copy(insertion = shift(d.insertion)) else d
            }
            sync.requestReindex(path, new, "attach file id")
        }
        true
    }

    /**
     * For attach: the template's target file with [entryText] inserted where
     * [save] would put it (replacing this session's autosaved draft), so owners
     * resolve against the whole file. Null when the file can't be read or the
     * target heading isn't there.
     */
    suspend fun attachFileContext(
        template: CaptureTemplate,
        entryText: String,
        context: CaptureContext,
        bodyOnly: Boolean,
    ): AttachFileContext? = writeMutex.withLock {
        val vault = vaultFlow.value ?: return@withLock null
        withContext(dispatchers.default) {
            val currentText = vault.open(template.targetFile)?.text ?: ""
            val baseText = draftInsertion?.let { CaptureInserter.removeInsertion(currentText, it) } ?: currentText
            val insertion = runCatching {
                CaptureInserter.insert(
                    baseText, template.location, entryText, LocalDate.from(context.now), bodyOnly = bodyOnly,
                    emptyLinesBefore = template.emptyLinesBefore, emptyLinesAfter = template.emptyLinesAfter,
                )
            }.getOrNull() ?: return@withContext null
            val start = insertion.insertedAtLine
            AttachFileContext(insertion.newText, start until start + maxOf(1, insertion.entryLineCount), placed = true)
        }
    }

    /**
     * For a body-only capture's attach, whose text goes into a heading that isn't
     * in the field: gives that heading [owner] (re-found in [path] by `:ID:`, then
     * title path) the `:ID:` [id] when it has none, and the attachment [tag] when
     * non-blank and missing. Shifts the autosaved draft like [addFileId]. Returns
     * what it wrote; null when the heading or file is gone.
     */
    suspend fun markAttachHeading(path: String, owner: AttachOwner.Heading, id: String?, tag: String): DiskHeadingMarks? =
        writeMutex.withLock {
            val vault = vaultFlow.value ?: return@withLock null
            val saved = vault.withWriteLock {
                withContext(dispatchers.default) {
                    val text = vault.open(path)?.text ?: return@withContext null
                    val doc = OrgParser.parse(text)
                    val found = relocateOwner(doc, owner) as? AttachOwner.Heading ?: return@withContext null
                    val h = doc.headlines.first { it.lineIndex == found.lineIndex }
                    val addId = id.takeIf { found.id == null }
                    val withId = addId?.let { OrgMutations.upsertProperty(doc, h, "ID", it) } ?: text
                    val withTag = withAttachTag(withId, found.lineIndex, tag)
                    val newText = withTag ?: withId
                    if (newText != text) vault.save(path, newText)
                    Triple(text, newText, DiskHeadingMarks(addId, tag.trim().takeIf { withTag != null }))
                }
            } ?: return@withLock null
            val (old, new, marks) = saved
            if (old != new) {
                draftInsertion = draftInsertion?.let(shiftForEdit(old, new))
                sync.requestReindex(path, new, "attach heading marks")
            }
            marks
        }

    /** Capture discard with "Also delete attachments": takes back what [markAttachHeading] wrote. */
    fun removeAddedHeadingMarks(path: String, added: AddedHeadingMarks) {
        viewModelScope.launch {
            writeMutex.withLock {
                val vault = vaultFlow.value ?: return@withLock
                val newText = vault.withWriteLock {
                    withContext(dispatchers.default) {
                        val text = vault.open(path)?.text ?: return@withContext null
                        withoutHeadingMarks(text, added)?.also { vault.save(path, it) }
                    }
                } ?: return@withLock
                sync.requestReindex(path, newText, "capture discarded")
            }
        }
    }

    /**
     * After a dir move: points renamed attachments' links at their new names in
     * the saved [path] and writes any new heading `:ID:` (see [AttachMoveOutcome]).
     */
    suspend fun renameLinksAfterMove(path: String, outcome: AttachMoveOutcome) = writeMutex.withLock {
        val vault = vaultFlow.value ?: return@withLock
        val newText = vault.withWriteLock {
            val doc = withContext(dispatchers.default) { vault.open(path) } ?: return@withLock
            val newText = applyMoveOutcomeText(doc, outcome).text
            if (newText == doc.text) return@withLock
            vault.save(path, newText)
            newText
        }
        sync.requestReindex(path, newText, "attachment renamed")
    }

    private suspend fun upsertEntry(
        template: CaptureTemplate,
        entryText: String,
        context: CaptureContext,
        bodyOnly: Boolean,
    ): Pair<String, String> {
        val currentSettings = settings.settings.first()
        // Throw rather than set state + return: the caller ([save]) continues
        // running after this returns, and would otherwise overwrite the failure
        // with SaveState.Saved and fire a spurious sync. [save]'s catch turns
        // this back into SaveState.Failed; [autosave] swallows it.
        if (!VaultProvider.isVaultConfigured(currentSettings)) {
            error("No sync folder configured")
        }
        // On a cold start (e.g. launched via app shortcut) the vault may
        // still be initializing even though a folder is configured; await it.
        val vault = vaultFlow.filterNotNull().first()
        // Parsing the target file and splicing the entry into it are pure CPU
        // over the whole document. The idle autosave fires while the user is
        // still typing, so this stays off the main thread: a parse stall there
        // desynchronizes the IME from the text field and swallows keystrokes.
        // The vault lock spans read to save, so a reminder, widget, clock or
        // Agenda write to the same file can't land in between and be dropped.
        // Our own previous draft is stripped first so re-inserting replaces it
        // in place rather than leaving a stale duplicate behind.
        val result = CaptureWriter.upsert(
            vault, template, entryText, LocalDate.from(context.now), bodyOnly, draftInsertion, dispatchers.default,
        )
        draftInsertion = result
        return template.targetFile to result.newText
    }

    // --- Roam node and Dailies capture (CaptureTemplate.isFilePerTarget) ---
    //
    // entryText is the full expanded newFileTemplate draft (head + body); the
    // target path is computed by the screen from the draft's live #+title:
    // line, not fixed like template.targetFile, so it's passed in resolved.
    // The file-level :ID: drawer is never part of the draft: it's added here,
    // with context.id, to a new file and to an existing file that lacks one.

    private data class RoamDraft(
        val path: String,
        val insertion: CaptureInserter.Insertion?,
        /** True once this session created [path] fresh and owns its whole content. */
        val ownedNewFile: Boolean,
    )

    private var roamDraft: RoamDraft? = null

    /**
     * Writes [fullDraftText] (plus its `:ID:` drawer) to a brand-new [resolvedPath], or — an
     * existing file, e.g. a second capture into today's daily note — strips
     * its head (properties drawer + preamble) and adds just the body, same as
     * [upsertEntry]'s insert-and-track mechanism. A Dailies [template] places
     * that body at its Insert at end with its empty lines
     * ([CaptureInserter.insertVerbatim]); anything else appends it at the bottom.
     */
    fun saveRoam(
        resolvedPath: String,
        fullDraftText: String,
        context: CaptureContext,
        template: CaptureTemplate? = null,
    ) {
        if (fullDraftText.isBlank()) {
            _saveState.value = SaveState.Failed(UiText.res(R.string.capture_nothing_to_save))
            return
        }
        _saveState.value = SaveState.Saving
        viewModelScope.launch {
            try {
                val (fileName, newText) = writeMutex.withLock {
                    upsertRoamEntry(resolvedPath, fullDraftText, context, template).also {
                        roamDraft = null
                        committed = true
                    }
                }
                sync.requestReindex(fileName, newText, "capture saved")
                _saveState.value = SaveState.Saved(fileName, IgnoredTarget.isIgnored(vaultFlow.value, fileName))
            } catch (e: Exception) {
                _saveState.value = SaveState.Failed(failureText(e))
            }
        }
    }

    /** Silent equivalent of [saveRoam], mirroring [autosave]. */
    fun autosaveRoam(
        resolvedPath: String,
        fullDraftText: String,
        context: CaptureContext,
        template: CaptureTemplate? = null,
    ) {
        if (fullDraftText.isBlank()) return
        viewModelScope.launch {
            try {
                writeMutex.withLock { if (!committed) upsertRoamEntry(resolvedPath, fullDraftText, context, template) }
            } catch (_: Exception) {
                // Best-effort, same rationale as autosave().
            }
        }
    }

    /**
     * Remove a Roam draft this session autosaved: deletes a freshly-created
     * file outright, or strips just the tracked insertion out of a
     * pre-existing one. A no-op if [resolvedPath] no longer matches what was
     * last autosaved (e.g. the title changed since) — same accepted gap as
     * the stray-file risk already noted for a mid-edit title change.
     */
    fun discardRoamDraft(resolvedPath: String) {
        val prev = roamDraft ?: return
        if (prev.path != resolvedPath) return
        roamDraft = null
        viewModelScope.launch {
            writeMutex.withLock {
                val vault = vaultFlow.value ?: return@withLock
                if (prev.ownedNewFile) {
                    if (vault.withWriteLock { withContext(dispatchers.default) { vault.deleteNotebook(resolvedPath) } }) {
                        database.indexDao().removeNotebook(resolvedPath)
                    }
                    sync.requestSync("capture discarded")
                } else {
                    val insertion = prev.insertion ?: return@withLock
                    val newText = vault.withWriteLock {
                        val doc = withContext(dispatchers.default) { vault.open(resolvedPath) }
                            ?: return@withLock
                        withContext(dispatchers.default) {
                            CookieRecount.recount(doc, CaptureInserter.removeInsertion(doc.text, insertion))
                        }.also { vault.save(resolvedPath, it) }
                    }
                    sync.requestReindex(resolvedPath, newText, "capture discarded")
                }
            }
        }
    }

    private suspend fun upsertRoamEntry(
        resolvedPath: String,
        fullDraftText: String,
        context: CaptureContext,
        template: CaptureTemplate?,
    ): Pair<String, String> {
        val currentSettings = settings.current()
        if (!VaultProvider.isVaultConfigured(currentSettings)) {
            error("No sync folder configured")
        }
        if (template?.kind == TemplateKind.DAILY && currentSettings.orgRoamDailiesDirectory == null) {
            throw DailiesLocationNotSet()
        }
        val vault = vaultFlow.filterNotNull().first()
        val prev = roamDraft
        val result = vault.withWriteLock { withContext(dispatchers.default) {
            if (prev != null && prev.path == resolvedPath && prev.ownedNewFile) {
                // Still the same file this session created; it's ours alone,
                // so the freshest draft simply replaces its whole content.
                val before = vault.open(resolvedPath) ?: OrgParser.parse("")
                val text = CookieRecount.recount(before, RoamFileId.withFileId(fullDraftText, context.id))
                vault.save(resolvedPath, text)
                RoamDraft(resolvedPath, null, ownedNewFile = true) to text
            } else if (vault.open(resolvedPath) == null) {
                vault.createNotebook(resolvedPath)
                val text = CookieRecount.recount(OrgParser.parse(""), RoamFileId.withFileId(fullDraftText, context.id))
                vault.save(resolvedPath, text)
                RoamDraft(resolvedPath, null, ownedNewFile = true) to text
            } else {
                val currentText = vault.open(resolvedPath)?.text ?: ""
                val baseText = RoamFileId.ensureFileId(
                    if (prev != null && prev.path == resolvedPath && !prev.ownedNewFile) {
                        prev.insertion?.let { CaptureInserter.removeInsertion(currentText, it) } ?: currentText
                    } else {
                        currentText
                    },
                    context.id,
                )
                // Verbatim, not insert(): the body is plain continuation
                // text/structure the template itself defines, not a new
                // top-level heading entry, so it must not be re-leveled.
                val body = roamBody(fullDraftText)
                val insertion = if (template?.kind == TemplateKind.DAILY) {
                    CaptureInserter.insertVerbatim(
                        baseText, template.location, body,
                        emptyLinesBefore = template.emptyLinesBefore,
                        emptyLinesAfter = template.emptyLinesAfter,
                    )
                } else {
                    CaptureInserter.appendVerbatim(baseText, body)
                }
                val counted = CaptureInserter.recounted(OrgParser.parse(currentText), insertion)
                vault.save(resolvedPath, counted.newText)
                RoamDraft(resolvedPath, counted, ownedNewFile = false) to counted.newText
            }
        } }
        val (draft, savedText) = result
        roamDraft = draft
        return resolvedPath to savedText
    }

    /**
     * Everything after a Roam draft's head (file-level properties drawer +
     * `#+KEY:` preamble lines) — the part that gets appended, not the front
     * matter, when capturing into an already-existing resolved file.
     */
    private fun roamBody(text: String): String = RoamHead.split(text).second

    fun resetSaveState() {
        _saveState.value = SaveState.Idle
    }

    /**
     * Where an "under heading" capture, or a date tree that grows inside a
     * heading, lands: [outline] is the target heading path (ancestors first,
     * the target heading last); [entryLevel] is the depth the captured entry's
     * heading gets, so the editor can show the stars it will be saved with.
     */
    data class TargetInfo(val outline: List<String>, val entryLevel: Int)

    /**
     * The [TargetInfo] of [template]; null when the file or heading doesn't
     * exist, or the target has no heading.
     */
    suspend fun loadTargetInfo(template: CaptureTemplate): TargetInfo? {
        val location = template.location
        if (location !is TargetLocation.UnderHeading &&
            !(location is TargetLocation.Datetree && location.hasHeading)
        ) return null
        val vault = vaultFlow.filterNotNull().first()
        return withContext(dispatchers.default) {
            val doc = vault.open(template.targetFile) ?: return@withContext null
            val target = when (location) {
                is TargetLocation.UnderHeading -> CaptureInserter.findTarget(doc, location)
                is TargetLocation.Datetree -> CaptureInserter.findTarget(doc, location)
                else -> null
            }
            target ?: return@withContext null
            val entryLevel = when (location) {
                is TargetLocation.Datetree -> target.level + CaptureInserter.datetreeDepth(location.treeType) + 1
                else -> target.level + 1
            }
            TargetInfo(CaptureInserter.outlinePath(doc, target), entryLevel)
        }
    }

    /** Whether a Roam capture's resolved [path] already exists, so it appends rather than creates. */
    suspend fun roamFileExists(path: String): Boolean {
        val vault = vaultFlow.filterNotNull().first()
        return withContext(dispatchers.default) { vault.open(path) != null }
    }

    companion object {
        val Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                val app = extras[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]
                        as GroveApplication
                return CaptureViewModel(
                    app.templatesRepository,
                    app.database,
                    app.syncManager,
                    app.vault,
                    app.settingsRepository,
                    app.dispatchers,
                    app.orgIdAllocator::next,
                    app.clockService,
                    app.linkedNotesScopeSource.scope,
                ) as T
            }
        }
    }
}

class TemplatesViewModel(
    private val templatesRepository: TemplatesRepository,
    database: GroveDatabase,
    private val vaultFlow: StateFlow<Vault?>,
    private val dispatchers: AppDispatchers,
) : ViewModel() {

    /**
     * [fileName] parsed, for the editor's heading picker; null when there's
     * no vault yet or the file doesn't exist (a template may target a file
     * its first capture will create).
     */
    suspend fun loadDoc(fileName: String): OrgDocument? {
        if (fileName.isBlank()) return null
        val vault = vaultFlow.value ?: return null
        // A half-typed name can be invalid; that just means "no file" here.
        return withContext(dispatchers.default) { runCatching { vault.open(fileName) }.getOrNull() }
    }

    val templates: StateFlow<List<CaptureTemplate>> = templatesRepository.templates
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Existing vault notebook file names, for the target-file picker dropdown. */
    val notebooks: StateFlow<List<String>> = database.indexDao().notebookFileNamesFlow()
        .distinctUntilChanged()
        .map { it.sorted() }
        .flowOn(dispatchers.default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Existing vault directories, for a Roam template's directory field. */
    val directories: StateFlow<List<String>> = database.indexDao().notebookFileNamesFlow()
        .distinctUntilChanged()
        .map(::sortedFolderDirs)
        .flowOn(dispatchers.default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // The editor pops right after Save, clearing this ViewModel; NonCancellable lets the
    // DataStore write finish instead of being dropped mid-flight.
    fun upsert(template: CaptureTemplate) = persist { templatesRepository.upsert(template) }

    fun delete(id: String) = persist { templatesRepository.delete(id) }

    fun move(id: String, delta: Int) = persist { templatesRepository.move(id, delta) }

    private fun persist(write: suspend () -> Unit) =
        viewModelScope.launch { withContext(NonCancellable) { write() } }

    fun newId(): String = TemplatesRepository.newId()

    companion object {
        val Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                val app = extras[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]
                        as GroveApplication
                return TemplatesViewModel(app.templatesRepository, app.database, app.vault, app.dispatchers) as T
            }
        }
    }
}

/**
 * For an edit that only inserted lines (a new `:ID:` line or drawer): moves an
 * insertion at or below the first changed line down by the lines added.
 */
internal fun shiftForEdit(old: String, new: String): (CaptureInserter.Insertion) -> CaptureInserter.Insertion {
    val a = old.split("\n")
    val b = new.split("\n")
    val firstChanged = a.indices.firstOrNull { it >= b.size || a[it] != b[it] } ?: a.size
    val delta = b.size - a.size
    return { ins -> if (ins.insertedAtLine >= firstChanged) ins.copy(insertedAtLine = ins.insertedAtLine + delta) else ins }
}

/**
 * [text] without its file-level `:ID: [id]` line, and without the whole drawer
 * when no other property is left in it. Null when the file-level drawer
 * doesn't hold that ID.
 */
internal fun withoutFileId(text: String, id: String): String? {
    val doc = OrgParser.parse(text)
    return withoutIdIn(doc, OrgMutations.fileDrawerRange(doc) ?: return null, id)
}

/** [text] without the heading `:ID: [id]` (and its drawer when that empties it); null when no heading has it. */
internal fun withoutHeadingId(text: String, id: String): String? {
    val doc = OrgParser.parse(text)
    val h = doc.headlines.firstOrNull { doc.ownerOf(it).id == id } ?: return null
    return withoutIdIn(doc, OrgMutations.headingDrawerRange(doc, h, ":PROPERTIES:") ?: return null, id)
}

/**
 * [text] without the [added] marks: the heading's attachment tag and its `:ID:`
 * (with the drawer when that empties it). The heading is found by that `:ID:`,
 * else by [AddedHeadingMarks.owner]. Null when nothing was left to take back.
 */
internal fun withoutHeadingMarks(text: String, added: AddedHeadingMarks): String? {
    val doc = OrgParser.parse(text)
    val id = added.marks.id
    val line = id?.let { i -> doc.headlines.firstOrNull { doc.ownerOf(it).id == i }?.lineIndex }
        ?: (relocateOwner(doc, added.owner) as? AttachOwner.Heading)?.lineIndex
        ?: return null
    val h = doc.headlines.first { it.lineIndex == line }
    val tag = added.marks.tag
    val untagged = if (tag != null && tag in h.tags) OrgMutations.setTags(doc, h, h.tags - tag) else text
    val out = id?.let { withoutHeadingId(untagged, it) } ?: untagged
    return out.takeIf { it != text }
}

private fun withoutIdIn(doc: OrgDocument, range: IntRange, id: String): String? {
    val lines = doc.lines
    val idLine = (range.first + 1 until range.last).firstOrNull {
        lines[it].trim().let { l -> l.startsWith(":ID:", ignoreCase = true) && l.substring(4).trim() == id }
    } ?: return null
    val othersLeft = (range.first + 1 until range.last).any { it != idLine && lines[it].isNotBlank() }
    val drop = if (othersLeft) idLine..idLine else range
    return lines.filterIndexed { i, _ -> i !in drop }.joinToString("\n")
}

/** A save failure as shown under the capture editor: a known reason, else the exception's own message. */
/** A Dailies capture while Settings § Linked Notes has no Dailies location: nothing is written. */
internal class DailiesLocationNotSet : IllegalStateException("Dailies location not set") // i18n: never shown, see failureText

internal fun failureText(e: Exception): UiText =
    (e as? DailiesLocationNotSet)?.let { UiText.res(R.string.capture_dailies_location_not_set) }
        ?: (e as? CaptureInserter.CaptureTargetNotFound)?.text
        ?: e.message?.let(UiText::raw)
        ?: UiText.res(R.string.capture_failed)
