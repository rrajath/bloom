package com.rrajath.grove.ui.vault

import android.content.Intent
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.rrajath.grove.AppDispatchers
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.R
import com.rrajath.grove.attach.AttachConfig
import com.rrajath.grove.attach.AttachmentBase
import com.rrajath.grove.attach.AttachmentFiles
import com.rrajath.grove.attach.AttachmentFollow
import com.rrajath.grove.attach.AttachmentIntents
import com.rrajath.grove.attach.AttachmentInventory
import com.rrajath.grove.attach.AttachmentLifecycle
import com.rrajath.grove.attach.AttachmentLink
import com.rrajath.grove.attach.AttachmentLookup
import com.rrajath.grove.attach.DirPin
import com.rrajath.grove.attach.FileRewrite
import com.rrajath.grove.attach.FollowAction
import com.rrajath.grove.attach.LocalAttachment
import com.rrajath.grove.attach.attachDirLabel
import com.rrajath.grove.attach.notebookMoveMessage
import com.rrajath.grove.attach.orgIdsIn
import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.clock.ClockFix
import com.rrajath.grove.org.CookieRecount
import com.rrajath.grove.org.StatisticsCookies
import com.rrajath.grove.org.sameTitle
import com.rrajath.grove.org.sameTitleAs
import com.rrajath.grove.sync.ConflictSource
import com.rrajath.grove.sync.RemoteConflicts
import com.rrajath.grove.ui.clock.ClockAction
import com.rrajath.grove.ui.clock.ClockActions
import com.rrajath.grove.clock.ClockResult
import com.rrajath.grove.clock.ClockService
import com.rrajath.grove.clock.ClockId
import com.rrajath.grove.clock.RunningClock
import com.rrajath.grove.data.FavoriteNote
import com.rrajath.grove.data.FavoritesRepository
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.data.NoteKey
import com.rrajath.grove.data.matches
import com.rrajath.grove.org.AdvancedPlanning
import com.rrajath.grove.org.ArchiveLocation
import com.rrajath.grove.org.ArchiveTarget
import com.rrajath.grove.org.INTRO_LINE_INDEX
import com.rrajath.grove.org.LineDiff
import com.rrajath.grove.org.LocalDates
import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.org.OrgHeadline
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.org.OrgLinkParser
import com.rrajath.grove.org.OrgLinkTarget
import com.rrajath.grove.org.OrgMutations
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.org.headingRemap
import com.rrajath.grove.org.OrgTimestamp
import com.rrajath.grove.org.PlanningDates
import com.rrajath.grove.org.clocks
import com.rrajath.grove.org.runningClock
import com.rrajath.grove.org.warmClockCaches
import com.rrajath.grove.org.advancedRepeatingPlanning
import com.rrajath.grove.org.nextRepeatOccurrence
import com.rrajath.grove.settings.NotebookDisplayNameMode
import com.rrajath.grove.settings.NotebookSortKey
import com.rrajath.grove.settings.PinKind
import com.rrajath.grove.settings.PinnedItem
import com.rrajath.grove.settings.SettingsRepository
import com.rrajath.grove.sync.SyncState
import com.rrajath.grove.sync.SyncTrigger
import com.rrajath.grove.ui.editor.LinkSearchItem
import com.rrajath.grove.ui.util.UiText
import com.rrajath.grove.ui.util.markedDoneMessage
import com.rrajath.grove.vault.undoFilesNow
import com.rrajath.grove.vault.UndoFile
import com.rrajath.grove.vault.AutoArchive
import com.rrajath.grove.vault.Notebook
import com.rrajath.grove.vault.RemoteVaultStore
import com.rrajath.grove.vault.StateChangeResult
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.vault.matchDenoteNotebook
import com.rrajath.grove.vault.matchOpenedFileToNotebook
import com.rrajath.grove.vault.vaultPath
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class NotebookItem(
    /** Vault-relative path with `/` separators, e.g. `projects/clients/acme.org`. */
    val fileName: String,
    val noteCount: Int,
    val lastModified: Long,
    val hasConflict: Boolean,
    /** User-chosen monogram palette key; null = derive one from the file name. */
    val color: String? = null,
    /** Position in the pinned list (0 = topmost). -1 means not pinned. */
    val pinnedIndex: Int = -1,
    /** Label to show in the notebooks list: the base file name or the cached `#+TITLE:`. */
    val displayName: String = fileName,
    /** False while this is a discovery stub whose content hasn't been parsed yet. */
    val isIndexed: Boolean = true,
) {
    val isPinned: Boolean get() = pinnedIndex >= 0

    /** Parent directory of [fileName], or `""` for a root-level file. */
    val dir: String get() = fileName.substringBeforeLast('/', "")
}

/** One row of the unified Pinned strip, in chronological pin order. */
sealed interface PinnedRow {
    data class File(val item: NotebookItem) : PinnedRow
    data class Folder(val node: FolderNode) : PinnedRow
}

sealed class NotebooksUiState {
    /**
     * A folder is set but its vault hasn't opened yet (settings and the file
     * store load after the first frame of a cold start). Renders nothing: showing
     * [NoVault] there flashed the choose-folder screen on every cold start.
     */
    data object Loading : NotebooksUiState()

    data object NoVault : NotebooksUiState()

    @Immutable
    data class Loaded(
        /** Every notebook, flat and sorted — for the top-bar sync icon and the row dialogs. */
        val notebooks: ImmutableList<NotebookItem>,
        /** Pinned notebooks, pin order; kept for the row dialogs / callers that only want files. */
        val pinned: ImmutableList<NotebookItem> = persistentListOf(),
        /**
         * The Pinned strip: pinned files and folders interleaved in the single
         * chronological pin order. Rendered as one block above the tree.
         */
        val pinnedStrip: ImmutableList<PinnedRow> = persistentListOf(),
        /**
         * The pins that resolve to something on screen, in strip order: what Move
         * up/down steps through, so a stale pin never swallows a move.
         */
        val livePins: ImmutableList<PinnedItem> = persistentListOf(),
        /** The inline tree (variant 1a), flattened to display rows for the current expansion. */
        val rows: ImmutableList<NotebookTreeRow> = persistentListOf(),
        /** Pinned folders, pin order; a pinned folder is shown ONLY in the strip, not in [rows]. */
        val pinnedFolders: ImmutableList<FolderNode> = persistentListOf(),
        /**
         * For each currently-expanded pinned folder, the display rows of its
         * subtree (depths shifted to indent under its flush strip row). Lets a
         * pinned folder expand in place in the strip; empty for collapsed ones.
         */
        val pinnedFolderExpansions: ImmutableMap<String, ImmutableList<NotebookTreeRow>> = persistentMapOf(),
        /** Directory paths currently expanded — lets the pinned strip's folder rows share the tree's caret state. */
        val expandedFolders: ImmutableSet<String> = persistentSetOf(),
        /** Per-folder icon-colour overrides, so the drill-down view tints its folder tiles like the tree. */
        val folderColors: ImmutableMap<String, String> = persistentMapOf(),
        /** True when the tree contains at least one folder (gates the expand/collapse-all button). */
        val hasFolders: Boolean = false,
        /** True when no folder is expanded (picks the expand-all vs collapse-all icon). */
        val allFoldersCollapsed: Boolean = true,
        /** The vault folder's own display name — the breadcrumb root in the drill-down view (1b); "" = unknown. */
        val vaultDisplayName: String = "",
        val lastSyncAt: Long? = null,
        /** The vault is a remote one: its sync icon and banners come from [ServerSyncViewModel]. */
        val onServer: Boolean = false,
        /** Reminders waiting on POST_NOTIFICATIONS/exact-alarm access (permission banner). */
        val remindersPendingPermission: Int = 0,
        /** Settings § Notebooks toggle: draw the per-file icon tile on each row. */
        val showFileIcons: Boolean = true,
        /** Settings § Notebooks toggle: render [flatRows]/[flatPinned] instead of the tree. */
        val flat: Boolean = false,
        /** Flat mode only: every file as a path-grouped row (pinned content excluded). */
        val flatRows: ImmutableList<NotebookItem> = persistentListOf(),
        /** Flat mode only: the Pinned strip as file rows (pinned files + pinned folders' files inline). */
        val flatPinned: ImmutableList<NotebookItem> = persistentListOf(),
        /** Settings § Notebooks sort order — for the drill-down view, which re-sorts one folder's rows. */
        val sort: NotebookSort = NotebookSort.DEFAULT,
        /**
         * Recursive `.org` count above which a folder row drills instead of
         * expanding. Always [FOLDER_DRILL_THRESHOLD] in release; debug builds can
         * lower it from Settings › Developer tools (see [folderDrillThresholdOverride]).
         */
        val drillThreshold: Int = FOLDER_DRILL_THRESHOLD,
        /**
         * Notebooks deleted here whose conflict copy (changed on another device)
         * is still on disk, sorted. They have no row, so the screen shows a banner
         * per name and counts them in the top-bar sync icon.
         */
        val orphanedConflicts: ImmutableList<String> = persistentListOf(),
    ) : NotebooksUiState()
}

/**
 * One-shot outcome of a notebook/folder create-or-rename, surfaced to
 * `NotebooksScreen` so it can dismiss the name dialog on success, or toast and
 * keep the dialog mounted (with the user's typed text) when the name collides.
 */
sealed interface NotebookEditEvent {
    /** The create/rename went through; the screen dismisses the open name dialog. */
    data object Succeeded : NotebookEditEvent
    /** [message] names the collision; the screen toasts it and leaves the dialog open. */
    data class NameTaken(val message: UiText) : NotebookEditEvent
    /** A one-off outcome to toast (attachment moves and deletes). */
    data class Message(val message: UiText) : NotebookEditEvent
}

class NotebooksViewModel(
    private val vaultFlow: StateFlow<Vault?>,
    private val database: GroveDatabase,
    private val settingsRepository: SettingsRepository,
    private val sync: SyncTrigger,
    private val dispatchers: AppDispatchers,
    /** Attach-dir lifecycle; null skips attach-dir bookkeeping. */
    private val attachments: () -> AttachmentLifecycle? = { null },
    /** Favorites to re-key when a notebook or folder is renamed/moved; null skips that bookkeeping. */
    private val favoritesRepository: FavoritesRepository? = null,
) : ViewModel() {

    // One-shot create/rename outcomes for the name dialogs (see NotebookEditEvent).
    private val _editEvents = MutableSharedFlow<NotebookEditEvent>(extraBufferCapacity = 1)
    val editEvents: SharedFlow<NotebookEditEvent> = _editEvents

    // Folder expansion, in-memory source of truth (PERFORMANCE_AUDIT_2026-09-16
    // D1): a folder row used to wait on a DataStore write (read-modify-write +
    // fsync) landing and the settings flow re-emitting before it could move.
    // Seeded once from the persisted value in init; the DataStore write below
    // is write-behind and debounced, so it never gates the tap-to-move.
    private val expandedFoldersFlow = MutableStateFlow<Set<String>?>(null)
    private val expandedFoldersToPersist =
        MutableSharedFlow<Set<String>>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** What the tree is built from: no folder chosen, a folder whose vault is still opening, or [TreeInputs]. */
    private sealed interface TreeSource {
        data object NoVault : TreeSource
        data object Opening : TreeSource
    }

    private data class TreeInputs(
        val items: List<NotebookItem>,
        val showFileIcons: Boolean,
        /** Settings § Notebooks: render one flat file list instead of the folder tree. */
        val flattenFolders: Boolean,
        val expandedFolders: Set<String>,
        val vaultDisplayName: String,
        val folderColors: Map<String, String>,
        val pinnedFolders: List<String>,
        /** The single ordered pin list (files + folders) that drives the strip. */
        val pinnedItems: List<PinnedItem>,
        /** Settings § Notebooks sort order; never reorders pinned notebooks/folders. */
        val sort: NotebookSort,
        val onServer: Boolean,
    ) : TreeSource

    /**
     * What a sync is doing. Not part of [state]: it changes once per file a pass handles, so only
     * the small composables that show it may collect it.
     */
    val syncState: StateFlow<SyncState> = sync.state

    // Built separately from the per-pass inputs combined below, which must not
    // re-map/re-group the whole tree.
    private val treeInputs = combine(
        vaultFlow,
        database.indexDao().notebooksFlow(),
        settingsRepository.settings,
        expandedFoldersFlow.filterNotNull(),
    ) { vault, notebooks, settings, expandedFolders ->
        if (vault == null) {
            return@combine if (settings.vault != null) TreeSource.Opening else TreeSource.NoVault
        }
        val items = notebooks.map {
            NotebookItem(
                fileName = it.fileName,
                noteCount = it.noteCount,
                lastModified = it.lastModified,
                hasConflict = it.conflictFileName != null,
                color = settings.notebookColors[it.fileName],
                pinnedIndex = settings.pinnedNotebooks.indexOf(it.fileName),
                displayName = if (
                    settings.notebookDisplayNameMode == NotebookDisplayNameMode.TITLE &&
                    !it.title.isNullOrBlank()
                ) it.title else it.fileName.substringAfterLast('/'),
                isIndexed = it.isIndexed,
            )
        }
        val inputs: TreeSource = TreeInputs(
            items,
            settings.showNotebookFileIcons,
            settings.flattenNotebookFolders,
            expandedFolders,
            // Empty means "no name": the screen shows the translated "Notebooks" instead.
            settings.vault?.name.orEmpty(),
            settings.folderColors,
            settings.pinnedFolders,
            settings.pinnedItems,
            NotebookSort(settings.notebookSortKey, settings.notebookSortAscending),
            onServer = vault.fileStore() is RemoteVaultStore,
        )
        inputs
    }.distinctUntilChanged()

    // The built tree, rebuilt only when the tree inputs actually change — and on
    // Dispatchers.Default, never the main thread. The combine below runs on
    // viewModelScope's Main.immediate, so the build must stay out of it.
    private val builtTree: Flow<NotebooksUiState> = treeInputs
        .map { inputs ->
            when (inputs) {
                TreeSource.NoVault -> NotebooksUiState.NoVault
                TreeSource.Opening -> NotebooksUiState.Loading
                is TreeInputs -> buildLoaded(inputs).copy(onServer = inputs.onServer)
            }
        }
        .flowOn(dispatchers.default)

    val state: StateFlow<NotebooksUiState> = combine(
        builtTree,
        sync.lastResult,
        database.reminderDao().pendingCountFlow(System.currentTimeMillis()),
        folderDrillThresholdOverride,
    ) { loaded, lastResult, remindersPending, drillThreshold ->
        // Per-tick work is one shallow copy: the lists inside are shared, not rebuilt.
        if (loaded !is NotebooksUiState.Loaded) return@combine loaded
        loaded.copy(
            lastSyncAt = lastResult?.completedAt,
            orphanedConflicts = lastResult?.orphanedConflicts?.keys?.sorted()?.toImmutableList()
                ?: persistentListOf(),
            remindersPendingPermission = remindersPending,
            drillThreshold = drillThreshold,
        )
        // WhileSubscribed, not Eagerly: this is the nav start destination, so its
        // NavBackStackEntry (and this ViewModel) outlives every screen the user
        // opens on top. Eagerly kept the whole tree pipeline — the deep
        // distinctUntilChanged over TreeInputs, buildLoaded — recomputing per
        // pulled file during background syncs the user never sees. The 5s stop
        // timeout still covers rotation and quick navigation.
        // Seeded Loading, not NoVault: the first frame renders before any of this emits.
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NotebooksUiState.Loading)

    /**
     * Group, sort and flatten one [TreeInputs] snapshot into the screen's state.
     * The fields that don't come from the tree (`lastSyncAt`,
     * `remindersPendingPermission`) are left at their defaults and filled in by
     * the combine above.
     */
    private fun buildLoaded(inputs: TreeInputs): NotebooksUiState.Loaded {
        return if (inputs.flattenFolders) {
            // Flat mode: no tree, no drill-down, no strip folders — every file is a
            // path-subtitled row. A pinned folder contributes its files to the strip
            // inline (flatPinnedRows), so its subtree is pulled from flatRows.
            NotebooksUiState.Loaded(
                notebooks = inputs.items.sortedWith(
                    compareBy<NotebookItem> { if (it.isPinned) it.pinnedIndex else Int.MAX_VALUE }
                        .then(inputs.sort.fileComparator)
                ).toImmutableList(),
                pinned = inputs.items.filter { it.isPinned }.sortedBy { it.pinnedIndex }.toImmutableList(),
                flat = true,
                flatRows = flatNotebookRows(inputs.items, inputs.pinnedItems, inputs.sort),
                flatPinned = flatPinnedRows(inputs.items, inputs.pinnedItems, inputs.sort),
                livePins = inputs.pinnedItems.filter { pi ->
                    when (pi.kind) {
                        PinKind.FILE -> inputs.items.any { it.fileName == pi.path }
                        PinKind.FOLDER -> inputs.items.any { it.dir == pi.path || it.dir.startsWith("${pi.path}/") }
                    }
                }.toImmutableList(),
                folderColors = inputs.folderColors.toImmutableMap(),
                hasFolders = false,
                vaultDisplayName = inputs.vaultDisplayName,
                showFileIcons = inputs.showFileIcons,
                sort = inputs.sort,
            )
        } else {
            val flat = inputs.items.sortedWith(
                compareBy<NotebookItem> { if (it.isPinned) it.pinnedIndex else Int.MAX_VALUE }
                    .then(inputs.sort.fileComparator)
            ).toImmutableList()
            val pinned = inputs.items.filter { it.isPinned }.sortedBy { it.pinnedIndex }.toImmutableList()
            // Folder nodes for the strip come from the full item list (a folder can
            // hold nothing but pinned files and still deserves a strip row).
            val stripNodes = buildFolderNodes(inputs.items, inputs.folderColors, inputs.pinnedFolders)
            val pinnedFolderNodeList = pinnedFolderNodes(
                inputs.items, inputs.folderColors, inputs.pinnedFolders, prebuiltNodes = stripNodes,
            )
            val pinnedFileByPath = pinned.associateBy { it.fileName }
            val pinnedFolderByDir = pinnedFolderNodeList.associateBy { it.dir }
            // The single chronological strip: resolve each pin token to its live row.
            val pinnedStrip = inputs.pinnedItems.mapNotNull { pi ->
                when (pi.kind) {
                    PinKind.FILE -> pinnedFileByPath[pi.path]?.let { PinnedRow.File(it) }
                    PinKind.FOLDER -> pinnedFolderByDir[pi.path]?.let { PinnedRow.Folder(it) }
                }
            }.toImmutableList()
            val pinnedPaths = pinned.mapTo(mutableSetOf()) { it.fileName }
            val treeItems = inputs.items.filterNot { it.fileName in pinnedPaths }
            // Second (and last) node map: the tree and the strip's expand-in-place
            // subtrees are built over treeItems, whose recursive counts must not
            // include the pinned files pulled out above.
            val treeNodes = buildFolderNodes(treeItems, inputs.folderColors, inputs.pinnedFolders)
            val pinnedFolderDirs = inputs.pinnedFolders.toSet()
            fun underPinnedFolder(dir: String) =
                pinnedFolderDirs.any { p -> dir == p || dir.startsWith("$p/") }
            // A pinned folder's subtree is excluded from the tree (it lives only in
            // the strip), so gate the expand/collapse-all affordance on what's left.
            // treeNodes' keys are exactly allFolderDirs(treeItems), by construction.
            val folderDirs = treeNodes.keys.filterNot { underPinnedFolder(it) }
            // Expand-in-place for the strip: only an expanded pinned folder carries
            // its subtree rows (a large one drills to 1b instead and never expands).
            val pinnedFolderExpansions = pinnedFolderNodeList
                .filter { it.dir in inputs.expandedFolders }
                .associate { node ->
                    node.dir to pinnedFolderSubtreeRows(
                        treeItems, node.dir, inputs.expandedFolders,
                        inputs.folderColors, inputs.pinnedFolders, inputs.sort,
                        prebuiltNodes = treeNodes,
                    )
                }.toImmutableMap()
            NotebooksUiState.Loaded(
                notebooks = flat,
                pinned = pinned,
                pinnedStrip = pinnedStrip,
                livePins = pinnedStrip.map {
                    when (it) {
                        is PinnedRow.File -> PinnedItem(PinKind.FILE, it.item.fileName)
                        is PinnedRow.Folder -> PinnedItem(PinKind.FOLDER, it.node.dir)
                    }
                }.toImmutableList(),
                rows =buildNotebookTree(
                    treeItems, inputs.expandedFolders, inputs.folderColors, inputs.pinnedFolders, inputs.sort,
                    prebuiltNodes = treeNodes,
                ),
                pinnedFolders = pinnedFolderNodeList,
                pinnedFolderExpansions = pinnedFolderExpansions,
                expandedFolders = inputs.expandedFolders.toImmutableSet(),
                folderColors = inputs.folderColors.toImmutableMap(),
                hasFolders = folderDirs.isNotEmpty(),
                allFoldersCollapsed = folderDirs.none { it in inputs.expandedFolders },
                vaultDisplayName = inputs.vaultDisplayName,
                showFileIcons = inputs.showFileIcons,
                sort = inputs.sort,
            )
        }
    }

    init {
        // Seed the in-memory expansion state once from whatever's persisted;
        // treeInputs won't emit until this lands (see expandedFoldersFlow.filterNotNull()).
        viewModelScope.launch {
            expandedFoldersFlow.value = settingsRepository.settings.first().expandedFolders
        }
        // Write-behind: coalesce a burst of taps (or one expand/collapse-all)
        // into a single DataStore write, well after the UI has already moved.
        @OptIn(FlowPreview::class)
        viewModelScope.launch {
            expandedFoldersToPersist.debounce(300).collect { settingsRepository.setExpandedFolders(it) }
        }
        // First open of a vault: expand every folder that recursively contains a
        // SCHEDULED/DEADLINE note, collapse the rest, then never re-run (a vault
        // that starts fully collapsed reads as empty). Waits for the index to
        // hold something so a pre-first-sync launch doesn't stamp an empty set.
        viewModelScope.launch {
            if (settingsRepository.settings.first().notebooksTreeDefaultsApplied) return@launch
            database.indexDao().notebooksFlow().first { it.isNotEmpty() }
            val planned = database.indexDao().plannedNotes().first()
            val defaults = firstOpenExpandedDirs(planned.map { it.fileName })
            settingsRepository.applyNotebooksTreeDefaults(defaults)
            expandedFoldersFlow.value = defaults
        }
    }

    fun requestSync() = sync.requestServerSync("manual")

    /** Folder row tap: flip that folder's expansion state (persisted write-behind, see D1). */
    fun toggleFolder(dir: String) {
        val current = expandedFoldersFlow.value ?: return
        val updated = if (dir in current) current - dir else current + dir
        expandedFoldersFlow.value = updated
        expandedFoldersToPersist.tryEmit(updated)
    }

    /** Top-bar expand/collapse-all: [expand] every folder in the current tree, or none. */
    fun setAllFoldersExpanded(expand: Boolean) {
        val loaded = state.value as? NotebooksUiState.Loaded ?: return
        val dirs = if (expand) {
            val pinnedDirs = loaded.pinnedFolders.map { it.dir }
            allFolderDirs(loaded.notebooks.filterNot { it.isPinned })
                .filterNot { dir -> pinnedDirs.any { dir == it || dir.startsWith("$it/") } }
                .toSet()
        } else {
            emptySet()
        }
        expandedFoldersFlow.value = dirs
        expandedFoldersToPersist.tryEmit(dirs)
    }

    fun saveVaultUri(uri: String) {
        viewModelScope.launch {
            settingsRepository.setVaultTreeUri(uri)
            // Picking a folder from the empty-vault state also completes onboarding;
            // stamp the current build as seen in the same write so the What's New
            // modal doesn't fire on this first run (see setOnboardingDone).
            settingsRepository.setOnboardingDone(true, com.rrajath.grove.BuildConfig.VERSION_CODE)
        }
    }

    /**
     * Create an empty notebook. [dir] is a vault-relative directory ("" = root);
     * the drill-down view passes the folder currently being browsed. [name] may
     * itself carry `/` segments, which [Vault.createNotebook] appends under [dir],
     * creating any missing folders.
     */
    fun createNotebook(name: String, dir: String = "") {
        val vault = vaultFlow.value ?: return
        viewModelScope.launch {
            if (vault.withWriteLock { vault.createNotebook(name.trim(), dir.trim('/')) }) {
                _editEvents.emit(NotebookEditEvent.Succeeded)
                sync.requestSync("notebook created")
            } else {
                _editEvents.emit(
                    NotebookEditEvent.NameTaken(UiText.res(R.string.location_notebook_exists))
                )
            }
        }
    }

    /**
     * Move a notebook into [newDir] (a vault-relative directory, "" = root),
     * keeping its file name. Re-keys the monogram colour and pin position onto
     * the new path via [com.rrajath.grove.settings.SettingsRepository.moveNotebookStyle]
     * and drops the stale index row so the next sync re-discovers it in place.
     */
    fun moveNotebook(
        path: String,
        newDir: String,
        moveAttachments: Boolean = false,
        inventory: AttachmentInventory = AttachmentInventory.Empty,
    ) {
        val vault = vaultFlow.value ?: return
        viewModelScope.launch {
            val newPath = vault.withWriteLock { vault.moveNotebook(path, newDir.trim('/')) }
            if (newPath != null) {
                database.indexDao().removeNotebook(path)
                val lifecycle = attachments()
                if (lifecycle != null && !inventory.isEmpty) {
                    val leaf = path.substringAfterLast('/')
                    val message = if (moveAttachments) {
                        val result = withContext(dispatchers.io) {
                            lifecycle.moveNotebookAttachments(path, newPath, inventory)
                        }
                        notebookMoveMessage(leaf, newDir.trim('/'), result)
                    } else {
                        UiText.res(R.string.notebooks_moved_attachments_stayed, leaf, attachDirLabel(path, lifecycle.config))
                    }
                    _editEvents.emit(NotebookEditEvent.Message(message))
                }
                settingsRepository.moveNotebookStyle(path, newPath)
                favoritesRepository?.rebaseFile(path, newPath)
                sync.requestSync("notebook moved")
            }
        }
    }

    /**
     * The attach dirs [fileName] owns (design 10.1), for the 1l move and 1n
     * delete sheets. Empty when attachments are off or the file has none, in
     * which case the plain move/delete flow runs.
     */
    suspend fun notebookAttachments(fileName: String): AttachmentInventory {
        val lifecycle = attachments() ?: return AttachmentInventory.Empty
        val vault = vaultFlow.value ?: return AttachmentInventory.Empty
        return withContext(dispatchers.io) {
            val doc = vault.open(fileName) ?: return@withContext AttachmentInventory.Empty
            runCatching { lifecycle.inventoryForFile(fileName, doc) }.getOrDefault(AttachmentInventory.Empty)
        }
    }

    /** Whether any attach dir sits at or under [dir], for the folder-delete confirm text. */
    suspend fun folderHasAttachments(dir: String): Boolean {
        val lifecycle = attachments() ?: return false
        return withContext(dispatchers.io) {
            runCatching { lifecycle.folderHasAttachments(dir) }.getOrDefault(false)
        }
    }

    fun renameNotebook(oldName: String, newBaseName: String) {
        val vault = vaultFlow.value ?: return
        // Rename never moves between folders: re-prefix the original directory.
        val dirPrefix = oldName.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        val newName = dirPrefix + newBaseName.trim()
        val target = newName.let { if (it.endsWith(".org")) it else "$it.org" }
        if (target == oldName) {
            // Confirmed without changing the name — nothing to do, just close.
            viewModelScope.launch { _editEvents.emit(NotebookEditEvent.Succeeded) }
            return
        }
        viewModelScope.launch {
            if (vault.withWriteLock { vault.renameNotebook(oldName, newName) }) {
                database.indexDao().removeNotebook(oldName)
                settingsRepository.moveNotebookStyle(oldName, target)
                favoritesRepository?.rebaseFile(oldName, target)
                _editEvents.emit(NotebookEditEvent.Succeeded)
            } else {
                _editEvents.emit(
                    NotebookEditEvent.NameTaken(UiText.res(R.string.location_notebook_exists))
                )
            }
            sync.requestSync("notebook renamed")
        }
    }

    fun deleteNotebook(
        name: String,
        deleteAttachments: Boolean = false,
        inventory: AttachmentInventory = AttachmentInventory.Empty,
    ) {
        val vault = vaultFlow.value ?: return
        viewModelScope.launch {
            if (vault.withWriteLock { vault.deleteNotebook(name) }) {
                database.indexDao().removeNotebook(name)
                val lifecycle = attachments()
                if (lifecycle != null && !inventory.isEmpty) {
                    val leaf = name.substringAfterLast('/')
                    val message = if (deleteAttachments) {
                        val result = withContext(dispatchers.io) {
                            lifecycle.deleteDirs(name, inventory) { id -> lifecycle.heldInDir(name, id) }
                        }
                        if (result.failed > 0) {
                            UiText.plural(R.plurals.notebooks_deleted_attachments_failed, result.failed, leaf, result.failed)
                        } else {
                            UiText.res(R.string.notebooks_deleted_with_attachments, leaf)
                        }
                    } else {
                        UiText.res(R.string.notebooks_deleted_attachments_kept, leaf, attachDirLabel(name, lifecycle.config))
                    }
                    _editEvents.emit(NotebookEditEvent.Message(message))
                }
            }
            sync.requestSync("notebook deleted")
        }
    }

    fun setNotebookColor(fileName: String, colorKey: String) {
        viewModelScope.launch { settingsRepository.setNotebookColor(fileName, colorKey) }
    }

    fun forceReload(name: String) {
        viewModelScope.launch { sync.forceReload(name) }
    }

    fun pinNotebook(fileName: String) {
        viewModelScope.launch { settingsRepository.pinNotebook(fileName) }
    }

    fun unpinNotebook(fileName: String) {
        viewModelScope.launch { settingsRepository.unpinNotebook(fileName) }
    }

    fun pinFolder(dir: String) {
        viewModelScope.launch { settingsRepository.pinFolder(dir) }
    }

    fun unpinFolder(dir: String) {
        viewModelScope.launch { settingsRepository.unpinFolder(dir) }
    }

    /** Swap [item] with its visible neighbour [delta] slots away in the Pinned strip (-1 up, +1 down). */
    fun movePin(item: PinnedItem, delta: Int) {
        val pins = (state.value as? NotebooksUiState.Loaded)?.livePins ?: return
        val from = pins.indexOf(item)
        val neighbor = if (from < 0) null else pins.getOrNull(from + delta)
        if (neighbor != null) viewModelScope.launch { settingsRepository.swapPinnedItems(item, neighbor) }
    }

    fun setFolderColor(dir: String, colorKey: String) {
        viewModelScope.launch { settingsRepository.setFolderColor(dir, colorKey) }
    }

    /**
     * Rename [dir] in place (keeping its parent). Moves every descendant `.org`
     * file, drops their stale index rows, re-keys the folder's (and every
     * descendant's) icon colour + pin state, and requests a sync.
     */
    fun renameFolder(dir: String, newName: String) {
        val vault = vaultFlow.value ?: return
        val trimmed = dir.trim('/')
        val newDir = vaultPath(trimmed.substringBeforeLast('/', ""), newName.trim().trim('/'))
        if (newDir == trimmed) {
            // Confirmed without changing the name — nothing to do, just close.
            viewModelScope.launch { _editEvents.emit(NotebookEditEvent.Succeeded) }
            return
        }
        viewModelScope.launch {
            val affected = affectedPaths(dir)
            val renamedTo = vault.withWriteLock { vault.renameFolder(dir, newName) }
            if (renamedTo != null) {
                attachments()?.let { lifecycle ->
                    val result = withContext(dispatchers.io) {
                        runCatching { lifecycle.moveFolderAttachments(trimmed, renamedTo) }.getOrNull()
                    }
                    if (result == null || result.failed > 0) {
                        _editEvents.emit(
                            NotebookEditEvent.Message(
                                (result?.failed ?: 1).let { UiText.plural(R.plurals.notebooks_folder_renamed_attachments_failed, it) }
                            )
                        )
                    }
                }
                affected.forEach { database.indexDao().removeNotebook(it) }
                settingsRepository.renameFolderStyle(dir, renamedTo)
                favoritesRepository?.rebaseFolder(trimmed, renamedTo)
                _editEvents.emit(NotebookEditEvent.Succeeded)
                sync.requestSync("folder renamed")
            } else {
                _editEvents.emit(
                    NotebookEditEvent.NameTaken(UiText.res(R.string.notebooks_folder_exists))
                )
            }
        }
    }

    /**
     * Permanently delete every `.org` file under [dir], drop their index rows,
     * clear the folder's icon colour + pin state, and request a sync.
     */
    fun deleteFolder(dir: String) {
        val vault = vaultFlow.value ?: return
        viewModelScope.launch {
            val affected = affectedPaths(dir)
            if (vault.withWriteLock { vault.deleteFolder(dir) } > 0) {
                attachments()?.let { lifecycle ->
                    withContext(dispatchers.io) { runCatching { lifecycle.deleteFolderAttachments(dir) } }
                }
                affected.forEach { database.indexDao().removeNotebook(it) }
                settingsRepository.deleteFolderStyle(dir)
                sync.requestSync("folder deleted")
            }
        }
    }

    /** The attach config the move and delete sheets name folders with; null when attach-dir bookkeeping is off. */
    fun attachConfig(): AttachConfig? = attachments()?.config

    /** Vault-relative paths of the notebooks currently indexed under [dir]. */
    private fun affectedPaths(dir: String): List<String> =
        (state.value as? NotebooksUiState.Loaded)?.notebooks
            ?.map { it.fileName }
            ?.filter { it.startsWith("$dir/") }
            .orEmpty()

    companion object {
        val Factory = factory {
            NotebooksViewModel(
                it.vault, it.database, it.settingsRepository, it.syncManager, it.dispatchers,
                attachments = { it.attachmentLifecycle() },
                favoritesRepository = it.favoritesRepository,
            )
        }
    }
}

sealed class DocumentUiState {
    data object Loading : DocumentUiState()
    data class Loaded(
        val fileName: String,
        val document: OrgDocument,
        /**
         * Set by an outline edit that knows where every heading went: carries a
         * heading line of the previous document to its line in [document] (null
         * once deleted), so the outline's collapsed set follows the headings.
         */
        val lineRemap: ((Int) -> Int?)? = null,
    ) : DocumentUiState()
    data class Error(val message: UiText) : DocumentUiState()
}

/** Transient bottom-center pill message (design spec: ~1.9s). */
data class OutlineToast(val message: UiText, val id: Long)

/**
 * Undoable-operation snackbar (design spec: ~4.2s with an UNDO action). A
 * notice with nothing to undo sets [undoable] false, so the bar shows no UNDO
 * and a tap can't revert an earlier action.
 */
data class OutlineSnack(val message: UiText, val id: Long, val undoable: Boolean = true)

/**
 * One-shot signal that marking the heading at [lineIndex] done advanced its
 * repeating SCHEDULED and/or DEADLINE ([planning] says which), so Read mode can
 * flash the moved date chips. [id] makes each mark-done a distinct event.
 */
data class RepeatAdvance(val lineIndex: Int, val planning: AdvancedPlanning, val id: Long)

/** Outcome of resolving a tapped org link; see [DocumentViewModel.openOrgLink]. */
sealed interface LinkResolution {
    /** Open Read mode of a heading (in this file or another). */
    data class Note(val ref: NoteRef) : LinkResolution
    /** Open a whole file's outline. */
    data class Outline(val fileName: String) : LinkResolution
    /** Hand a URI to the OS (`http`, `mailto`, `tel`, …). */
    data class External(val uri: String) : LinkResolution
    /** Nothing matched; [label] is shown to the user. */
    data class NotFound(val label: String) : LinkResolution
}

/** One step of refile-picker drill-down state (design spec Gestures screen). */
@Immutable
data class RefileNotebook(val fileName: String, val noteCount: Int)

data class RefileUiState(
    /** Line index of the headline being refiled (in the current document). */
    val sourceLine: Int,
    /**
     * Every headline being refiled, in document order: just [sourceLine], or a
     * bulk selection's top-level headlines (see [OrgMutations.selectedRoots]).
     */
    val sourceLines: List<Int> = listOf(sourceLine),
    /** Null while the notebook list is loading. */
    val notebooks: ImmutableList<RefileNotebook>? = null,
    val pickedFile: String? = null,
    val pickedDoc: OrgDocument? = null,
    /** Drill-down trail of headline lineIndexes inside [pickedDoc]; empty = top level. */
    val path: ImmutableList<Int> = persistentListOf(),
    /** Effective `ARCHIVE` target for the source headline (nearest-ancestor-wins), if any. */
    val archiveTarget: ArchiveTarget? = null,
    /** Destination of the most recent successful refile, if any. */
    val lastUsedTarget: ArchiveTarget? = null,
    /** Vault-wide file + heading index for the sheet's live search; null while loading (see [loadRefileSearchIndex]). */
    val searchIndex: ImmutableList<LinkSearchItem>? = null,
)

/**
 * A note editor's unsaved buffer, handed to [DocumentViewModel] while read mode is
 * showing the very note the editor holds. Read mode then renders what was typed
 * rather than what is on disk, which is what makes the Read/Edit toggle free of
 * any write of its own (Settings § Notes → Auto-save notes).
 *
 * @param lineIndex the edited headline's line in the on-disk file.
 * @param text the editor's current subtree text for that headline.
 * @param wholeFile [text] is the whole file (Dailies' whole-file editor), not one
 *   subtree; [lineIndex] is then ignored and read mode renders [text] outright.
 */
data class PendingEdit(val fileName: String, val lineIndex: Int, val text: String, val wholeFile: Boolean = false)


/**
 * @param fileIndexed every file the index just took in (see [GroveApplication.fileIndexed]):
 *   the loaded file is re-read when it shows up, so a write from elsewhere (the clock
 *   notification, the widget, a sync) isn't overwritten by this view model's next edit.
 */
class DocumentViewModel(
    private val vaultFlow: StateFlow<Vault?>,
    private val keywordsFlow: StateFlow<OrgKeywords>,
    private val sync: SyncTrigger,
    private val database: GroveDatabase,
    private val settingsRepository: SettingsRepository,
    private val favoritesRepository: FavoritesRepository,
    private val dispatchers: AppDispatchers,
    private val app: GroveApplication,
    /** [count] fresh vault-unique IDs ([com.rrajath.grove.org.OrgIdAllocator] in the app). */
    private val orgIds: suspend (count: Int) -> List<String> = { n -> List(n) { com.rrajath.grove.org.newOrgId() } },
    private val clockService: ClockService,
    fileIndexed: Flow<String> = emptyFlow(),
    /**
     * Which files take part in linked notes ([com.rrajath.grove.linkednotes.LinkedNotesScopeSource]
     * in the app). Defaults to the scope from settings alone, with the folder taken as present.
     */
    linkedNotesScope: Flow<LinkedNotesScope> = settingsRepository.settings.map {
        LinkedNotesScope.of(it, folderExists = { true }, attach = app.attachConfigSource.current())
    },
) : ViewModel() {

    private val _state = MutableStateFlow<DocumentUiState>(DocumentUiState.Loading)
    val state: StateFlow<DocumentUiState> = _state

    /** What raised the unresolved conflict of the loaded file. Always null in a local folder vault. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val conflict: StateFlow<ConflictSource?> = _state
        .map { (it as? DocumentUiState.Loaded)?.fileName }
        .distinctUntilChanged()
        .flatMapLatest { name ->
            if (name == null || vaultFlow.value?.fileStore() !is RemoteVaultStore) {
                flowOf(null)
            } else {
                database.indexDao().conflictFileNameFlow(name).distinctUntilChanged()
                    .map { it?.let(RemoteConflicts::source) }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _toast = MutableStateFlow<OutlineToast?>(null)
    val toast: StateFlow<OutlineToast?> = _toast

    private val _snack = MutableStateFlow<OutlineSnack?>(null)
    val snack: StateFlow<OutlineSnack?> = _snack

    /**
     * Headline lines the "Move & indent" command bar is acting on; empty = not in
     * focus mode. Each command applies to every selected headline in turn.
     */
    private val _selectedLines = MutableStateFlow<Set<Int>>(emptySet())
    val selectedLines: StateFlow<Set<Int>> = _selectedLines

    private val _refile = MutableStateFlow<RefileUiState?>(null)
    val refile: StateFlow<RefileUiState?> = _refile

    /** Tag autocomplete pool for the read-mode metadata sheet; refreshed on each [load]. */
    private val _allTags = MutableStateFlow<List<String>>(emptyList())
    val allTags: StateFlow<List<String>> = _allTags

    /** Backlinks/mentions for the Backlinks bar+sheet; refreshed by [loadLinkedReferences]. */
    private val linkedRefs = LinkedReferencesLoader(viewModelScope, database, settingsRepository, dispatchers, linkedNotesScope)
    val linkedReferences: StateFlow<LinkedReferencesResult> = linkedRefs.result

    /** See [LinkedReferencesLoader.load]. */
    fun loadLinkedReferences(fileName: String, lineIndex: Int, targetId: String?, title: String) =
        linkedRefs.load(fileName, lineIndex, targetId, title)

    /** Empties Backlinks (and cancels a pending load) for a target whose bar can't show. */
    fun clearLinkedReferences() = linkedRefs.clear()

    /**
     * Set to the line of the blank heading [withIntroHeading] just inserted, so
     * the read screen (currently showing the intro pseudo-note) can re-open it
     * as a real note. Cleared by [clearIntroPromoted] once consumed.
     */
    private val _introPromotedLine = MutableStateFlow<Int?>(null)
    val introPromotedLine: StateFlow<Int?> = _introPromotedLine

    fun clearIntroPromoted() { _introPromotedLine.value = null }

    /**
     * Set by [setState] when a done-type keyword advanced a repeating
     * SCHEDULED/DEADLINE; Read mode flashes those chips, then calls
     * [clearRepeatAdvanced] so the flash plays once.
     */
    private val _repeatAdvanced = MutableStateFlow<RepeatAdvance?>(null)
    val repeatAdvanced: StateFlow<RepeatAdvance?> = _repeatAdvanced

    /** Consume [repeatAdvanced] event [id]; a newer event is left alone. */
    fun clearRepeatAdvanced(id: Long) {
        if (_repeatAdvanced.value?.id == id) _repeatAdvanced.value = null
    }

    private var eventId = 0L

    /** Toast text that isn't ours to translate, or already resolved by the screen. */
    fun showToast(message: String) = showToast(UiText.raw(message))

    fun showToast(message: UiText) {
        val t = OutlineToast(message, ++eventId)
        _toast.value = t
        viewModelScope.launch {
            delay(1900)
            if (_toast.value?.id == t.id) _toast.value = null
        }
    }

    private fun showSnack(message: UiText) {
        val s = OutlineSnack(message, ++eventId)
        _snack.value = s
        viewModelScope.launch {
            delay(UNDO_WINDOW_MS)
            if (_snack.value?.id == s.id) _snack.value = null
        }
    }

    /** Enter focus mode with just [line] selected. */
    fun startSelection(line: Int) {
        _selectedLines.value = setOf(line)
    }

    /** Add or remove [line] from the selection; removing the last one leaves focus mode. */
    fun toggleSelected(line: Int) {
        _selectedLines.value = _selectedLines.value.let { if (line in it) it - line else it + line }
    }

    fun clearSelection() {
        _selectedLines.value = emptySet()
    }

    /** The open editor's unsaved buffer for this file, if any; see [setPendingEdit]. */
    private var pending: PendingEdit? = null
    private var onPendingBufferChanged: (String) -> Unit = {}
    private var onPendingPersisted: () -> Unit = {}

    // Re-read the loaded file whenever the index takes it in, so a write from
    // elsewhere isn't undone by this view model's next edit of a stale copy.
    init {
        viewModelScope.launch {
            fileIndexed.collect { name ->
                if ((_state.value as? DocumentUiState.Loaded)?.fileName == name) load(name, refreshTags = false)
            }
        }
    }

    /**
     * Hand this view model the note editor's unsaved buffer (null when there is
     * none). [onBufferChanged] receives the new subtree text whenever a read-mode
     * mutation is folded into that buffer instead of written to disk;
     * [onPersisted] fires when a mutation reshaped the file badly enough that the
     * buffer had to go to disk with it, so the editor should let go of it.
     */
    fun setPendingEdit(
        edit: PendingEdit?,
        onBufferChanged: (String) -> Unit = {},
        onPersisted: () -> Unit = {},
    ) {
        pending = edit
        onPendingBufferChanged = onBufferChanged
        onPendingPersisted = onPersisted
    }

    /** Splice the editor's unsaved subtree into a freshly read [doc], if it applies to it. */
    private suspend fun withPending(fileName: String, doc: OrgDocument): OrgDocument {
        val p = pending?.takeIf { it.fileName == fileName } ?: return doc
        return withContext(dispatchers.default) {
            if (p.wholeFile) return@withContext OrgParser.parse(p.text, doc.keywords)
            val headline = doc.headlines.firstOrNull { it.lineIndex == p.lineIndex }
                ?: return@withContext doc
            if (OrgMutations.subtreeText(doc, headline) == p.text) return@withContext doc
            OrgParser.parse(OrgMutations.replaceSubtree(doc, headline, p.text), doc.keywords)
        }
    }

    /**
     * Persist a mutation's [newText] — unless the note editor is holding unsaved
     * changes to a subtree of this same file, in which case the mutation is folded
     * back into that buffer and nothing reaches disk until the user saves. Only a
     * mutation that left the subtree where the editor expects it can be buffered;
     * one that restructured the file (a refile, delete or move) is written out as
     * it stands — its text already carries the unsaved edits, so that write *is*
     * the flush, and the editor is told to let its buffer go.
     */
    /**
     * [newDoc], when the caller already parsed [newText] to compute it (nearly
     * every mutation does), is handed to [Vault.save] to prime its cache under
     * the post-write key — the next load of this file (Read mode's
     * return-from-editor reload, Outline's return from a swipe) then hits the
     * cache instead of re-reading and re-parsing the file it just wrote.
     */
    private suspend fun saveDoc(fileName: String, newText: String, syncReason: String, newDoc: OrgDocument? = null) {
        val vault = vaultFlow.value ?: return
        val p = pending?.takeIf { it.fileName == fileName }
        var text = newText
        var doc = newDoc
        if (p != null && p.wholeFile) {
            // The whole file is the buffer, so every mutation folds back into it.
            pending = p.copy(text = newText)
            onPendingBufferChanged(newText)
            return
        }
        if (p != null) {
            val subtree = withContext(dispatchers.default) {
                val doc = OrgParser.parse(newText, keywordsFlow.value)
                doc.headlines.firstOrNull { it.lineIndex == p.lineIndex }
                    ?.let { OrgMutations.subtreeText(doc, it) }
            }
            if (subtree != null) {
                pending = p.copy(text = subtree)
                onPendingBufferChanged(subtree)
                return
            }
            pending = null
            onPendingPersisted()
            // This write also saves the editor's typed edits, so count against the file.
            vault.open(fileName)?.let { disk ->
                text = withContext(dispatchers.default) { CookieRecount.recount(disk, newText) }
                if (text != newText) doc = null
            }
        }
        vault.save(fileName, text, doc)
        sync.requestReindex(fileName, text, syncReason)
    }

    /** Show an already-parsed [document] immediately, with no disk round-trip; a
     *  following [load] still refreshes it (and is a no-op if nothing changed). */
    fun show(fileName: String, document: OrgDocument) {
        dropSelectionIfChanged(fileName, document)
        _state.value = DocumentUiState.Loaded(fileName, document)
    }

    /**
     * The bulk selection is line indices into the document on screen; once the
     * file comes back from disk with different text (sync, another app), those
     * lines may name other headings, so clear it rather than let a command act
     * on the wrong ones.
     */
    private fun dropSelectionIfChanged(fileName: String, incoming: OrgDocument) {
        if (_selectedLines.value.isEmpty()) return
        val current = _state.value as? DocumentUiState.Loaded ?: return
        if (current.fileName != fileName || current.document.text == incoming.text) return
        _selectedLines.value = emptySet()
        showToast(UiText.res(R.string.outline_selection_cleared))
    }

    fun load(fileName: String, refreshTags: Boolean = true) {
        // Under the edit lock, so an edit waiting for its turn can tell the file
        // changed on disk instead of saving over that change (see [mutate]).
        viewModelScope.launch { editLock.withLock {
            val vault = vaultFlow.value
            if (vault == null) {
                _state.value = DocumentUiState.Error(UiText.res(R.string.document_no_vault))
                return@withLock
            }
            _state.value = try {
                val doc = vault.open(fileName)
                if (doc == null) {
                    DocumentUiState.Error(UiText.res(R.string.document_not_found, fileName))
                } else {
                    val spliced = withPending(fileName, doc)
                    // Outline rows and the Read clock chip read the clock caches in
                    // composition; fill them here so Main doesn't scan the file.
                    withContext(dispatchers.default) { spliced.warmClockCaches() }
                    val current = _state.value
                    if (current is DocumentUiState.Loaded && current.fileName == fileName && current.document === spliced) {
                        current
                    } else {
                        dropSelectionIfChanged(fileName, spliced)
                        DocumentUiState.Loaded(fileName, spliced)
                    }
                }
            } catch (e: Exception) {
                DocumentUiState.Error(e.message?.let(UiText::raw) ?: UiText.res(R.string.document_open_failed, fileName))
            }
        } }
        if (refreshTags) viewModelScope.launch {
            _allTags.value = database.indexDao().allTagStrings()
                .flatMap { it.split(':') }
                .filter { it.isNotEmpty() }
                .distinct()
                .sorted()
        }
    }

    // --- org link navigation ---

    /**
     * Resolve a tapped org link ([rawTarget] is the string between `[[ ]]`, or a
     * bare URL) against the current document, the note index, and the vault, then
     * drive the matching navigation. [currentFile] is the file the link lives in
     * (relative `file:` links resolve against its directory). An `id:`, heading,
     * or `::#custom-id` target opens Read mode of that heading via [onOpenNote];
     * a whole-file target opens that file's outline via [onOpenOutline]; an
     * external scheme is handed to the OS; anything unresolved shows a toast.
     * With attachments on, a link to a local non-org file (`attachment:`, `file:`)
     * opens that file in another app; [scopeNote] is the note on screen, whose
     * subtree is searched first for the link's owning heading.
     */
    fun openOrgLink(
        rawTarget: String,
        currentFile: String,
        onOpenNote: (NoteRef) -> Unit,
        onOpenOutline: (fileName: String) -> Unit,
        scopeNote: NoteRef? = null,
    ) {
        val doc = (_state.value as? DocumentUiState.Loaded)?.document
        viewModelScope.launch {
            // A link to a local non-org file opens it in another app. An
            // `attachment:` link that isn't there stops at a toast; a `file:` or
            // path link still gets the org resolution below (it may name a
            // notebook without its `.org`), and only its toast names the file.
            val attachment = AttachmentLink.classify(rawTarget, null)
            if (attachment != null) {
                if (openAttachmentLink(attachment, rawTarget, currentFile, doc, scopeNote)) return@launch
                if (attachment.base == AttachmentBase.ATTACH_DIR) {
                    showToast(missingAttachmentMessage(attachment.fileName))
                    return@launch
                }
            }
            when (val resolution = resolveOrgLink(rawTarget, currentFile, doc)) {
                is LinkResolution.Note -> onOpenNote(resolution.ref)
                is LinkResolution.Outline -> onOpenOutline(resolution.fileName)
                is LinkResolution.External -> runCatching {
                    app.startActivity(
                        Intent(Intent.ACTION_VIEW, resolution.uri.toUri())
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }.onFailure { showToast(UiText.res(R.string.link_open_failed, rawTarget)) }
                is LinkResolution.NotFound ->
                    showToast(missingAttachmentMessage(attachment?.fileName ?: resolution.label))
            }
        }
    }

    private fun missingAttachmentMessage(name: String) = UiText.res(R.string.link_not_found, name)

    /**
     * Opens the file [attachment] points at with the "Open with" chooser (until
     * attachments get an in-app viewer). False when the file doesn't exist;
     * true once handled, including the no-viewer toast.
     */
    private suspend fun openAttachmentLink(
        attachment: LocalAttachment,
        rawTarget: String,
        currentFile: String,
        doc: OrgDocument?,
        scopeNote: NoteRef?,
    ): Boolean {
        val store = vaultFlow.value?.fileStore() ?: return false
        val preferLines = scopeNote?.let { ref -> doc?.headlineFor(ref)?.let { it.lineIndex until doc.subtreeEndLine(it) } }
        val path = withContext(dispatchers.io) {
            AttachmentLookup(AttachmentFiles(store), app.attachConfigSource.current()).find(attachment, rawTarget, currentFile, doc, preferLines)
        } ?: return false
        when (AttachmentIntents.open(app, store, path)) {
            AttachmentIntents.Result.Launched -> Unit
            AttachmentIntents.Result.NoHandler -> showToast(UiText.res(AttachmentIntents.NO_HANDLER_MESSAGE))
            AttachmentIntents.Result.Missing -> showToast(missingAttachmentMessage(attachment.fileName))
        }
        return true
    }

    private suspend fun resolveOrgLink(
        rawTarget: String,
        currentFile: String,
        doc: OrgDocument?,
    ): LinkResolution {
        val dao = database.indexDao()
        val vault = vaultFlow.value

        fun noteIn(file: String, headline: OrgHeadline) =
            LinkResolution.Note(NoteRef(file, headline.lineIndex, headline.customId ?: headline.id))
        // [id] is the heading's :ID:/:CUSTOM_ID: when known, so the ref re-resolves
        // by id even if the indexed line has drifted (see OrgDocument.headlineFor).
        fun noteAt(key: NoteKey, id: String? = null) =
            LinkResolution.Note(NoteRef(key.fileName, key.lineIndex, id))
        // A `::*heading` / `::#custom-id` search inside a [file] that resolved.
        // If the heading is gone, the file's outline is the best graceful
        // landing rather than a dead end.
        suspend fun headingIn(file: String, text: String): LinkResolution {
            val headline = vault?.open(file)?.let { findHeadlineByTitle(it, text) }
            return if (headline != null) noteIn(file, headline) else LinkResolution.Outline(file)
        }
        suspend fun customIdIn(file: String, customId: String): LinkResolution {
            val headline = vault?.open(file)?.findByCustomId(customId)
            return if (headline != null) noteIn(file, headline) else LinkResolution.Outline(file)
        }

        return when (val t = OrgLinkParser.parse(rawTarget, currentFile)) {
            is OrgLinkTarget.External -> LinkResolution.External(t.uri)

            is OrgLinkTarget.Id -> {
                doc?.findById(t.id)?.let { return noteIn(currentFile, it) }
                // A file-level `:ID:` (the leading property drawer) targets the
                // whole file: land on its outline, the way `[[file:…]]` does.
                if (doc?.fileId == t.id) return LinkResolution.Outline(currentFile)
                dao.noteLocationByOrgId(t.id)?.let { return noteAt(it, t.id) }
                dao.notebookByOrgId(t.id)?.let { return LinkResolution.Outline(it) }
                LinkResolution.NotFound("id:${t.id}")
            }

            is OrgLinkTarget.CustomId -> {
                doc?.findByCustomId(t.customId)?.let { return noteIn(currentFile, it) }
                dao.noteLocationByCustomId(t.customId)?.let { return noteAt(it, t.customId) }
                LinkResolution.NotFound("#${t.customId}")
            }

            is OrgLinkTarget.Heading -> {
                doc?.let { findHeadlineByTitle(it, t.text) }?.let { return noteIn(currentFile, it) }
                LinkResolution.NotFound(t.text)
            }

            is OrgLinkTarget.File ->
                resolveNotebook(t.path, dao)?.let { LinkResolution.Outline(it) }
                    ?: LinkResolution.NotFound(t.path)

            is OrgLinkTarget.FileHeading -> {
                val file = resolveNotebook(t.path, dao) ?: return LinkResolution.NotFound(t.path)
                headingIn(file, t.text)
            }

            is OrgLinkTarget.FileCustomId -> {
                val file = resolveNotebook(t.path, dao) ?: return LinkResolution.NotFound(t.path)
                customIdIn(file, t.customId)
            }

            is OrgLinkTarget.Denote ->
                resolveDenote(t.identifier, currentFile, dao)?.let { LinkResolution.Outline(it) }
                    ?: LinkResolution.NotFound("denote:${t.identifier}")

            is OrgLinkTarget.DenoteHeading -> {
                val file = resolveDenote(t.identifier, currentFile, dao)
                    ?: return LinkResolution.NotFound("denote:${t.identifier}")
                headingIn(file, t.text)
            }

            is OrgLinkTarget.DenoteCustomId -> {
                val file = resolveDenote(t.identifier, currentFile, dao)
                    ?: return LinkResolution.NotFound("denote:${t.identifier}")
                customIdIn(file, t.customId)
            }

            is OrgLinkTarget.Attachment -> {
                // Reached when attachments are off (or the file wasn't found and
                // [openOrgLink] already said so): keep the old fuzzy-link behavior,
                // a same-titled heading else a toast with the raw target.
                val text = rawTarget.trim()
                doc?.let { findHeadlineByTitle(it, text) }?.let { return noteIn(currentFile, it) }
                LinkResolution.NotFound(text)
            }

            is OrgLinkTarget.Fuzzy -> {
                // A no-scheme `[[Heading]]` link only ever targets a heading in
                // the current file (like `[[*Heading]]`, minus the leading star).
                doc?.let { findHeadlineByTitle(it, t.text) }?.let { return noteIn(currentFile, it) }
                LinkResolution.NotFound(t.text)
            }
        }
    }

    /** Match a link's file path to an indexed notebook (exact path, then basename). */
    private suspend fun resolveNotebook(path: String, dao: com.rrajath.grove.data.IndexDao): String? {
        val known = dao.notebooks().map { Notebook(it.fileName, it.noteCount, it.lastModified) }
        return matchOpenedFileToNotebook(path, known)?.fileName
    }

    /**
     * Match a Denote identifier to the indexed notebook carrying it in its file
     * name, anywhere in the vault (a tie goes to [currentFile]'s directory).
     */
    private suspend fun resolveDenote(
        identifier: String,
        currentFile: String,
        dao: com.rrajath.grove.data.IndexDao,
    ): String? {
        val known = dao.notebooks().map { Notebook(it.fileName, it.noteCount, it.lastModified) }
        return matchDenoteNotebook(identifier, known, currentFile.substringBeforeLast('/', ""))?.fileName
    }

    // --- serialized document edits ---

    /**
     * Every edit of the open document runs under this lock, one at a time, on
     * the document the previous edit published. Without it, a second tap that
     * lands while the first edit is still computing would build on the same
     * stale document, and whichever finished last would silently drop the
     * other's change.
     */
    private val editLock = Mutex()

    /** Edits asked for and not yet finished; [editTrail] is only kept while any are. */
    private var editsInFlight = 0

    /**
     * One published edit: the document it replaced, the one it published, and
     * [remap], where each heading line of [before] went (null: work it out
     * with a [LineDiff]).
     */
    private class EditStep(val before: OrgDocument, val after: OrgDocument, val remap: ((Int) -> Int?)?) {
        private val diff by lazy { LineDiff(before, after) }
        fun heading(line: Int): Int? = if (remap != null) remap(line) else diff.heading(line)
        fun bodyLine(line: Int): Int? = diff.bodyLine(line)
    }

    /** The edits published while others were queued, oldest first; see [Mutation]. */
    private val editTrail = mutableListOf<EditStep>()

    private fun sameDocument(a: OrgDocument, b: OrgDocument) = a === b || a.text == b.text

    /**
     * An edit's view of the document once its turn comes: the live [loaded]
     * state, and the way from the document on screen when it was asked for
     * ([path], through every edit published since) so lines it captured then
     * still name the same headings.
     */
    private class Mutation(val loaded: DocumentUiState.Loaded, private val path: List<EditStep>) {
        /** Where the heading at line [line] of the tap-time document is now; null when it's gone. */
        fun line(line: Int): Int? = path.fold(line as Int?) { l, step -> l?.let(step::heading) }

        fun lines(lines: Set<Int>): Set<Int> = lines.mapNotNullTo(mutableSetOf(), this::line)

        /** [h], as it is in the live document. */
        fun headline(h: OrgHeadline): OrgHeadline? = line(h.lineIndex)?.let(loaded.document::headlineAtLine)

        /** A non-heading line (a checklist item) of the tap-time document, followed to the live one. */
        fun bodyLine(line: Int): Int? = path.fold(line as Int?) { l, step -> l?.let(step::bodyLine) }
    }

    /**
     * Run [block] as the next document edit, once every edit asked for before
     * it has finished. It sees the live state, and translates the lines it was
     * handed through those edits (see [Mutation]); when the document was
     * replaced from outside meanwhile (a sync or another app), the edit is
     * dropped with a toast rather than applied to the wrong headings.
     *
     * With [lockVault], the edit runs under the vault's write lock and first
     * re-reads the file: when the disk moved past the document on screen (a
     * clock, widget or Agenda write that wasn't reloaded yet), the disk version
     * is shown and the edit dropped with the same toast, instead of saving over
     * that write. Clock edits pass false: [ClockService] takes the lock and
     * re-reads the file itself.
     */
    private fun mutate(
        followLines: Boolean = true,
        lockVault: Boolean = true,
        block: suspend Mutation.() -> Unit,
    ) {
        val asked = _state.value as? DocumentUiState.Loaded ?: return
        editsInFlight++
        viewModelScope.launch {
            try {
                editLock.withLock {
                    val vault = vaultFlow.value
                    if (!lockVault || vault == null) {
                        runMutation(asked, followLines, block)
                    } else {
                        vault.withWriteLock {
                            if (vault.revision(asked.fileName) == null && pending?.fileName != asked.fileName) {
                                // Deleted or renamed elsewhere (a sync): saving would bring the old file back.
                                showToast(UiText.res(R.string.outline_edit_file_gone))
                            } else if (diskMovedOn(vault, asked.fileName)) {
                                showToast(UiText.res(R.string.outline_edit_stale))
                            } else {
                                val before = undoSnapshot
                                runMutation(asked, followLines, block)
                                // Still under the lock: what the files hold now is
                                // exactly what this mutation left for UNDO to find.
                                val snap = undoSnapshot
                                if (snap != null && snap !== before && snap.guard == null) {
                                    undoSnapshot = snap.copy(guard = vault.undoFilesNow(snap.files))
                                }
                            }
                        }
                    }
                }
            } finally {
                if (--editsInFlight == 0) editTrail.clear()
            }
        }
    }

    private suspend fun runMutation(
        asked: DocumentUiState.Loaded,
        followLines: Boolean,
        block: suspend Mutation.() -> Unit,
    ) {
        val live = _state.value as? DocumentUiState.Loaded
        if (live == null || live.fileName != asked.fileName) return
        val path = if (followLines) pathBetween(asked.document, live.document) else emptyList()
        if (path == null) {
            showToast(UiText.res(R.string.outline_edit_stale))
            return
        }
        Mutation(live, path).block()
    }

    /**
     * Whether [fileName] on disk is no longer the document on screen, and if so
     * shows the disk version. Never while the editor holds an unsaved buffer for
     * the file: the screen then shows that buffer, not the disk, on purpose.
     * [Vault.open] is cached by (mtime, size), so this costs a stat.
     */
    private suspend fun diskMovedOn(vault: Vault, fileName: String): Boolean {
        if (pending?.fileName == fileName) return false
        val live = _state.value as? DocumentUiState.Loaded ?: return false
        if (live.fileName != fileName) return false
        val disk = vault.open(fileName) ?: return false
        if (disk.text == live.document.text) return false
        dropSelectionIfChanged(fileName, disk)
        _state.value = DocumentUiState.Loaded(fileName, disk)
        return true
    }

    /** The [editTrail] steps leading from [from] to [to]; null when [to] didn't come from [from] by them. */
    private fun pathBetween(from: OrgDocument, to: OrgDocument): List<EditStep>? {
        var doc = from
        val path = mutableListOf<EditStep>()
        for (step in editTrail) {
            if (sameDocument(doc, to)) break
            if (sameDocument(step.before, doc)) {
                path += step
                doc = step.after
            }
        }
        return path.takeIf { sameDocument(doc, to) }
    }

    /**
     * Publish an edit's [after] in place of [before]. [remap] carries each
     * heading line of [before] to its line in [after] when the edit knows it
     * (moves, bulk edits); [uiRemap] is what the outline's collapsed set follows.
     */
    private fun publish(
        fileName: String,
        before: OrgDocument,
        after: OrgDocument,
        remap: ((Int) -> Int?)? = null,
        uiRemap: ((Int) -> Int?)? = remap,
    ) {
        if (editsInFlight > 1) editTrail += EditStep(before, after, remap)
        _state.value = DocumentUiState.Loaded(fileName, after, uiRemap)
    }

    // --- structural outline operations (PRD §5.3) ---

    /**
     * Single-step undo: the pre-mutation text of every file the mutation touched.
     * [cancelOnUndo] is work the mutation deferred until its UNDO window ran out
     * (a heading delete's attachment deletion); UNDO cancels it. [guard] adds
     * what each file held right after the mutation, so UNDO can refuse when a
     * sync or another edit changed it since; [mutate] stamps it under the lock.
     */
    private data class UndoSnapshot(
        val files: List<Pair<String, String>>,
        val cancelOnUndo: Job? = null,
        val guard: List<UndoFile>? = null,
    ) {
        constructor(undo: List<UndoFile>) : this(undo.map { it.fileName to it.before }, guard = undo)
    }

    private var undoSnapshot: UndoSnapshot? = null

    /** Lets attach dirs follow subtrees that an edit moved into another file (experimental). */
    private fun followAttachments(writes: List<FileRewrite>, action: FollowAction) {
        if (writes.map { it.file }.distinct().size > 1) app.attachmentFollow.filesRewritten(writes, action)
    }

    fun undo() {
        if (undoSnapshot == null) return
        val vault = vaultFlow.value ?: return
        // Restores whole files, so no line it was asked with needs following.
        mutate(followLines = false) {
            // Read under the lock: an edit that was still running when UNDO was
            // tapped has replaced the snapshot with its own by now.
            val snap = undoSnapshot ?: return@mutate
            undoSnapshot = null
            _snack.value = null
            // A sync or another edit changed a file since: restoring would drop it.
            // Checked before anything below lets go of the editor's buffer.
            if (snap.guard?.any { vault.open(it.fileName)?.text != it.after } == true) {
                showToast(UiText.res(R.string.undo_file_changed))
                return@mutate
            }
            // The focused line indexes the pre-undo document; don't let the
            // command bar act on whatever headline lands there after restore.
            _selectedLines.value = emptySet()
            // The snapshot predates whatever the editor is holding, so restoring it
            // would put the file back behind an unsaved buffer that could then clobber
            // it again; the editor lets go of the buffer instead.
            if (pending != null) {
                pending = null
                onPendingPersisted()
            }
            snap.cancelOnUndo?.cancel()
            val rewrites = if (snap.files.size > 1) {
                snap.files.mapNotNull { (name, text) ->
                    val current = if (name == loaded.fileName) loaded.document.text else vault.open(name)?.text
                    current?.let { FileRewrite(name, it, text) }
                }
            } else {
                emptyList()
            }
            snap.files.forEach { (name, text) ->
                vault.save(name, text)
                sync.requestReindex(name, text, "undo")
            }
            followAttachments(rewrites, FollowAction.Undone)
            snap.files.firstOrNull { it.first == loaded.fileName }?.let { (_, text) ->
                val doc = withContext(dispatchers.default) {
                    OrgParser.parse(text, loaded.document.keywords)
                }
                publish(loaded.fileName, loaded.document, doc)
            }
            showToast(UiText.res(R.string.outline_undone))
        }
    }

    /**
     * Favoriting needs a stable `:ID:`/`:CUSTOM_ID:` on [headline] so the favorite survives
     * line drift from later edits; writes an `:ID:` only when it has neither already (never
     * overwrites an intentionally-set one). Grove used to write a UUID `:CUSTOM_ID:` here;
     * those are still honored when present. Goes through this class's own [_state] (like
     * every other mutation here) instead of a standalone vault read/write, so the id becomes
     * part of the same in-memory document lineage subsequent edits build from. Otherwise the
     * very next outline edit in this session would rebuild its saved text from a
     * pre-favorite snapshot and silently drop the id (the bug this was written to fix).
     * [onResolved] receives the heading's existing or newly-written id.
     */
    fun ensureStableId(headline: OrgHeadline, onResolved: (String?) -> Unit) {
        val existing = headline.id ?: headline.customId
        if (existing != null) {
            onResolved(existing)
            return
        }
        if (_state.value !is DocumentUiState.Loaded) return onResolved(null)
        vaultFlow.value ?: return onResolved(null)
        mutate {
            val h = this.headline(headline) ?: return@mutate onResolved(null)
            (h.id ?: h.customId)?.let { return@mutate onResolved(it) }
            val newId = orgIds(1).single()
            val newText = withContext(dispatchers.default) {
                OrgMutations.upsertProperty(loaded.document, h, "ID", newId)
            }
            val newDoc = withContext(dispatchers.default) {
                OrgParser.parse(newText, loaded.document.keywords)
            }
            publish(loaded.fileName, loaded.document, newDoc)
            saveDoc(loaded.fileName, newText, "favorite added id", newDoc)
            onResolved(newId)
        }
    }

    /**
     * Read-mode metadata sheet: pin/unpin [headline] to the nav drawer's Favorites.
     * Adds resolve a stable `:ID:` first (via [ensureStableId]) so the favorite
     * survives external edits that shift line numbers.
     */
    fun toggleFavorite(headline: OrgHeadline) {
        val loaded = _state.value as? DocumentUiState.Loaded ?: return
        val fileName = loaded.fileName
        viewModelScope.launch {
            val existing = favoritesRepository.favorites.first().firstOrNull { it.matches(headline) }
            if (existing != null) {
                favoritesRepository.removeFavorite(existing.fileName, existing.lineIndex, existing.customId)
                showToast(UiText.res(R.string.outline_favorite_removed))
            } else {
                ensureStableId(headline) { customId ->
                    viewModelScope.launch {
                        favoritesRepository.addFavorite(
                            FavoriteNote(fileName, headline.lineIndex, headline.title, customId),
                        )
                    }
                    showToast(UiText.res(R.string.outline_favorite_added))
                }
            }
        }
    }

    /**
     * Favorite toggle for a file's heading-less intro. The favorite is keyed at
     * [INTRO_LINE_INDEX] (no `:CUSTOM_ID:`, since there's no heading to write one on),
     * so favoriting the intro never forces a blank heading onto the file.
     */
    fun toggleIntroFavorite() {
        val loaded = _state.value as? DocumentUiState.Loaded ?: return
        val doc = loaded.document
        val fileName = loaded.fileName
        if (!doc.hasIntro) return
        viewModelScope.launch {
            val existing = favoritesRepository.favorites.first()
                .firstOrNull { it.fileName == fileName && it.lineIndex == INTRO_LINE_INDEX }
            if (existing != null) {
                favoritesRepository.removeFavorite(fileName, INTRO_LINE_INDEX, null)
                showToast(UiText.res(R.string.outline_favorite_removed))
            } else {
                val title = doc.introTitle.ifBlank { fileName.removeSuffix(".org") }
                favoritesRepository.addFavorite(FavoriteNote(fileName, INTRO_LINE_INDEX, title, null))
                showToast(UiText.res(R.string.outline_favorite_added))
            }
        }
    }

    /**
     * A metadata action was invoked on a file's intro, the heading-less content
     * before its first heading, which has
     * no headline to hang metadata on. In one atomic edit: insert a blank
     * top-level heading directly above the content (so the content becomes its
     * body), then apply [mutate] to that heading. [describe] is the metadata
     * action's own toast (shown alongside the "added a heading" snack).
     * Publishes the new heading's line via [introPromotedLine] so the read
     * screen can re-open it as a normal note. Undoable in a single step.
     */
    fun withIntroHeading(describe: String, mutate: (OrgDocument, OrgHeadline) -> String) {
        vaultFlow.value ?: return
        this.mutate {
            if (!loaded.document.hasIntro) return@mutate
            val (_, newLine, finalDoc) = withContext(dispatchers.default) {
                val (wrapped, line) = OrgMutations.wrapIntroInHeading(loaded.document)
                val wrappedDoc = OrgParser.parse(wrapped, loaded.document.keywords)
                val h = wrappedDoc.headlineAtLine(line)
                    ?: return@withContext Triple(wrapped, line, wrappedDoc)
                val text = mutate(wrappedDoc, h)
                Triple(text, line, OrgParser.parse(text, loaded.document.keywords))
            }
            val recounted = withContext(dispatchers.default) { CookieRecount.recount(loaded.document, finalDoc) }
            undoSnapshot = UndoSnapshot(listOf(loaded.fileName to loaded.document.text))
            publish(loaded.fileName, loaded.document, recounted)
            saveDoc(loaded.fileName, recounted.text, "intro promoted to heading", recounted)
            showSnack(UiText.res(R.string.outline_intro_heading_added))
            if (describe.isNotEmpty()) showToast(describe)
            _introPromotedLine.value = newLine
        }
    }

    /**
     * Apply an undoable structural edit to each heading at [lines] (see
     * [OrgMutations.applyToEach]): one undo snapshot for the whole batch, publish
     * the in-memory parse immediately, persist and sync in the background. The
     * selection follows the headings to their new lines.
     */
    private fun applyStructure(
        lines: Set<Int>,
        op: OrgMutations.StructureOp,
        text: StructureText,
        afterUndoWindow: (suspend (fileName: String) -> Unit)? = null,
    ) {
        vaultFlow.value ?: return
        mutate {
            val lines = this.lines(lines)
            val result = withContext(dispatchers.default) {
                OrgMutations.applyToEach(loaded.document, lines, op)
            }
            if (result == null) {
                text.blocked?.let(::showToast)
                return@mutate
            }
            if (op == OrgMutations.StructureOp.DELETE) {
                val doc = loaded.document
                lines.mapNotNull(doc::headlineAtLine).forEach { h ->
                    dropFavoritesInRange(doc, loaded.fileName, h.lineIndex until doc.subtreeEndLine(h))
                }
            }
            // Not viewModelScope: leaving the screen before the window ends
            // doesn't cancel what the user confirmed; only UNDO does.
            val deferred = afterUndoWindow?.let { work ->
                val fileName = loaded.fileName
                app.appScope.launch {
                    delay(UNDO_WINDOW_MS)
                    work(fileName)
                }
            }
            undoSnapshot = UndoSnapshot(listOf(loaded.fileName to loaded.document.text), deferred)
            val newDoc = withContext(dispatchers.default) { CookieRecount.recount(loaded.document, result.doc) }
            _selectedLines.value = _selectedLines.value.mapNotNull(result.remap).toSet()
            publish(loaded.fileName, loaded.document, newDoc, result.remap)
            saveDoc(loaded.fileName, newDoc.text, "outline edit", newDoc)
            showSnack(
                when {
                    result.attempted == 1 -> UiText.res(text.single)
                    result.applied == result.attempted -> UiText.plural(text.all, result.applied)
                    else -> UiText.plural(text.partial, result.attempted, result.applied, result.attempted)
                }
            )
        }
    }

    fun moveUp(headline: OrgHeadline) = moveUp(setOf(headline.lineIndex))
    fun moveDown(headline: OrgHeadline) = moveDown(setOf(headline.lineIndex))
    fun promote(headline: OrgHeadline) = promote(setOf(headline.lineIndex))
    fun demote(headline: OrgHeadline) = demote(setOf(headline.lineIndex))

    /**
     * The messages of one [applyStructure] command: [single] when one heading
     * moved, [all] (count = moved) when every selected one did, [partial]
     * (count = selected; args moved, selected) otherwise, and [blocked] when
     * none could (null = no toast).
     */
    private class StructureText(
        @StringRes val single: Int,
        @PluralsRes val all: Int,
        @PluralsRes val partial: Int,
        val blocked: UiText?,
    )

    fun moveUp(lines: Set<Int>) = applyStructure(
        lines, OrgMutations.StructureOp.MOVE_UP,
        StructureText(
            R.string.outline_moved_up, R.plurals.outline_moved_up_n, R.plurals.outline_moved_up_partial,
            UiText.res(R.string.outline_move_blocked),
        ),
    )

    fun moveDown(lines: Set<Int>) = applyStructure(
        lines, OrgMutations.StructureOp.MOVE_DOWN,
        StructureText(
            R.string.outline_moved_down, R.plurals.outline_moved_down_n, R.plurals.outline_moved_down_partial,
            UiText.res(R.string.outline_move_blocked),
        ),
    )

    fun promote(lines: Set<Int>) = applyStructure(
        lines, OrgMutations.StructureOp.PROMOTE,
        StructureText(
            R.string.outline_promoted, R.plurals.outline_promoted_n, R.plurals.outline_promoted_partial,
            UiText.res(R.string.outline_promote_blocked),
        ),
    )

    fun demote(lines: Set<Int>) = applyStructure(
        lines, OrgMutations.StructureOp.DEMOTE,
        StructureText(
            R.string.outline_demoted, R.plurals.outline_demoted_n, R.plurals.outline_demoted_partial,
            UiText.res(if (lines.size > 1) R.string.outline_demote_blocked_many else R.string.outline_demote_blocked_one),
        ),
    )

    /**
     * Delete the subtrees at [lines] (undoable). With [attachments] (the user
     * ticked "Also delete attachments" in the 1n-style sheet), their attach dirs
     * are deleted once the UNDO window runs out; UNDO cancels that. Each dir is
     * re-checked right before: one whose ID turned up again in the file or in
     * another file of the same directory is kept.
     */
    fun deleteNotes(lines: Set<Int>, attachments: AttachmentInventory? = null) {
        val lifecycle = app.attachmentLifecycle()
        val work: (suspend (String) -> Unit)? =
            if (lifecycle == null || attachments == null || attachments.isEmpty) null else { fileName ->
                val vault = vaultFlow.value
                withContext(dispatchers.io) {
                    val ids = vault?.open(fileName)?.text?.let(::orgIdsIn).orEmpty()
                    runCatching {
                        lifecycle.deleteDirs(fileName, attachments) { id -> id in ids || lifecycle.heldInDir(fileName, id) }
                    }
                }
            }
        applyStructure(
            lines, OrgMutations.StructureOp.DELETE,
            StructureText(
                R.string.outline_note_deleted, R.plurals.outline_deleted_n, R.plurals.outline_deleted_partial,
                blocked = null,
            ),
            afterUndoWindow = work,
        )
    }

    /**
     * The attach dirs the subtrees at [lines] own (design 10.4), for the Outline
     * delete sheet. Empty when attachments are off or there are none, in which
     * case the plain delete dialog shows.
     */
    suspend fun headingDeleteAttachments(lines: Set<Int>): AttachmentInventory {
        val lifecycle = app.attachmentLifecycle() ?: return AttachmentInventory.Empty
        val loaded = _state.value as? DocumentUiState.Loaded ?: return AttachmentInventory.Empty
        return withContext(dispatchers.io) {
            runCatching { lifecycle.inventoryForSubtrees(loaded.fileName, loaded.document, lines) }
                .getOrDefault(AttachmentInventory.Empty)
        }
    }

    /**
     * Same-session cleanup for an in-app delete/refile: a favorite whose *current* position
     * falls in the removed subtree's range is dropped. [document] is the pre-edit document
     * (the mutation hasn't been applied to [_state] yet at the call sites below), so a
     * favorite's stable customId still resolves against it even though the subtree is about to
     * be deleted/moved out of the file. Resolving by customId here — instead of trusting the
     * favorite's stored lineIndex directly — matters because that stored value is only a
     * snapshot from whenever the favorite was added: any unrelated edit elsewhere in the file
     * since then (adding/removing lines above it) shifts the note's true line without ever
     * updating the stored one, so a stale lineIndex can coincidentally land inside a range being
     * removed even though the favorited note itself isn't part of it. Favorites with no
     * customId (pre-id favorites) fall back to the raw stored lineIndex, same as elsewhere.
     */
    private fun dropFavoritesInRange(document: OrgDocument, fileName: String, range: IntRange) {
        viewModelScope.launch {
            favoritesRepository.favorites.first()
                .filter { it.fileName == fileName }
                .filter { fav ->
                    val currentLine = fav.customId
                        ?.let { document.findByCustomId(it) ?: document.findById(it) }
                        ?.lineIndex
                        ?: fav.lineIndex
                    currentLine in range
                }
                .forEach { favoritesRepository.removeFavorite(it.fileName, it.lineIndex, it.customId) }
        }
    }

    /** Create a blank child note and report its line index so the caller can open the editor. */
    fun newChild(headline: OrgHeadline, onCreated: (Int) -> Unit) = newNote(onCreated) { doc, options ->
        this.headline(headline)?.let { OrgMutations.newChild(doc, it, "", options) }
    }

    /** Insert menu: blank sibling note immediately above [headline] (same level). */
    fun insertSiblingAbove(headline: OrgHeadline, onCreated: (Int) -> Unit) = newNote(onCreated) { doc, options ->
        this.headline(headline)?.let { OrgMutations.insertSiblingAbove(doc, it, "", options) }
    }

    /** Insert menu: blank sibling note immediately below [headline]'s subtree (same level). */
    fun insertSiblingBelow(headline: OrgHeadline, onCreated: (Int) -> Unit) = newNote(onCreated) { doc, options ->
        this.headline(headline)?.let { OrgMutations.insertSiblingBelow(doc, it, "", options) }
    }

    /** Outline FAB: add a blank top-level note to this notebook (PRD §5.3). */
    fun newTopLevelNote(onCreated: (Int) -> Unit) = newNote(onCreated) { doc, options ->
        OrgMutations.newTopLevel(doc, "", options)
    }

    /** [insert] returns the new text and the new heading's line, or null when its anchor heading is gone. */
    private fun newNote(
        onCreated: (Int) -> Unit,
        insert: Mutation.(OrgDocument, OrgMutations.NewNoteOptions) -> Pair<String, Int>?,
    ) {
        vaultFlow.value ?: return
        mutate {
            val settings = settingsRepository.settings.first()
            val (newText, lineIndex) = insert(
                loaded.document,
                OrgMutations.NewNoteOptions(
                    id = if (settings.addIdToNewNotes) orgIds(1).single() else null,
                    createdAt = if (settings.addCreatedToNewNotes) LocalDateTime.now() else null,
                ),
            ) ?: return@mutate
            val newDoc = withContext(dispatchers.default) {
                CookieRecount.recount(loaded.document, OrgParser.parse(newText, loaded.document.keywords))
            }
            publish(loaded.fileName, loaded.document, newDoc)
            saveDoc(loaded.fileName, newDoc.text, "note added", newDoc)
            onCreated(lineIndex)
        }
    }

    /**
     * Swipe-right quick action: set the TODO state to exactly the keyword the
     * user picked from the state sheet (null = clear it). Picking a done-type
     * keyword applies full org-todo "mark done" semantics: a repeating
     * SCHEDULED/DEADLINE advances instead of closing, otherwise a CLOSED stamp
     * is written; leaving a done-type keyword (including clearing it to none)
     * drops that stamp, via [OrgMutations.changeKeyword], so marking a task
     * done/reopening it from the outline behaves the same as from the metadata
     * sheet, Search's state sheet, or the agenda swipe.
     */
    fun setState(headline: OrgHeadline, keyword: String?) {
        val vault = vaultFlow.value ?: return
        if (headline.keyword == keyword) return
        mutate {
            val headline = this.headline(headline) ?: return@mutate
            if (headline.keyword == keyword) return@mutate
            val settings = settingsRepository.settings.first()
            when (
                val result = AutoArchive.apply(
                    vault, settings, loaded.document, loaded.fileName, headline, keyword, LocalDateTime.now(),
                )
            ) {
                is StateChangeResult.Plain -> {
                    publish(loaded.fileName, loaded.document, result.doc)
                    val after = result.doc.headlines.firstOrNull { it.lineIndex == headline.lineIndex }
                    after?.let { advancedRepeatingPlanning(headline, it, keyword, loaded.document.keywords) }
                        ?.takeIf { it.any }
                        ?.let { _repeatAdvanced.value = RepeatAdvance(headline.lineIndex, it, ++eventId) }
                    saveDoc(loaded.fileName, result.text, "state set", result.doc)
                    // A recurring task keeps its keyword and just moves its date, so say where it went.
                    val next = after?.let { nextRepeatOccurrence(headline, it) }
                    if (next != null) {
                        undoSnapshot = UndoSnapshot(listOf(loaded.fileName to loaded.document.text))
                        showSnack(markedDoneMessage(next, LocalDate.now()))
                    } else {
                        showToast(UiText.res(R.string.metadata_toast_state, keyword ?: UiText.res(R.string.metadata_toast_none)))
                    }
                }
                is StateChangeResult.Archived -> {
                    undoSnapshot = UndoSnapshot(
                        if (result.sourceFile == result.destFile) {
                            listOf(result.sourceFile to loaded.document.text)
                        } else {
                            listOf(loaded.fileName to loaded.document.text, result.destFile to result.destTextBefore)
                        }
                    )
                    _selectedLines.value = emptySet()
                    publish(loaded.fileName, loaded.document, result.sourceDoc)
                    if (result.destFile != loaded.fileName) vault.save(result.destFile, result.destText)
                    saveDoc(loaded.fileName, result.sourceText, "state set", result.sourceDoc)
                    if (result.destFile != loaded.fileName) {
                        followAttachments(
                            listOf(
                                FileRewrite(loaded.fileName, loaded.document.text, result.sourceText),
                                FileRewrite(result.destFile, result.destTextBefore, result.destText),
                            ),
                            FollowAction.Archived,
                        )
                    }
                    showSnack(UiText.res(R.string.snack_marked_done_refiled, result.label))
                }
            }
        }
    }

    /**
     * Read mode: tap a checklist item's box to toggle it done ([lineIndex] is
     * absolute into the document — a [BlockParser.ListItem]'s body-relative line
     * plus the owning headline's `bodyStart`).
     */
    fun toggleChecklistDone(lineIndex: Int) =
        mutateChecklistItem(lineIndex, OrgMutations::toggleCheckboxDone)

    /** Read mode: long-press a checklist item's box to toggle it in-progress. */
    fun toggleChecklistProgress(lineIndex: Int) =
        mutateChecklistItem(lineIndex, OrgMutations::toggleCheckboxProgress)

    private fun mutateChecklistItem(lineIndex: Int, mutate: (OrgDocument, Int) -> String?) {
        vaultFlow.value ?: return
        this.mutate {
            val lineIndex = bodyLine(lineIndex) ?: return@mutate
            val newText = withContext(dispatchers.default) {
                mutate(loaded.document, lineIndex)
            } ?: return@mutate
            val newDoc = withContext(dispatchers.default) {
                CookieRecount.recount(loaded.document, OrgParser.parse(newText, loaded.document.keywords))
            }
            publish(loaded.fileName, loaded.document, newDoc)
            saveDoc(loaded.fileName, newDoc.text, "checklist toggled", newDoc)
        }
    }

    fun setScheduled(headline: OrgHeadline, ts: OrgTimestamp?) =
        setPlanning(headline, R.string.planning_toast_scheduled, R.string.planning_toast_scheduled_cleared, ts) { d, h ->
            OrgMutations.setScheduled(d, h, ts)
        }

    fun setDeadline(headline: OrgHeadline, ts: OrgTimestamp?) =
        setPlanning(headline, R.string.planning_toast_deadline, R.string.planning_toast_deadline_cleared, ts) { d, h ->
            OrgMutations.setDeadline(d, h, ts)
        }

    /** Read mode's metadata sheet: priority/tag chips write straight to disk. */
    fun setPriority(headline: OrgHeadline, priority: Char?) {
        vaultFlow.value ?: return
        mutate {
            val headline = this.headline(headline) ?: return@mutate
            val (newText, newDoc) = withContext(dispatchers.default) {
                val text = OrgMutations.setPriority(loaded.document, headline, priority)
                text to OrgParser.parse(text, loaded.document.keywords)
            }
            publish(loaded.fileName, loaded.document, newDoc)
            saveDoc(loaded.fileName, newText, "priority set", newDoc)
            showToast(UiText.res(R.string.metadata_toast_priority, priority?.let { "#$it" } ?: UiText.res(R.string.metadata_toast_none)))
        }
    }

    fun setTags(headline: OrgHeadline, tags: List<String>) {
        vaultFlow.value ?: return
        mutate {
            val headline = this.headline(headline) ?: return@mutate
            val (newText, newDoc) = withContext(dispatchers.default) {
                val text = OrgMutations.setTags(loaded.document, headline, tags)
                text to OrgParser.parse(text, loaded.document.keywords)
            }
            publish(loaded.fileName, loaded.document, newDoc)
            saveDoc(loaded.fileName, newText, "tags set", newDoc)
        }
    }

    /**
     * Both planning dates in one edit: what the Dates screen commits. The toast
     * names whichever dates survived so clearing one is still acknowledged.
     */
    fun setPlanningDates(headline: OrgHeadline, dates: PlanningDates) {
        vaultFlow.value ?: return
        mutate {
            val headline = this.headline(headline) ?: return@mutate
            val (newText, newDoc) = withContext(dispatchers.default) {
                val text = OrgMutations.setPlanningAndActiveTimestamps(loaded.document, headline, dates)
                text to OrgParser.parse(text, loaded.document.keywords)
            }
            publish(loaded.fileName, loaded.document, newDoc)
            saveDoc(loaded.fileName, newText, "planning edit", newDoc)
            val fmt = LocalDates.formatter("EEEMMMd", "EEE, MMM d")
            val parts = listOfNotNull(
                dates.scheduled?.let { app.getString(R.string.planning_toast_scheduled, it.date.format(fmt)) },
                dates.deadline?.let { app.getString(R.string.planning_toast_deadline, it.date.format(fmt)) },
                dates.active.firstOrNull()?.let {
                    if (dates.active.size > 1) app.getString(R.string.planning_toast_event_more, it.date.format(fmt), dates.active.size - 1)
                    else app.getString(R.string.planning_toast_event, it.date.format(fmt))
                },
            )
            showToast(
                if (parts.isEmpty()) UiText.res(R.string.planning_toast_cleared)
                else UiText.raw(parts.joinToString("  ·  ")) // the parts are already translated
            )
        }
    }

    /** [setLabel] takes the formatted date; [clearedLabel] is shown when [ts] is null. */
    private fun setPlanning(
        headline: OrgHeadline,
        @StringRes setLabel: Int,
        @StringRes clearedLabel: Int,
        ts: OrgTimestamp?,
        block: (OrgDocument, OrgHeadline) -> String,
    ) {
        vaultFlow.value ?: return
        mutate {
            val headline = this.headline(headline) ?: return@mutate
            val (newText, newDoc) = withContext(dispatchers.default) {
                val text = block(loaded.document, headline)
                text to OrgParser.parse(text, loaded.document.keywords)
            }
            publish(loaded.fileName, loaded.document, newDoc)
            saveDoc(loaded.fileName, newText, "planning edit", newDoc)
            showToast(
                if (ts == null) UiText.res(clearedLabel)
                else UiText.res(setLabel, LocalDates.format(ts.date, "EEEMMMd", "EEE, MMM d"))
            )
        }
    }

    /** Metadata sheet's "Generate org-id": writes a fresh `:ID:` into the heading's PROPERTIES drawer. */
    fun generateId(headline: OrgHeadline) {
        vaultFlow.value ?: return
        mutate {
            val headline = this.headline(headline) ?: return@mutate
            val newId = orgIds(1).single()
            val (newText, newDoc) = withContext(dispatchers.default) {
                val text = OrgMutations.upsertProperty(loaded.document, headline, "ID", newId)
                text to OrgParser.parse(text, loaded.document.keywords)
            }
            publish(loaded.fileName, loaded.document, newDoc)
            saveDoc(loaded.fileName, newText, "org-id generated", newDoc)
            showToast(UiText.res(R.string.metadata_toast_org_id_generated))
        }
    }

    // --- clocking ---

    /** The switch and resolve dialogs this screen's clock-ins wait on; shown by `ClockDialogsHost`. */
    val clockActions = ClockActions()

    /**
     * Clock in on [headline] (`org-clock-in`), closing whatever clock runs
     * elsewhere once the switch (or resolve) dialog is answered: [fixes] and
     * [switchConfirmed] carry those answers. With no unsaved editor buffer the
     * clock goes straight to disk. With one, a heading inside it is clocked in
     * the buffer only, nothing is saved, and the editor picks the change up;
     * clocks running in other files are still closed on disk. Runs as a
     * [mutate] edit, so it lands after any edit asked for before it.
     */
    fun clockIn(headline: OrgHeadline, fixes: Map<ClockId, ClockFix> = emptyMap(), switchConfirmed: Boolean = false) {
        // ClockService takes the vault's write lock itself.
        mutate(lockVault = false) {
            val h = this.headline(headline) ?: return@mutate
            val region = pendingRegion(loaded, h)
            val result = if (region != null) {
                clockService.clockInBuffer(loaded.fileName, region.doc, h.lineIndex - region.offset, fixes, switchConfirmed)
            } else {
                clockService.clockIn(loaded.fileName, h.lineIndex, pendingBase(loaded), fixes, switchConfirmed)
            }
            if (clockActions.offer(result, h.title) { f, confirmed -> clockIn(headline, f, confirmed) }) return@mutate
            applyClockResult(loaded, result, ClockAction.IN, region)
        }
    }

    /** Clock out [headline]'s running clock (`org-clock-out`); in the editor's buffer when it holds the heading. */
    fun clockOut(headline: OrgHeadline) {
        mutate(lockVault = false) {
            val h = this.headline(headline) ?: return@mutate
            val clock = runningClockOf(loaded, h) ?: return@mutate
            val region = pendingRegion(loaded, h)
            val result = if (region != null) {
                ClockActions.bufferResult(clockService.clockOutBuffer(region.doc, h.lineIndex - region.offset))
            } else {
                clockService.clockOut(clock, base = pendingBase(loaded))
            }
            val minutes = when (result) {
                is ClockResult.Done -> result.buffer?.let { ClockActions.loggedMinutes(it, loaded.document.keywords, clock.start) }
                    ?: ClockActions.loggedMinutes(result.writes.firstOrNull { it.fileName == loaded.fileName }?.doc, clock.start)
                else -> null
            }
            applyClockResult(loaded, result, ClockAction.OUT, region, minutes)
        }
    }

    /** Cancel [headline]'s running clock (`org-clock-cancel`): nothing is logged. */
    fun cancelClock(headline: OrgHeadline) {
        mutate(lockVault = false) {
            val h = this.headline(headline) ?: return@mutate
            val clock = runningClockOf(loaded, h) ?: return@mutate
            val region = pendingRegion(loaded, h)
            val result = if (region != null) {
                ClockActions.bufferResult(clockService.cancelBuffer(region.doc, h.lineIndex - region.offset))
            } else {
                clockService.cancel(clock, base = pendingBase(loaded))
            }
            applyClockResult(loaded, result, ClockAction.CANCEL, region)
        }
    }

    private fun runningClockOf(loaded: DocumentUiState.Loaded, headline: OrgHeadline): RunningClock? {
        val open = loaded.document.runningClock(headline)?.start ?: return null
        return RunningClock(ClockId(loaded.fileName, open), headline.lineIndex, headline.title, headline.keyword)
    }

    /** The loaded document when it carries the editor's unsaved buffer, so a clock write keeps it. */
    private fun pendingBase(loaded: DocumentUiState.Loaded): OrgDocument? =
        loaded.document.takeIf { pending?.fileName == loaded.fileName }

    /** The editor's unsaved buffer of this file, parsed, starting at line [offset] of the loaded document. */
    private class PendingRegion(val edit: PendingEdit, val doc: OrgDocument, val offset: Int)

    /**
     * The editor's buffer when it holds [h] (Read mode over unsaved edits), so a
     * clock action on [h] changes the buffer instead of the file; null otherwise.
     * The loaded document is the file with that buffer spliced in at
     * [PendingEdit.lineIndex], so [h]'s line maps into the buffer by that offset.
     */
    private suspend fun pendingRegion(loaded: DocumentUiState.Loaded, h: OrgHeadline): PendingRegion? {
        val p = pending?.takeIf { it.fileName == loaded.fileName } ?: return null
        val doc = withContext(dispatchers.default) { OrgParser.parse(p.text, loaded.document.keywords) }
        val offset = if (p.wholeFile) 0 else p.lineIndex
        val inBuffer = doc.headlines.any { it.lineIndex == h.lineIndex - offset && sameTitle(it.title, h.title) }
        return if (inBuffer) PendingRegion(p, doc, offset) else null
    }

    private suspend fun applyClockResult(
        loaded: DocumentUiState.Loaded,
        result: ClockResult,
        action: ClockAction,
        region: PendingRegion? = null,
        minutes: Int? = null,
    ) {
        val message = ClockActions.message(action, result, minutes) ?: return
        when (result) {
            is ClockResult.Done -> {
                val buffer = result.buffer
                if (region != null && buffer != null) {
                    // Into the editor's buffer only: it saves it, and its own
                    // undo covers it, so no Undo here (ours would drop the buffer).
                    pending = region.edit.copy(text = buffer)
                    onPendingBufferChanged(buffer)
                    val spliced = withContext(dispatchers.default) {
                        val text = if (region.edit.wholeFile) {
                            buffer
                        } else {
                            loaded.document.headlineAtLine(region.offset)
                                ?.let { OrgMutations.replaceSubtree(loaded.document, it, buffer) }
                        }
                        text?.let { OrgParser.parse(it, loaded.document.keywords) }
                    }
                    spliced?.let { publish(loaded.fileName, loaded.document, it) }
                    undoSnapshot = null
                    showToast(message)
                    return
                }
                result.writes.firstOrNull { it.fileName == loaded.fileName }?.let { write ->
                    if (pending?.fileName == loaded.fileName) {
                        // The buffer went to disk with the clock line; the editor lets it go.
                        pending = null
                        onPendingPersisted()
                    }
                    // A switch can close a clock above this heading too, moving it.
                    publish(loaded.fileName, loaded.document, write.doc, headingRemap(loaded.document, write.doc))
                }
                undoSnapshot = UndoSnapshot(ClockActions.undoFiles(result))
                showSnack(message)
            }
            ClockResult.NotFound -> {
                showToast(message)
                load(loaded.fileName, refreshTags = false)
            }
            else -> showToast(message)
        }
    }

    /** Outline swipe "Note" action: org's C-c C-z, logged into the LOGBOOK drawer. */
    fun addNote(headline: OrgHeadline, note: String) {
        vaultFlow.value ?: return
        if (note.isBlank()) return
        mutate {
            val headline = this.headline(headline) ?: return@mutate
            val (newText, newDoc) = withContext(dispatchers.default) {
                val now = LocalDateTime.now()
                val stamp = OrgTimestamp(
                    now.toLocalDate(),
                    time = now.toLocalTime().withSecond(0).withNano(0),
                    active = false,
                )
                val text = OrgMutations.appendLogbookNote(loaded.document, headline, note.trim(), stamp)
                text to OrgParser.parse(text, loaded.document.keywords)
            }
            publish(loaded.fileName, loaded.document, newDoc)
            saveDoc(loaded.fileName, newText, "note added", newDoc)
            showToast(UiText.res(R.string.metadata_toast_note_added))
        }
    }

    // --- bulk metadata (outline "Move & indent" selection) ---

    /**
     * The metadata sheet's state chips for several headings: each gets
     * [keyword] with the same done/repeat/auto-archive semantics as [setState]
     * (see [AutoArchive.applyToEach]). One undo step covers the whole batch,
     * archive destinations included.
     */
    fun setStateEach(lines: Set<Int>, keyword: String?) {
        val vault = vaultFlow.value ?: return
        mutate {
            val lines = this.lines(lines)
            val settings = settingsRepository.settings.first()
            // Re-parses the file once per selected heading and again per archived
            // subtree: keep it off the main thread like applyStructure/editEach.
            val result = withContext(dispatchers.default) {
                AutoArchive.applyToEach(
                    vault, settings, loaded.document, loaded.fileName, lines, keyword, LocalDateTime.now(),
                )
            } ?: return@mutate
            undoSnapshot = UndoSnapshot(
                listOf(loaded.fileName to loaded.document.text) +
                    result.destWrites.map { (file, before, _) -> file to before }
            )
            _selectedLines.value = _selectedLines.value.mapNotNull(result.remap).toSet()
            // Once anything was archived the remap is all-null; don't let it fold
            // the outline's collapsed set away.
            publish(
                loaded.fileName, loaded.document, result.sourceDoc,
                remap = result.remap, uiRemap = result.remap.takeIf { result.archivedTo.isEmpty() },
            )
            result.destWrites.forEach { (file, _, after) ->
                vault.save(file, after)
                sync.requestReindex(file, after, "state set")
            }
            saveDoc(loaded.fileName, result.sourceText, "state set", result.sourceDoc)
            followAttachments(
                listOf(FileRewrite(loaded.fileName, loaded.document.text, result.sourceText)) +
                    result.destWrites.map { (file, before, after) -> FileRewrite(file, before, after) },
                FollowAction.Archived,
            )
            val stateMessage = UiText.plural(
                R.plurals.outline_bulk_state, result.changed,
                keyword ?: UiText.res(R.string.metadata_toast_none), result.changed,
            )
            val destinations = result.archivedTo.distinct()
            val refiled = result.archivedTo.size
            showSnack(
                when {
                    destinations.isEmpty() -> stateMessage
                    destinations.size == 1 ->
                        UiText.plural(R.plurals.outline_bulk_state_refiled_to, refiled, stateMessage, refiled, destinations.single())
                    else -> UiText.plural(R.plurals.outline_bulk_state_refiled, refiled, stateMessage, refiled)
                }
            )
        }
    }

    fun setPriorityEach(lines: Set<Int>, priority: Char?) =
        // i18n: sync-log reason
        editEach(lines, "priority set", {
            UiText.plural(R.plurals.outline_bulk_priority, it, priority?.let { p -> "#$p" } ?: UiText.res(R.string.metadata_toast_none), it)
        }) { d, h ->
            if (h.priority == priority) null else OrgMutations.setPriority(d, h, priority)
        }

    /** Adds [add] to and removes [remove] from each heading's own tags, leaving its other tags alone. */
    fun editTagsEach(lines: Set<Int>, add: Collection<String>, remove: Collection<String>) =
        // i18n: sync-log reason
        editEach(lines, "tags set", { UiText.plural(R.plurals.outline_bulk_tags, it) }) { d, h ->
            val tags = (h.tags - remove.toSet() + add).distinct()
            if (tags == h.tags) null else OrgMutations.setTags(d, h, tags)
        }

    fun setPlanningEach(lines: Set<Int>, edit: BulkPlanningEdit) {
        if (edit.isEmpty) return
        // i18n: sync-log reason
        editEach(lines, "planning edit", { UiText.plural(R.plurals.outline_bulk_dates, it) }) { d, h ->
            OrgMutations.setPlanningAndActiveTimestamps(d, h, edit.applyTo(h))
        }
    }

    fun addNoteEach(lines: Set<Int>, note: String) {
        if (note.isBlank()) return
        val now = LocalDateTime.now()
        val stamp = OrgTimestamp(now.toLocalDate(), time = now.toLocalTime().withSecond(0).withNano(0), active = false)
        // i18n: sync-log reason
        editEach(lines, "note added", { UiText.plural(R.plurals.outline_bulk_note_added, it) }) { d, h ->
            OrgMutations.appendLogbookNote(d, h, note.trim(), stamp)
        }
    }

    /** A fresh `:ID:` for each heading that has none yet. */
    fun generateIdEach(lines: Set<Int>) {
        viewModelScope.launch {
            // editEach's reparsing fallback re-runs the edit for every heading, so
            // allocate for both passes; IDs a discarded pass used are never written.
            val ids = ArrayDeque(orgIds(lines.size * 2))
            // i18n: sync-log reason
            editEach(lines, "org-id generated", { UiText.plural(R.plurals.outline_bulk_org_id, it) }) { d, h ->
                if (h.id != null) null else OrgMutations.upsertProperty(d, h, "ID", ids.removeFirst())
            }
        }
    }

    /** Read mode's "Generate org-id" on a note's intro: promotes it to a heading carrying a fresh `:ID:`. */
    fun generateIntroId(describe: String) {
        viewModelScope.launch {
            val id = orgIds(1).single()
            withIntroHeading(describe) { d, h -> OrgMutations.upsertProperty(d, h, "ID", id) }
        }
    }

    /**
     * Apply a section-local [edit] to each heading at [lines] (see
     * [OrgMutations.editEach]) as one undoable step; [message] gets the number
     * of headings that changed.
     */
    private fun editEach(
        lines: Set<Int>,
        syncReason: String,
        message: (Int) -> UiText,
        edit: (OrgDocument, OrgHeadline) -> String?,
    ) {
        vaultFlow.value ?: return
        mutate {
            val lines = this.lines(lines)
            val result = withContext(dispatchers.default) {
                OrgMutations.editEach(loaded.document, lines, edit)
            } ?: return@mutate
            undoSnapshot = UndoSnapshot(listOf(loaded.fileName to loaded.document.text))
            _selectedLines.value = _selectedLines.value.mapNotNull(result.remap).toSet()
            publish(loaded.fileName, loaded.document, result.doc, result.remap)
            saveDoc(loaded.fileName, result.text, syncReason, result.doc)
            showSnack(message(result.applied))
        }
    }

    // --- refile (design spec Gestures screen) ---

    fun startRefile(headline: OrgHeadline) = startRefile(listOf(headline))

    /**
     * Refile several headlines at once; one inside another selected headline's
     * subtree travels with it rather than being moved on its own.
     */
    fun startRefileEach(lines: Set<Int>) {
        val loaded = _state.value as? DocumentUiState.Loaded ?: return
        startRefile(OrgMutations.selectedRoots(loaded.document, lines))
    }

    private fun startRefile(sources: List<OrgHeadline>) {
        val headline = sources.firstOrNull() ?: return
        _refile.value = RefileUiState(sourceLine = headline.lineIndex, sourceLines = sources.map { it.lineIndex })
        viewModelScope.launch {
            // Read file names + note counts from the Room index, not vault.notebooks()
            // (which re-reads and re-parses every .org file just to count level-1
            // headlines). Both columns are already on NotebookEntity.
            val notebooks = database.indexDao().notebooks()
                .sortedBy { it.fileName }
                .map { RefileNotebook(it.fileName, it.noteCount) }
                .toImmutableList()
            val settings = settingsRepository.settings.first()
            // Offered for several headlines only when they all archive to the same place.
            val archiveTarget = (_state.value as? DocumentUiState.Loaded)?.let { loaded ->
                sources
                    .map { ArchiveLocation.resolve(loaded.document, it, AutoArchive.settingsFallback(settings), loaded.fileName) }
                    .distinct()
                    .singleOrNull()
            }
            val lastUsedTarget = settings.lastRefileFile?.let { fileName ->
                ArchiveTarget(fileName, settings.lastRefileHeadingPath.split('/').filter { it.isNotEmpty() })
            }
            _refile.value = _refile.value?.copy(
                notebooks = notebooks, archiveTarget = archiveTarget, lastUsedTarget = lastUsedTarget,
            )
        }
        // Separate so the notebook list never waits on the vault-wide heading query.
        viewModelScope.launch {
            val searchIndex = loadRefileSearchIndex(database.headingOutlines)
            _refile.value = _refile.value?.copy(searchIndex = searchIndex)
        }
    }

    /**
     * A tap on a refile live-search result: leaves the picker exactly where
     * picking that file or heading in the drill-down would (see
     * [withSearchHit]), ready for the usual confirm. False (with a toast) when
     * the file can't be opened or the hit is stale or inside the moved subtree.
     */
    suspend fun refileSelectSearchResult(item: LinkSearchItem): Boolean {
        if (_refile.value == null) return false
        val loaded = _state.value as? DocumentUiState.Loaded ?: return false
        val sameFile = item.fileName == loaded.fileName
        val doc = if (sameFile) loaded.document else vaultFlow.value?.open(item.fileName)
        if (doc == null) {
            showToast(UiText.res(R.string.location_open_failed, item.fileName.removeSuffix(".org")))
            return false
        }
        // Re-read after the open: the sheet may have been dismissed, or its
        // notebook list / index may have landed, while the file was loading.
        val picker = _refile.value ?: return false
        val excluded = if (sameFile) refileExcludedRanges(doc, picker.sourceLines) else emptyList()
        val next = picker.withSearchHit(item, doc, excluded)
        if (next == null) {
            showToast(app.getString(R.string.refile_search_stale_heading))
            return false
        }
        _refile.value = next
        return true
    }

    fun refilePickNotebook(fileName: String) {
        val loaded = _state.value as? DocumentUiState.Loaded ?: return
        viewModelScope.launch {
            val doc = if (fileName == loaded.fileName) loaded.document
            else vaultFlow.value?.open(fileName)
            if (doc == null) {
                showToast(UiText.res(R.string.location_open_failed, fileName.removeSuffix(".org")))
                return@launch
            }
            _refile.value = _refile.value?.copy(pickedFile = fileName, pickedDoc = doc, path = persistentListOf())
        }
    }

    fun refileDrillInto(line: Int) {
        _refile.value = _refile.value?.let { it.copy(path = (it.path + line).toImmutableList()) }
    }

    /** Pop one drill-down level, or return to the notebook list from a file's top level. */
    fun refileBack() {
        _refile.value = _refile.value?.let {
            if (it.path.isNotEmpty()) it.copy(path = it.path.dropLast(1).toImmutableList())
            else it.copy(pickedFile = null, pickedDoc = null)
        }
    }

    fun refileCancel() {
        _refile.value = null
    }

    fun refileConfirm() {
        val picker = _refile.value ?: return
        val loaded = _state.value as? DocumentUiState.Loaded ?: return
        val destFile = picker.pickedFile ?: return
        val headingPath = picker.path.mapNotNull { picker.pickedDoc?.headlineAtLine(it)?.title }
        if (picker.sourceLines.size > 1) {
            _refile.value = null
            refileEachTo(picker.sourceLines.toSet(), destFile, picker.path.lastOrNull(), headingPath)
            return
        }
        val source = loaded.document.headlineAtLine(picker.sourceLine) ?: return
        _refile.value = null
        refileTo(source, destFile, picker.path.lastOrNull(), headingPath)
    }

    /** One-tap archive: refile the source subtree straight to its resolved `ARCHIVE` target, creating any missing file/heading. */
    fun refileToArchive() {
        val picker = _refile.value ?: return
        val target = picker.archiveTarget ?: return
        val loaded = _state.value as? DocumentUiState.Loaded ?: return
        val vault = vaultFlow.value ?: return
        if (picker.sourceLines.size > 1) {
            _refile.value = null
            refileEachToResolvedTarget(
                vault, picker.sourceLines, target,
                archive = true, syncReason = "archive", createFileIfMissing = true,
                archivedAt = LocalDateTime.now(),
            )
            return
        }
        val source = loaded.document.headlineAtLine(picker.sourceLine) ?: return
        _refile.value = null
        mutate {
            val source = this.headline(source) ?: return@mutate
            val sourceEnd = loaded.document.subtreeEndLine(source)
            refileToResolvedTarget(
                loaded, vault, source, target,
                archive = true, syncReason = "archive", createFileIfMissing = true,
                archivedAt = LocalDateTime.now(),
            )
            dropFavoritesInRange(loaded.document, loaded.fileName, source.lineIndex until sourceEnd)
        }
    }

    /** One-tap refile straight to the destination of the most recent successful refile. */
    fun refileToLastUsed() {
        val picker = _refile.value ?: return
        val target = picker.lastUsedTarget ?: return
        val loaded = _state.value as? DocumentUiState.Loaded ?: return
        val vault = vaultFlow.value ?: return
        if (picker.sourceLines.size > 1) {
            _refile.value = null
            refileEachToResolvedTarget(
                vault, picker.sourceLines, target,
                archive = false, syncReason = "refile", createFileIfMissing = false,
            )
            return
        }
        val source = loaded.document.headlineAtLine(picker.sourceLine) ?: return
        _refile.value = null
        mutate {
            val source = this.headline(source) ?: return@mutate
            val sourceEnd = loaded.document.subtreeEndLine(source)
            refileToResolvedTarget(
                loaded, vault, source, target,
                archive = false, syncReason = "refile", createFileIfMissing = false,
            )
            dropFavoritesInRange(loaded.document, loaded.fileName, source.lineIndex until sourceEnd)
        }
    }

    /** Shared refile-to-a-resolved-path logic behind both [refileToArchive] and [refileToLastUsed]. */
    private suspend fun refileToResolvedTarget(
        loaded: DocumentUiState.Loaded,
        vault: Vault,
        source: OrgHeadline,
        target: ArchiveTarget,
        archive: Boolean,
        syncReason: String,
        createFileIfMissing: Boolean,
        archivedAt: LocalDateTime? = null,
    ) {
        val write = AutoArchive.refileSubtree(
            vault, loaded.document, loaded.fileName, source, target, createFileIfMissing, archivedAt,
        )
        if (write == null) {
            showToast(UiText.res(R.string.location_open_failed, target.fileName.removeSuffix(".org")))
            return
        }
        undoSnapshot = UndoSnapshot(
            if (write.sourceFile == write.destFile) {
                listOf(write.sourceFile to loaded.document.text)
            } else {
                listOf(loaded.fileName to loaded.document.text, write.destFile to write.destTextBefore)
            }
        )
        _selectedLines.value = emptySet()
        val newSourceDoc = OrgParser.parse(write.sourceText, loaded.document.keywords)
        publish(loaded.fileName, loaded.document, newSourceDoc)
        if (write.destFile != loaded.fileName) {
            vault.save(write.destFile, write.destText)
            sync.requestReindex(write.destFile, write.destText, syncReason)
        }
        saveDoc(loaded.fileName, write.sourceText, syncReason, newSourceDoc)
        if (write.destFile != loaded.fileName) {
            followAttachments(
                listOf(
                    FileRewrite(loaded.fileName, loaded.document.text, write.sourceText),
                    FileRewrite(write.destFile, write.destTextBefore, write.destText),
                ),
                if (archive) FollowAction.Archived else FollowAction.Refiled,
            )
        }
        showSnack(UiText.res(if (archive) R.string.refile_snack_archived_to else R.string.refile_snack_refiled_to, write.label))
    }

    /** [refileToResolvedTarget] for several headlines, all to [target], as one undo step. */
    private fun refileEachToResolvedTarget(
        vault: Vault,
        lines: List<Int>,
        target: ArchiveTarget,
        archive: Boolean,
        syncReason: String,
        createFileIfMissing: Boolean,
        archivedAt: LocalDateTime? = null,
    ) {
        mutate {
            val lines = lines.mapNotNull(this::line)
            val result = AutoArchive.refileEach(
                vault, loaded.document, loaded.fileName, lines.map { it to target }, createFileIfMissing, archivedAt,
            )
            if (result.labels.isEmpty()) {
                showToast(UiText.res(R.string.location_open_failed, target.fileName.removeSuffix(".org")))
                return@mutate
            }
            commitBulkRefile(
                loaded, vault, lines, result.sourceText, result.sourceDoc, result.destWrites, syncReason,
                UiText.plural(
                    if (archive) R.plurals.refile_snack_archived_n_to else R.plurals.refile_snack_refiled_n_to,
                    result.labels.size, result.labels.size, result.labels.first(),
                ),
                attachAction = if (archive) FollowAction.Archived else FollowAction.Refiled,
            )
        }
    }

    /** [refileTo] for several headlines: all go under the picked heading, in their original order. */
    private fun refileEachTo(lines: Set<Int>, destFile: String, targetLine: Int?, headingPath: List<String>) {
        val vault = vaultFlow.value ?: return
        mutate {
            val lines = this.lines(lines)
            val roots = OrgMutations.selectedRoots(loaded.document, lines)
            val destLabel = destFile.removeSuffix(".org")
            if (destFile == loaded.fileName) {
                val targetLine = targetLine?.let { line(it) ?: return@mutate showToast(UiText.res(R.string.refile_dest_heading_missing)) }
                val targetTitle = targetLine?.let { loaded.document.headlineAtLine(it)?.title }
                // Each root keeps an inherited :DIR: its attachments use, if the new place would resolve another.
                val pins = roots.map { DirPin.of(loaded.document, loaded.fileName, it) }
                val newDoc = withContext(dispatchers.default) {
                    OrgMutations.refileEachWithinFile(loaded.document, lines, targetLine) { i, st, into, t ->
                        pins[i]?.apply(st, into, loaded.fileName, t) ?: st
                    }
                }
                if (newDoc == null) {
                    showToast(UiText.res(R.string.refile_into_own_subtree))
                    return@mutate
                }
                val recounted = withContext(dispatchers.default) { CookieRecount.recount(loaded.document, newDoc) }
                commitBulkRefile(
                    loaded, vault, roots.map { it.lineIndex }, recounted.text, recounted, emptyList(), "refile",
                    refiledUnder(roots.size, destLabel, targetTitle),
                )
            } else {
                val destDoc = vault.open(destFile)
                if (destDoc == null) {
                    showToast(UiText.res(R.string.location_open_failed, destLabel))
                    return@mutate
                }
                val target = targetLine?.let { destDoc.headlineAtLine(it) }
                val pins = roots.map { DirPin.of(loaded.document, loaded.fileName, it) }
                val result = withContext(dispatchers.default) {
                    val lifted = OrgMutations.liftSubtrees(loaded.document, lines)
                    val subtrees = lifted.subtrees.mapIndexed { i, st -> pins[i]?.apply(st, destDoc, destFile, target) ?: st }
                    OrgMutations.insertEach(destDoc, targetLine, subtrees)?.let {
                        CookieRecount.recount(loaded.document, lifted.doc) to CookieRecount.recount(destDoc, it)
                    }
                }
                if (result == null) {
                    showToast(UiText.res(R.string.refile_dest_heading_missing))
                    return@mutate
                }
                val (newSourceDoc, newDestDoc) = result
                commitBulkRefile(
                    loaded, vault, roots.map { it.lineIndex }, newSourceDoc.text, newSourceDoc,
                    listOf(Triple(destFile, destDoc.text, newDestDoc.text)), "refile",
                    refiledUnder(roots.size, destLabel, target?.title),
                )
            }
            rememberRefileTarget(destFile, headingPath)
        }
    }

    /**
     * Publish and persist a bulk refile of the headlines at [lines] as one undo
     * step: the source file plus each of [destWrites] (file, before, after).
     */
    private suspend fun commitBulkRefile(
        loaded: DocumentUiState.Loaded,
        vault: Vault,
        lines: List<Int>,
        sourceText: String,
        sourceDoc: OrgDocument,
        destWrites: List<Triple<String, String, String>>,
        syncReason: String,
        message: UiText,
        attachAction: FollowAction = FollowAction.Refiled,
    ) {
        undoSnapshot = UndoSnapshot(
            listOf(loaded.fileName to loaded.document.text) + destWrites.map { (file, before, _) -> file to before }
        )
        _selectedLines.value = emptySet()
        publish(loaded.fileName, loaded.document, sourceDoc)
        destWrites.forEach { (file, _, after) ->
            vault.save(file, after)
            sync.requestReindex(file, after, syncReason)
        }
        saveDoc(loaded.fileName, sourceText, syncReason, sourceDoc)
        followAttachments(
            listOf(FileRewrite(loaded.fileName, loaded.document.text, sourceText)) +
                destWrites.map { (file, before, after) -> FileRewrite(file, before, after) },
            attachAction,
        )
        showSnack(message)
        val doc = loaded.document
        lines.mapNotNull(doc::headlineAtLine).forEach { h ->
            dropFavoritesInRange(doc, loaded.fileName, h.lineIndex until doc.subtreeEndLine(h))
        }
    }

    /** "Refiled to inbox › Projects" (one heading) or "Refiled 3 notes to …"; a null [title] is the top level. */
    private fun refiledUnder(count: Int, destLabel: String, title: String?): UiText {
        val under = title ?: UiText.res(R.string.refile_top_level)
        return if (count == 1) UiText.res(R.string.refile_snack_refiled_under, destLabel, under)
        else UiText.plural(R.plurals.refile_snack_refiled_n_under, count, count, destLabel, under)
    }

    private fun rememberRefileTarget(fileName: String, headingPath: List<String>) {
        viewModelScope.launch {
            settingsRepository.setLastRefileTarget(fileName, headingPath)
        }
    }

    private fun refileTo(source: OrgHeadline, destFile: String, targetLine: Int?, headingPath: List<String>) {
        val vault = vaultFlow.value ?: return
        mutate {
            val source = this.headline(source) ?: return@mutate
            val sourceEnd = loaded.document.subtreeEndLine(source)
            val destLabel = destFile.removeSuffix(".org")
            if (destFile == loaded.fileName) {
                val targetLine = targetLine?.let { line(it) ?: return@mutate showToast(UiText.res(R.string.refile_dest_heading_missing)) }
                val targetTitle = targetLine?.let { loaded.document.headlineAtLine(it)?.title }
                val result = withContext(dispatchers.default) {
                    val pin = DirPin.of(loaded.document, loaded.fileName, source)
                    OrgMutations.refileWithinFile(loaded.document, source, targetLine) { st, into, t ->
                        pin?.apply(st, into, loaded.fileName, t) ?: st
                    }?.let { (text, _) ->
                        CookieRecount.recount(loaded.document, OrgParser.parse(text, loaded.document.keywords))
                    }
                }
                if (result == null) {
                    showToast(UiText.res(R.string.refile_into_own_subtree))
                    return@mutate
                }
                undoSnapshot = UndoSnapshot(listOf(loaded.fileName to loaded.document.text))
                _selectedLines.value = emptySet()
                publish(loaded.fileName, loaded.document, result)
                saveDoc(loaded.fileName, result.text, "refile", result)
                showSnack(refiledUnder(1, destLabel, targetTitle))
                rememberRefileTarget(destFile, headingPath)
            } else {
                val destDoc = vault.open(destFile)
                if (destDoc == null) {
                    showToast(UiText.res(R.string.location_open_failed, destLabel))
                    return@mutate
                }
                val target = targetLine?.let { destDoc.headlineAtLine(it) }
                val (newSourceText, newDestText, newSourceDoc) = withContext(dispatchers.default) {
                    // Keep an inherited :DIR: its attachments use, if the new place would resolve another.
                    val subtree = OrgMutations.subtreeText(loaded.document, source).let { st ->
                        DirPin.of(loaded.document, loaded.fileName, source)?.apply(st, destDoc, destFile, target) ?: st
                    }
                    val srcText = OrgMutations.deleteSubtree(loaded.document, source)
                    val (dstText, _) = OrgMutations.refileInsert(destDoc, target, subtree)
                    val source = CookieRecount.recount(
                        loaded.document, OrgParser.parse(srcText, loaded.document.keywords),
                    )
                    Triple(source.text, CookieRecount.recount(destDoc, dstText), source)
                }
                undoSnapshot = UndoSnapshot(
                    listOf(loaded.fileName to loaded.document.text, destFile to destDoc.text)
                )
                _selectedLines.value = emptySet()
                publish(loaded.fileName, loaded.document, newSourceDoc)
                vault.save(destFile, newDestText)
                sync.requestReindex(destFile, newDestText, "refile")
                saveDoc(loaded.fileName, newSourceText, "refile", newSourceDoc)
                followAttachments(
                    listOf(
                        FileRewrite(loaded.fileName, loaded.document.text, newSourceText),
                        FileRewrite(destFile, destDoc.text, newDestText),
                    ),
                    FollowAction.Refiled,
                )
                showSnack(refiledUnder(1, destLabel, target?.title))
                rememberRefileTarget(destFile, headingPath)
            }
            dropFavoritesInRange(loaded.document, loaded.fileName, source.lineIndex until sourceEnd)
        }
    }

    companion object {
        /** How long the UNDO snackbar stays up (design spec ~4.2 s); deferred work waits this long. */
        const val UNDO_WINDOW_MS = 4200L

        val Factory = factory {
            DocumentViewModel(
                it.vault, it.keywords, it.syncManager, it.database,
                it.settingsRepository, it.favoritesRepository, it.dispatchers, it,
                it.orgIdAllocator::allocate,
                it.clockService, it.fileIndexed,
                linkedNotesScope = it.linkedNotesScopeSource.scope,
            )
        }
    }
}

/**
 * Note identity: "fileName@headlineLineIndex[#customId]". [lineIndex] is a snapshot from
 * whenever this ref was created (e.g. a favorite added earlier, or an outline row tapped just
 * now); it can go stale if the file was edited externally (this app's primary edit path) or
 * elsewhere in-app between then and when the ref is resolved. [customId] — the heading's
 * `:CUSTOM_ID:`/`:ID:`, when known — is the stable identity to resolve against; see
 * [OrgDocument.headlineFor]. Null for refs with no id at hand (fresh outline taps resolve
 * against the live doc so [lineIndex] alone is already correct there).
 */
data class NoteRef(val fileName: String, val lineIndex: Int, val customId: String? = null) {
    fun encode(): String = if (customId != null) "$fileName@$lineIndex#$customId" else "$fileName@$lineIndex"

    /** True when this ref points at the file's intro (see [INTRO_LINE_INDEX]). */
    val isIntro: Boolean get() = lineIndex == INTRO_LINE_INDEX

    companion object {
        /** A ref to [fileName]'s intro: its heading-less content. */
        fun intro(fileName: String) = NoteRef(fileName, INTRO_LINE_INDEX)

        fun decode(noteId: String): NoteRef? {
            val hash = noteId.indexOf('#')
            val base = if (hash >= 0) noteId.substring(0, hash) else noteId
            val customId = if (hash >= 0) noteId.substring(hash + 1).takeIf { it.isNotEmpty() } else null
            val at = base.lastIndexOf('@')
            if (at <= 0) return null
            val line = base.substring(at + 1).toIntOrNull() ?: return null
            return NoteRef(base.substring(0, at), line, customId)
        }
    }
}

fun OrgDocument.headlineAtLine(lineIndex: Int): OrgHeadline? =
    headlines.firstOrNull { it.lineIndex == lineIndex }

/** The heading a title link names: an exact match first, then one differing only in case. */
internal fun findHeadlineByTitle(doc: OrgDocument, text: String): OrgHeadline? {
    val wanted = text.trim()
    return doc.findByTitle(wanted) ?: run {
        val plain = StatisticsCookies.strip(wanted)
        doc.headlines.firstOrNull { StatisticsCookies.strip(it.title).equals(plain, ignoreCase = true) }
    }
}

/**
 * The heading a row read from the index at [lineIndex] with [title] means, in
 * this freshly read document. The index can lag the file (a sync or another
 * device changed it since), so the line alone may now hold another heading:
 * use it only when its title still matches, else the one heading in the file
 * with that title, else null (gone, renamed or ambiguous), and the caller
 * must not write.
 */
fun OrgDocument.relocateHeadline(lineIndex: Int, title: String): OrgHeadline? {
    val matches = sameTitleAs(title)
    return headlineAtLine(lineIndex)?.takeIf { matches(it.title) }
        ?: headlines.filter { matches(it.title) }.singleOrNull()
}

/**
 * Resolves a [NoteRef] to its headline. Tries [NoteRef.customId] first (via `:CUSTOM_ID:` then
 * `:ID:`), which stays correct even when [NoteRef.lineIndex] has drifted from an external edit;
 * falls back to a raw line lookup when there's no id (older favorites, refs created directly
 * from a just-loaded doc, or an id search that came up empty).
 */
fun OrgDocument.headlineFor(ref: NoteRef): OrgHeadline? {
    val byId = ref.customId?.let { findByCustomId(it) ?: findById(it) }
    return byId ?: headlineAtLine(ref.lineIndex)
}

internal fun <T : ViewModel> factory(create: (GroveApplication) -> T) =
    object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <V : ViewModel> create(modelClass: Class<V>, extras: CreationExtras): V {
            val app = extras[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]
                    as GroveApplication
            return create(app) as V
        }
    }
