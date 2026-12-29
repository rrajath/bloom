package com.rrajath.grove.ui.screens

import android.content.Intent
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import com.rrajath.grove.clock.RunningClock
import com.rrajath.grove.ui.components.clock.LiveClock
import com.rrajath.grove.ui.components.clock.LiveClockPill
import com.rrajath.grove.ui.components.clock.NotebooksClockBanner
import java.time.LocalDateTime
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import com.rrajath.grove.ui.components.GroveDropdownMenu
import com.rrajath.grove.ui.components.NameDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.rrajath.grove.R
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rrajath.grove.capture.FilenameValidation
import com.rrajath.grove.settings.DockAction
import com.rrajath.grove.settings.PinKind
import com.rrajath.grove.settings.PinnedItem
import com.rrajath.grove.sync.SyncState
import com.rrajath.grove.ui.components.ChangeIconColorDialog
import com.rrajath.grove.ui.components.GroveTopBar
import com.rrajath.grove.ui.components.MonogramTile
import com.rrajath.grove.ui.components.agendaIcon
import com.rrajath.grove.ui.components.dailiesIcon
import com.rrajath.grove.ui.components.documentSearchIcon
import com.rrajath.grove.ui.components.notebookIcon
import com.rrajath.grove.ui.components.Pill
import com.rrajath.grove.ui.components.ReminderPermissionBanner
import com.rrajath.grove.ui.components.ScrollJumpButtons
import com.rrajath.grove.ui.components.StorageNoticeBanner
import com.rrajath.grove.ui.components.monogramLetter
import com.rrajath.grove.ui.components.monogramPalette
import com.rrajath.grove.ui.components.nameHashPaletteKey
import com.rrajath.grove.ui.components.searchIcon
import com.rrajath.grove.ui.components.SyncedCheckIcon
import com.rrajath.grove.ui.newbadge.NewAnchors
import com.rrajath.grove.ui.newbadge.NewDotBadge
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.util.backArrowGlyph
import com.rrajath.grove.ui.util.countLabel
import com.rrajath.grove.ui.util.resolve
import com.rrajath.grove.ui.vault.FOLDER_DRILL_THRESHOLD
import com.rrajath.grove.ui.vault.FolderNode
import com.rrajath.grove.ui.vault.NotebookItem
import com.rrajath.grove.ui.vault.NotebookTreeRow
import com.rrajath.grove.ui.vault.NotebookTreeRun
import com.rrajath.grove.ui.vault.TREE_EXPAND_MILLIS
import com.rrajath.grove.ui.vault.drillLevel
import com.rrajath.grove.ui.vault.groupNotebookTreeRuns
import com.rrajath.grove.ui.vault.NotebookEditEvent
import com.rrajath.grove.attach.AttachmentInventory
import com.rrajath.grove.ui.attach.NotebookDeleteAttachmentsSheet
import com.rrajath.grove.ui.attach.NotebookMoveAttachmentsSheet
import com.rrajath.grove.ui.components.LinkedNotesLookupSheet
import com.rrajath.grove.ui.vault.LookupTarget
import com.rrajath.grove.ui.vault.NotebooksUiState
import com.rrajath.grove.ui.vault.NotebooksViewModel
import com.rrajath.grove.ui.vault.PinnedRow
import com.rrajath.grove.ui.util.asString
import com.rrajath.grove.ui.vault.ServerSyncViewModel
import com.rrajath.grove.vault.vaultPath
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Notebook list home screen (design spec §2), driven by the sync index. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotebooksScreen(
    onOpenDrawer: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenCapture: () -> Unit,
    onOpenNotebook: (String) -> Unit,
    onOpenConflict: (String) -> Unit,
    /** The dock's side buttons, start to end, already resolved for availability ([resolveDock]). */
    dock: Pair<DockAction, DockAction> = DockAction.DEFAULT_LEFT to DockAction.DEFAULT_RIGHT,
    onOpenAgenda: () -> Unit = {},
    onOpenDailies: () -> Unit = {},
    /** A node picked in the Linked Notes Lookup sheet, already resolved by its `:ID:`; the sheet is closed. */
    onOpenLinkedNode: (LookupTarget) -> Unit = {},
    /** The Linked Notes Lookup sheet (open, dismiss); tests pass one backed by their own store. */
    lookupSheet: @Composable (onOpen: (LookupTarget) -> Unit, onDismiss: () -> Unit) -> Unit =
        { onOpen, onDismiss -> LinkedNotesLookupSheet(onOpen = onOpen, onDismiss = onDismiss) },
    /** The running clock, if any: a live pill on its notebook, and the banner when [showClockBanner]. */
    liveClock: LiveClock? = null,
    /** Settings › Clocking › Show clock on Notebooks. */
    showClockBanner: Boolean = true,
    onOpenClock: (RunningClock) -> Unit = {},
    onClockOut: (RunningClock) -> Unit = {},
    onClockCancel: (RunningClock) -> Unit = {},
    /** Status of a vault on a server; may be null when the vault is a local folder. */
    serverSync: ServerSyncViewModel? = null,
    onOpenSyncLog: () -> Unit = {},
    /** Signing in to the server again; the argument says that its address is gone too. */
    onServerSignIn: (loginMissing: Boolean) -> Unit = {},
    onSeeSkippedFiles: () -> Unit = {},
    /** Moves the vault from its server into a local folder. */
    onSwitchToFolder: () -> Unit = {},
    viewModel: NotebooksViewModel = viewModel(factory = NotebooksViewModel.Factory),
) {
    val c = MaterialTheme.grove
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // Macrobenchmark's timeToFullDisplayMs: signal Activity.reportFullyDrawn()
    // once the notebook tree has actually been built and laid out, not just when
    // the first (empty) frame renders. Notebooks is the app's start destination,
    // so this is the "app is usable" moment. NoVault stays unreported — there is
    // no content to wait for, and the app never reported fully-drawn before this.
    ReportDrawnWhen { state is NotebooksUiState.Loaded }
    // Non-null while the "New notebook" dialog is open; the value is the target
    // directory ("" = vault root, or the folder being browsed in the drill view).
    var createInDir by remember { mutableStateOf<String?>(null) }
    // The Linked Notes Lookup sheet, opened from a dock slot.
    var showLinkedNotesLookup by rememberSaveable { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<String?>(null) }
    var styleTarget by remember { mutableStateOf<String?>(null) }
    var moveTarget by remember { mutableStateOf<String?>(null) }
    // A picked move (file to destination dir) waiting on its attachment inventory,
    // and the 1l sheet when there is one.
    var pendingMove by remember { mutableStateOf<Pair<String, String>?>(null) }
    // Non-null while the "Delete notebook?" confirmation is open; the file name.
    var notebookDeleteTarget by remember { mutableStateOf<String?>(null) }
    // Folder long-press menu targets (variant 1a follow-up); the value is the folder's dir path.
    // Stored as the path (not the node) so each dialog reads the folder's live state on recompose.
    var folderRenameTarget by remember { mutableStateOf<String?>(null) }
    var folderColorTarget by remember { mutableStateOf<String?>(null) }
    var folderDeleteTarget by remember { mutableStateOf<String?>(null) }
    var showServerSync by rememberSaveable { mutableStateOf(false) }
    var showServerDeletes by rememberSaveable { mutableStateOf(false) }
    // Drill-down view (variant 1b): the folder currently being browsed as a full
    // screen, or null for the inline tree. A folder with more than
    // FOLDER_DRILL_THRESHOLD files opens here instead of expanding in place.
    var drillDir by rememberSaveable { mutableStateOf<String?>(null) }
    fun drillUp() {
        drillDir = drillDir?.substringBeforeLast('/', "")?.ifEmpty { null }
    }

    BackHandler(enabled = drillDir != null) { drillUp() }

    // The pull-to-refresh spinner shows only for a user pull; background syncs
    // show just the thin IndexingProgressBar under the top bar.
    var pullRefreshing by remember { mutableStateOf(false) }
    LaunchedEffect(pullRefreshing) {
        if (!pullRefreshing) return@LaunchedEffect
        // requestSync is debounced and may coalesce into a pass already running:
        // wait for a pass to start (or give up), then for it to finish.
        withTimeoutOrNull(PULL_SYNC_START_TIMEOUT_MS) { viewModel.syncState.first { it.isBusy() } }
        viewModel.syncState.first { !it.isBusy() }
        pullRefreshing = false
    }

    // Create/rename outcomes: close the open name dialog on success, or toast the
    // collision and leave the dialog mounted so the user can correct the name.
    LaunchedEffect(Unit) {
        viewModel.editEvents.collect { event ->
            when (event) {
                is NotebookEditEvent.Succeeded -> {
                    // Only one name dialog is ever open at a time.
                    createInDir = null
                    renameTarget = null
                    folderRenameTarget = null
                }
                is NotebookEditEvent.NameTaken ->
                    Toast.makeText(context, event.message.resolve(context), Toast.LENGTH_SHORT).show()
                is NotebookEditEvent.Message ->
                    Toast.makeText(context, event.message.resolve(context), Toast.LENGTH_SHORT).show()
            }
        }
    }

    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            viewModel.saveVaultUri(uri.toString())
        }
    }

    Scaffold(
        containerColor = c.bg,
        topBar = {
            val loadedState = state as? NotebooksUiState.Loaded
            val currentDrill = drillDir
            if (loadedState != null && currentDrill != null) {
                GroveTopBar(
                    leading = { IconGlyph(backArrowGlyph(), onClick = { drillUp() }) },
                    title = {
                        Text(
                            currentDrill.substringAfterLast('/'),
                            style = MaterialTheme.typography.titleLarge,
                            color = c.ink,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    },
                    subtitle = {
                        Breadcrumb(
                            vaultName = loadedState.vaultDisplayName.ifEmpty { stringResource(R.string.nav_notebooks) },
                            dir = currentDrill,
                            onExit = { drillDir = null },
                            onNavigate = { drillDir = it },
                        )
                    },
                )
            } else {
                GroveTopBar(
                    leading = {
                        NewDotBadge(NewAnchors.TOPBAR_MENU) {
                            IconGlyph("☰", onClick = onOpenDrawer)
                        }
                    },
                    title = {
                        Text(
                            stringResource(R.string.nav_notebooks),
                            style = MaterialTheme.typography.titleLarge,
                            color = c.ink,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    },
                    actions = {
                        if (loadedState != null) {
                            // The 8dp end padding pulls the trailing icons' visual
                            // edge onto the same line as the list rows' trailing
                            // pin icons. GroveTopBar insets actions by only 8dp and
                            // an IconButton centres its 24dp glyph in a 48dp box
                            // (~12dp of slack on the right); the list's pin icons
                            // land ~8dp further out (14dp Column + 8dp Row + 6dp
                            // pin end padding, less the pin vector's own margin).
                            Row(
                                modifier = Modifier.padding(end = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (loadedState.hasFolders) {
                                    IconGlyph(
                                        if (loadedState.allFoldersCollapsed) Icons.Default.UnfoldMore
                                        else Icons.Default.UnfoldLess,
                                        contentDescription = if (loadedState.allFoldersCollapsed) {
                                            stringResource(R.string.notebooks_expand_all)
                                        } else {
                                            stringResource(R.string.notebooks_collapse_all)
                                        },
                                        onClick = {
                                            viewModel.setAllFoldersExpanded(loadedState.allFoldersCollapsed)
                                        },
                                    )
                                }
                                if (serverSync != null && loadedState.onServer) {
                                    val conflicts = rememberConflictCount(loadedState)
                                    ServerSyncIconOf(serverSync, conflicts) { showServerSync = true }
                                } else {
                                    SyncStatusIcon(loadedState, viewModel.syncState, context)
                                }
                            }
                        }
                    },
                )
            }
        },
    ) { padding ->
        // The reachability dock floats over the list (Files-by-Google style):
        // it is an overlay in this Box, not a bottomBar slot, so rows stay
        // full-height and scroll behind it instead of being inset above it.
        Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 14.dp),
        ) {
            when (val s = state) {
                // Blank for the few frames a cold start takes to open the vault.
                NotebooksUiState.Loading -> Unit

                is NotebooksUiState.NoVault ->
                    NoVaultState(onChooseFolder = { folderPicker.launch(null) })

                is NotebooksUiState.Loaded -> {
                    com.rrajath.grove.ui.vault.ProviderWarningBanner()
                    if (serverSync != null && s.onServer) {
                        ServerSyncBannersOf(serverSync, onServerSignIn, onSeeSkippedFiles, onSwitchToFolder) {
                            showServerDeletes = true
                        }
                    }
                    ReminderPermissionBanner(pendingCount = s.remindersPendingPermission)
                    // A notebook deleted here that another device changed: no row to
                    // carry the Conflict pill, so it gets a banner of its own.
                    s.orphanedConflicts.forEach { name ->
                        StorageNoticeBanner(
                            message = stringResource(R.string.notebooks_orphaned_conflict_banner, name),
                            actionLabel = stringResource(R.string.notebooks_orphaned_conflict_review),
                            onAction = { onOpenConflict(name) },
                        )
                    }
                    if (showClockBanner && liveClock != null) {
                        val running = liveClock.clock
                        NotebooksClockBanner(
                            live = liveClock,
                            onOpen = { onOpenClock(running) },
                            onClockOut = { onClockOut(running) },
                            onCancel = { onClockCancel(running) },
                            modifier = Modifier.padding(top = 4.dp, bottom = 10.dp),
                        )
                    }

                    // Read once as primitives instead of inside the row closures below: `s` is
                    // a fresh instance on every state change, and a composable lambda that
                    // captures `s` directly can't be memoized across those even when
                    // these two fields didn't change. Capturing the primitives instead lets the
                    // compiler's automatic per-lambda remember key off values that are actually
                    // stable across an unrelated field change.
                    val showFileIcons = s.showFileIcons
                    val drillThreshold = s.drillThreshold
                    val livePins = s.livePins
                    // The running clock's file and start, for the live pill on its row and on
                    // each collapsed folder above it.
                    val clockFile = liveClock?.clock?.fileName
                    val clockStart = liveClock?.clock?.start

                    @Composable
                    fun fileRow(
                        nb: NotebookItem,
                        depth: Int,
                        showPath: Boolean,
                        flat: Boolean = false,
                        pinnedByFolder: Boolean = false,
                    ) {
                        FileRow(
                            notebook = nb,
                            showFileIcon = showFileIcons,
                            depth = depth,
                            showPathSubtitle = showPath,
                            flat = flat,
                            pinnedByFolder = pinnedByFolder,
                            clockStart = clockStart?.takeIf { nb.fileName == clockFile },
                            onClick = { onOpenNotebook(nb.fileName) },
                            onOpenConflict = { onOpenConflict(nb.fileName) },
                            onRename = { renameTarget = nb.fileName },
                            onMove = { moveTarget = nb.fileName },
                            onChangeIcon = { styleTarget = nb.fileName },
                            onDelete = { notebookDeleteTarget = nb.fileName },
                            onForceReload = { viewModel.forceReload(nb.fileName) },
                            onPin = { viewModel.pinNotebook(nb.fileName) },
                            onUnpin = { viewModel.unpinNotebook(nb.fileName) },
                            pinIndex = livePins.indexOf(PinnedItem(PinKind.FILE, nb.fileName)),
                            pinCount = livePins.size,
                            onMovePin = { viewModel.movePin(PinnedItem(PinKind.FILE, nb.fileName), it) },
                        )
                    }

                    @Composable
                    fun folderRow(
                        node: FolderNode,
                        expanded: Boolean = false,
                        flat: Boolean = false,
                        pinnedStrip: Boolean = false,
                        onClick: () -> Unit,
                    ) {
                        FolderRow(
                            node = node,
                            expanded = expanded,
                            chevron = !flat && node.recursiveOrgCount > drillThreshold,
                            flat = flat,
                            pinnedStrip = pinnedStrip,
                            clockStart = clockStart?.takeIf {
                                !expanded && clockFile != null && clockFile.startsWith(node.dir + "/")
                            },
                            onClick = onClick,
                            onPin = { viewModel.pinFolder(node.dir) },
                            onUnpin = { viewModel.unpinFolder(node.dir) },
                            pinIndex = livePins.indexOf(PinnedItem(PinKind.FOLDER, node.dir)),
                            pinCount = livePins.size,
                            onMovePin = { viewModel.movePin(PinnedItem(PinKind.FOLDER, node.dir), it) },
                            onRename = { folderRenameTarget = node.dir },
                            onChangeColor = { folderColorTarget = node.dir },
                            onDelete = { folderDeleteTarget = node.dir },
                        )
                    }

                    // Tree/pinned-strip tap: drill into a big folder, else toggle it in place.
                    fun openFolder(node: FolderNode) {
                        if (node.recursiveOrgCount > s.drillThreshold) drillDir = node.dir
                        else viewModel.toggleFolder(node.dir)
                    }

                    if (s.flat) {
                        // Settings § Look and Feel → "Flatten folders": one path-subtitled
                        // file list, no tree / drill-down / expand-collapse.
                        PullToRefreshBox(
                            isRefreshing = pullRefreshing,
                            onRefresh = {
                                pullRefreshing = true
                                viewModel.requestSync()
                            },
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            if (s.notebooks.isEmpty()) {
                                CenterMessage("✦", stringResource(R.string.notebooks_empty_title), stringResource(R.string.notebooks_empty_body))
                            } else {
                                val listState = rememberLazyListState()
                                Box(Modifier.fillMaxSize()) {
                                    LazyColumn(
                                        state = listState,
                                        modifier = Modifier.fillMaxSize().testTag("notebooks_list"),
                                        // Last-row clearance for the floating dock the list scrolls under.
                                        contentPadding = PaddingValues(top = 4.dp, bottom = DOCK_CLEARANCE),
                                    ) {
                                        items(s.flatPinned, key = { "pin:${it.fileName}" }) { nb ->
                                            Box(Modifier.animateItem()) {
                                                fileRow(
                                                    nb, depth = 0, showPath = true, flat = true,
                                                    pinnedByFolder = true,
                                                )
                                            }
                                        }
                                        items(s.flatRows, key = { "file:${it.fileName}" }) { nb ->
                                            Box(Modifier.animateItem()) {
                                                fileRow(nb, depth = 0, showPath = true, flat = true)
                                            }
                                        }
                                    }
                                    ScrollJumpButtons(
                                        listState = listState,
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(bottom = DOCK_CLEARANCE, end = 16.dp),
                                    )
                                }
                            }
                        }
                    } else {
                    val currentDrill = drillDir
                    if (currentDrill != null) {
                        // Variant 1b: one folder as a full screen, rows never indent.
                        val level = remember(s.notebooks, currentDrill, s.pinnedFolders, s.folderColors, s.sort) {
                            drillLevel(
                                s.notebooks, currentDrill,
                                folderColors = s.folderColors,
                                pinnedFolders = s.pinnedFolders.map { it.dir },
                                sort = s.sort,
                            )
                        }
                        if (level.childFolders.isEmpty() && level.files.isEmpty()) {
                            CenterMessage("✦", stringResource(R.string.notebooks_folder_empty))
                        } else {
                            val listState = rememberLazyListState()
                            Box(Modifier.fillMaxSize()) {
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier.fillMaxSize().testTag("notebooks_drill_list"),
                                    contentPadding = PaddingValues(top = 4.dp, bottom = DOCK_CLEARANCE),
                                ) {
                                    items(level.childFolders, key = { "dir:${it.dir}" }) { node ->
                                        folderRow(
                                            node = node,
                                            flat = true,
                                            onClick = { drillDir = node.dir },
                                        )
                                    }
                                    items(level.files, key = { "file:${it.fileName}" }) { nb ->
                                        fileRow(nb, depth = 0, showPath = false, flat = true)
                                    }
                                }
                                ScrollJumpButtons(
                                    listState = listState,
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(bottom = DOCK_CLEARANCE, end = 16.dp),
                                )
                            }
                        }
                    } else {
                        PullToRefreshBox(
                            isRefreshing = pullRefreshing,
                            onRefresh = {
                                pullRefreshing = true
                                viewModel.requestSync()
                            },
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            if (s.notebooks.isEmpty()) {
                                CenterMessage("✦", stringResource(R.string.notebooks_empty_title), stringResource(R.string.notebooks_empty_body))
                            } else {
                                val listState = rememberLazyListState()
                                // Each top-level folder + its visible descendants is one list
                                // item, so a toggle animates the whole subtree's height as a
                                // single block instead of N competing per-row animations.
                                val treeRuns = remember(s.rows) { groupNotebookTreeRuns(s.rows) }
                                Box(Modifier.fillMaxSize()) {
                                    LazyColumn(
                                        state = listState,
                                        modifier = Modifier.fillMaxSize().testTag("notebooks_list"),
                                        // Last-row clearance for the floating dock the list scrolls under.
                                        contentPadding = PaddingValues(top = 4.dp, bottom = DOCK_CLEARANCE),
                                    ) {
                                        if (s.pinnedStrip.isNotEmpty()) {
                                            // One block, in the order the user pinned things.
                                            items(
                                                s.pinnedStrip,
                                                key = { row ->
                                                    when (row) {
                                                        is PinnedRow.Folder -> "pindir:${row.node.dir}"
                                                        is PinnedRow.File -> "pin:${row.item.fileName}"
                                                    }
                                                },
                                            ) { row ->
                                                Box(Modifier.animateItem()) {
                                                    when (row) {
                                                        is PinnedRow.Folder -> Column {
                                                            folderRow(
                                                                node = row.node,
                                                                expanded = row.node.dir in s.expandedFolders,
                                                                pinnedStrip = true,
                                                                onClick = { openFolder(row.node) },
                                                            )
                                                            // Expanded pinned folder: its subtree renders
                                                            // indented directly beneath its strip row,
                                                            // growing in with a height animation.
                                                            Column(
                                                                Modifier.animateContentSize(
                                                                    tween(TREE_EXPAND_MILLIS, easing = FastOutSlowInEasing)
                                                                )
                                                            ) {
                                                                s.pinnedFolderExpansions[row.node.dir]?.forEach { sub ->
                                                                    when (sub) {
                                                                        is NotebookTreeRow.Folder ->
                                                                            folderRow(
                                                                                node = sub.node,
                                                                                expanded = sub.expanded,
                                                                                onClick = { openFolder(sub.node) },
                                                                            )
                                                                        is NotebookTreeRow.File ->
                                                                            fileRow(sub.item, sub.depth, showPath = false)
                                                                    }
                                                                }
                                                            }
                                                        }
                                                        is PinnedRow.File ->
                                                            fileRow(row.item, depth = 0, showPath = true)
                                                    }
                                                }
                                            }
                                        }
                                        items(
                                            treeRuns,
                                            key = { run ->
                                                when (run) {
                                                    is NotebookTreeRun.Subtree -> "dir:${run.header.node.dir}"
                                                    is NotebookTreeRun.Loose -> when (val r = run.row) {
                                                        is NotebookTreeRow.Folder -> "dir:${r.node.dir}"
                                                        is NotebookTreeRow.File -> "file:${r.item.fileName}"
                                                    }
                                                }
                                            },
                                        ) { run ->
                                            when (run) {
                                                is NotebookTreeRun.Subtree ->
                                                    Column(Modifier.animateItem()) {
                                                        folderRow(
                                                            node = run.header.node,
                                                            expanded = run.header.expanded,
                                                            onClick = { openFolder(run.header.node) },
                                                        )
                                                        // The whole subtree grows/shrinks its height as
                                                        // one block when a folder inside it toggles.
                                                        Column(
                                                            Modifier.animateContentSize(
                                                                tween(TREE_EXPAND_MILLIS, easing = FastOutSlowInEasing)
                                                            )
                                                        ) {
                                                            run.descendants.forEach { sub ->
                                                                when (sub) {
                                                                    is NotebookTreeRow.Folder ->
                                                                        folderRow(
                                                                            node = sub.node,
                                                                            expanded = sub.expanded,
                                                                            onClick = { openFolder(sub.node) },
                                                                        )
                                                                    is NotebookTreeRow.File ->
                                                                        fileRow(sub.item, sub.depth, showPath = false)
                                                                }
                                                            }
                                                        }
                                                    }
                                                is NotebookTreeRun.Loose ->
                                                    Box(Modifier.animateItem()) {
                                                        when (val r = run.row) {
                                                            is NotebookTreeRow.Folder ->
                                                                folderRow(
                                                                    node = r.node,
                                                                    expanded = r.expanded,
                                                                    onClick = { openFolder(r.node) },
                                                                )
                                                            is NotebookTreeRow.File ->
                                                                fileRow(r.item, r.depth, showPath = false)
                                                        }
                                                    }
                                            }
                                        }
                                    }
                                    ScrollJumpButtons(
                                        listState = listState,
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(bottom = DOCK_CLEARANCE, end = 16.dp),
                                    )
                                }
                            }
                        }
                    }
                    }
                }
            }
        }
        // Overlaid (not in the topBar slot) so showing/hiding it never shifts the list.
        if (state is NotebooksUiState.Loaded) {
            IndexingProgressBar(
                syncStates = viewModel.syncState,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = padding.calculateTopPadding()),
            )
        }
        // Reachability dock: two configurable side buttons around Capture, all in
        // the thumb zone. Shown on the tree view and while drilling a folder;
        // "New notebook" targets the folder currently in view.
        if (state is NotebooksUiState.Loaded) {
            NotebooksDock(
                left = dock.first,
                right = dock.second,
                onCapture = onOpenCapture,
                onAction = { action ->
                    when (action) {
                        DockAction.SEARCH -> onOpenSearch()
                        DockAction.NEW_NOTEBOOK -> createInDir = drillDir ?: ""
                        DockAction.AGENDA -> onOpenAgenda()
                        DockAction.DAILIES -> onOpenDailies()
                        DockAction.LINKED_NOTES_LOOKUP -> showLinkedNotesLookup = true
                    }
                },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
        }
    }

    if (serverSync != null) {
        RefusedDeleteDialogOf(serverSync)
        ServerSyncSheets(
            serverSync,
            showDetails = showServerSync,
            showDeletes = showServerDeletes,
            onDetailsClosed = { showServerSync = false },
            onDeletesClosed = { showServerDeletes = false },
            onOpenLog = onOpenSyncLog,
            onServerSignIn = onServerSignIn,
            onSwitchToFolder = onSwitchToFolder,
        )
    }

    if (showLinkedNotesLookup) {
        lookupSheet(
            { target ->
                showLinkedNotesLookup = false
                onOpenLinkedNode(target)
            },
            { showLinkedNotesLookup = false },
        )
    }

    val onServer = (state as? NotebooksUiState.Loaded)?.onServer == true
    createInDir?.let { dir ->
        NameDialog(
            title = stringResource(R.string.notebooks_new_notebook),
            initial = "",
            confirmLabel = stringResource(R.string.action_create),
            contextLabel = if (dir.isNotEmpty()) stringResource(R.string.notebooks_new_in_folder, "$dir/") else null,
            placeholder = stringResource(R.string.refile_new_file_placeholder),
            filenameSuffix = ".org",
            validate = { FilenameValidation.errorForNewNotebook(it, onServer) },
            helperText = stringResource(R.string.refile_new_file_helper),
            onDismiss = { createInDir = null },
            // Closed by the editEvents collector: on success, or left open with a
            // toast when the name already exists.
            onConfirm = { name -> viewModel.createNotebook(name, dir) },
        )
    }
    moveTarget?.let { target ->
        val loaded = state as? NotebooksUiState.Loaded
        val nb = loaded?.notebooks?.firstOrNull { it.fileName == target }
        if (loaded == null || nb == null) {
            moveTarget = null
        } else {
            MoveToFolderSheet(
                displayName = nb.displayName,
                currentDir = nb.dir,
                notebooks = loaded.notebooks,
                onServer = onServer,
                vaultName = loaded.vaultDisplayName.ifEmpty { stringResource(R.string.nav_notebooks) },
                onConfirm = { newDir ->
                    if (newDir.trim('/') == nb.dir.trim('/')) {
                        viewModel.moveNotebook(target, newDir)
                    } else {
                        pendingMove = target to newDir
                    }
                    moveTarget = null
                },
                onDismiss = { moveTarget = null },
            )
        }
    }
    pendingMove?.let { (target, newDir) ->
        // Null while the inventory loads; Empty runs the plain move (design 10.1).
        // Dirs under a vault-root attachment folder don't move with the notebook.
        val inventory by produceState<AttachmentInventory?>(null, target, newDir) {
            value = viewModel.notebookAttachments(target).movable()
        }
        val inv = inventory
        if (inv != null && inv.isEmpty) {
            LaunchedEffect(target, newDir) {
                viewModel.moveNotebook(target, newDir)
                pendingMove = null
            }
        } else if (inv != null) {
            // A non-empty inventory came from the lifecycle, so its config is there.
            val attachConfig = viewModel.attachConfig() ?: return@let
            NotebookMoveAttachmentsSheet(
                fileName = target,
                newDir = newDir,
                inventory = inv,
                config = attachConfig,
                onMove = { moveAttachments ->
                    viewModel.moveNotebook(target, newDir, moveAttachments, inv)
                    pendingMove = null
                },
                onDismiss = { pendingMove = null },
            )
        }
    }
    renameTarget?.let { target ->
        NameDialog(
            title = stringResource(R.string.notebooks_rename_title, target),
            initial = target.substringAfterLast('/'),
            confirmLabel = stringResource(R.string.action_rename),
            filenameSuffix = ".org",
            validate = { FilenameValidation.errorForRenameNotebook(it, onServer) },
            onDismiss = { renameTarget = null },
            // Closed by the editEvents collector (see the create dialog).
            onConfirm = { name -> viewModel.renameNotebook(target, name) },
        )
    }
    styleTarget?.let { target ->
        val notebook = (state as? NotebooksUiState.Loaded)?.notebooks
            ?.firstOrNull { it.fileName == target }
        if (notebook == null) {
            styleTarget = null
        } else {
            ChangeIconColorDialog(
                name = notebook.displayName,
                hint = if (notebook.displayName == notebook.fileName.substringAfterLast('/')) {
                    stringResource(R.string.notebooks_color_hint_file_name)
                } else {
                    stringResource(R.string.notebooks_color_hint_title)
                },
                letter = monogramLetter(notebook.displayName),
                currentColorKey = notebook.color ?: nameHashPaletteKey(notebook.fileName),
                onPickColor = { key -> viewModel.setNotebookColor(target, key) },
                onDismiss = { styleTarget = null },
            )
        }
    }
    folderRenameTarget?.let { dir ->
        NameDialog(
            title = stringResource(R.string.notebooks_rename_title, dir.substringAfterLast('/')),
            initial = dir.substringAfterLast('/'),
            confirmLabel = stringResource(R.string.action_rename),
            placeholder = stringResource(R.string.notebooks_folder_name_placeholder),
            validate = if (onServer) FilenameValidation::errorForServerFolder else null,
            onDismiss = { folderRenameTarget = null },
            // Closed by the editEvents collector (see the create dialog).
            onConfirm = { name -> viewModel.renameFolder(dir, name) },
        )
    }
    folderColorTarget?.let { dir ->
        val loaded = state as? NotebooksUiState.Loaded
        ChangeIconColorDialog(
            name = dir.substringAfterLast('/'),
            hint = stringResource(R.string.notebooks_color_hint_folder),
            letter = "▪",
            glyph = "▪",
            currentColorKey = loaded?.folderColors?.get(dir) ?: nameHashPaletteKey(dir),
            onPickColor = { key -> viewModel.setFolderColor(dir, key) },
            onDismiss = { folderColorTarget = null },
        )
    }
    folderDeleteTarget?.let { dir ->
        val c = MaterialTheme.grove
        val loaded = state as? NotebooksUiState.Loaded
        val node = loaded?.let { l ->
            fun findIn(rows: List<NotebookTreeRow>) =
                rows.firstNotNullOfOrNull { (it as? NotebookTreeRow.Folder)?.node?.takeIf { n -> n.dir == dir } }
            findIn(l.rows)
                ?: l.pinnedFolders.firstOrNull { it.dir == dir }
                ?: l.pinnedFolderExpansions.values.firstNotNullOfOrNull { findIn(it) }
        }
        if (node == null) {
            folderDeleteTarget = null
        } else {
            val count = node.recursiveOrgCount
            val hasAttachments by produceState(false, dir) { value = viewModel.folderHasAttachments(dir) }
            AlertDialog(
                onDismissRequest = { folderDeleteTarget = null },
                containerColor = c.surface,
                title = {
                    Text(
                        stringResource(R.string.notebooks_delete_title, node.name),
                        fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, color = c.ink,
                    )
                },
                text = {
                    val body = pluralStringResource(R.plurals.notebooks_delete_folder_body, count, count)
                    val attachmentsNote = stringResource(R.string.notebooks_delete_folder_attachments)
                    Text(
                        emphasized(
                            if (hasAttachments) "$body $attachmentsNote" else body,
                            stringResource(R.string.notebooks_delete_emphasis),
                            SpanStyle(color = c.red, fontWeight = FontWeight.Bold),
                        ),
                        fontFamily = PlexSans, fontSize = 13.sp, color = c.ink2,
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            viewModel.deleteFolder(dir)
                            folderDeleteTarget = null
                        },
                    ) { Text(stringResource(R.string.action_delete), color = c.red, fontWeight = FontWeight.SemiBold) }
                },
                dismissButton = {
                    TextButton(onClick = { folderDeleteTarget = null }) {
                        Text(stringResource(R.string.action_cancel), color = c.ink2)
                    }
                },
            )
        }
    }
    notebookDeleteTarget?.let { target ->
        val c = MaterialTheme.grove
        val nb = (state as? NotebooksUiState.Loaded)?.notebooks?.firstOrNull { it.fileName == target }
        // Null while loading; a non-empty inventory swaps the dialog for the 1n sheet.
        val inventory by produceState<AttachmentInventory?>(null, target) {
            value = viewModel.notebookAttachments(target)
        }
        val inv = inventory ?: return@let
        if (!inv.isEmpty) {
            NotebookDeleteAttachmentsSheet(
                fileName = target,
                inventory = inv,
                onDelete = { deleteAttachments ->
                    viewModel.deleteNotebook(target, deleteAttachments, inv)
                    notebookDeleteTarget = null
                },
                onDismiss = { notebookDeleteTarget = null },
            )
            return@let
        }
        AlertDialog(
            onDismissRequest = { notebookDeleteTarget = null },
            containerColor = c.surface,
            title = {
                Text(
                    stringResource(R.string.notebooks_delete_title, target.substringAfterLast('/').removeSuffix(".org")),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, color = c.ink,
                )
            },
            text = {
                // Note count from the row, when the notebook has been indexed;
                // otherwise fall back to naming the notebook itself.
                val count = nb?.takeIf { it.isIndexed }?.noteCount
                Text(
                    emphasized(
                        if (count == null) stringResource(R.string.notebooks_delete_body_unindexed)
                        else pluralStringResource(R.plurals.notebooks_delete_body, count, count),
                        stringResource(R.string.notebooks_delete_emphasis),
                        SpanStyle(color = c.red, fontWeight = FontWeight.Bold),
                    ),
                    fontFamily = PlexSans, fontSize = 13.sp, color = c.ink2,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteNotebook(target)
                        notebookDeleteTarget = null
                    },
                ) { Text(stringResource(R.string.action_delete), color = c.red, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { notebookDeleteTarget = null }) {
                    Text(stringResource(R.string.action_cancel), color = c.ink2)
                }
            },
        )
    }
}

@Composable
private fun rememberConflictCount(state: NotebooksUiState.Loaded): Int =
    remember(state.notebooks, state.orphanedConflicts) {
        state.notebooks.count { it.hasConflict } + state.orphanedConflicts.size
    }

/**
 * Sync status indicator in the top app bar. Shows a green check when the last sync
 * completed successfully with no conflicts, a warning glyph when there is an active
 * sync error or any notebook has an unresolved conflict (including one deleted here
 * whose conflict copy remains), or a spinner mid-sync.
 * Tapping any of them shows a toast with the sync status detail.
 * Collects [syncStates] itself: it ticks once per synced file, and the screen
 * around the icon must not recompose for that.
 */
@Composable
private fun SyncStatusIcon(
    state: NotebooksUiState.Loaded,
    syncStates: StateFlow<SyncState>,
    context: android.content.Context,
) {
    val syncState by syncStates.collectAsStateWithLifecycle()
    val c = MaterialTheme.grove
    // Only re-scan for conflicts when the notebooks list itself changes, not on every
    // sync-state tick (this icon is in the always-visible top bar).
    val conflictCount = rememberConflictCount(state)
    val resources = LocalResources.current
    when (val sync = syncState) {
        is SyncState.Error, is SyncState.Problem -> {
            val message = (sync as? SyncState.Error)?.message
            IconButton(
                onClick = {
                    Toast.makeText(context, resources.getString(R.string.notebooks_sync_issue_detail, message ?: resources.getString(R.string.sync_failed)), Toast.LENGTH_SHORT).show()
                },
            ) {
                Icon(Icons.Default.Warning, contentDescription = stringResource(R.string.notebooks_sync_issue), tint = c.amber)
            }
        }
        is SyncState.Checking -> {
            IconButton(
                onClick = { Toast.makeText(context, resources.getString(R.string.notebooks_sync_checking_detail), Toast.LENGTH_SHORT).show() },
            ) {
                Icon(Icons.Default.Sync, contentDescription = stringResource(R.string.notebooks_sync_checking), tint = c.ink2)
            }
        }
        is SyncState.Pulling -> {
            IconButton(
                onClick = {
                    Toast.makeText(
                        context,
                        resources.getString(R.string.notebooks_sync_pulling_detail, sync.fileName.substringAfterLast('/')),
                        Toast.LENGTH_SHORT,
                    ).show()
                },
            ) {
                Icon(Icons.Default.Sync, contentDescription = stringResource(R.string.notebooks_sync_pulling), tint = c.ink2)
            }
        }
        else -> {
            val minutes = state.lastSyncAt
                ?.let { ((System.currentTimeMillis() - it) / 60_000L).coerceAtLeast(0) }
            val syncedMessage = if (minutes != null) {
                pluralStringResource(R.plurals.notebooks_synced_minutes_ago, minutes.toInt(), minutes)
            } else {
                stringResource(R.string.notebooks_not_synced_yet)
            }
            if (conflictCount > 0) {
                IconButton(
                    onClick = {
                        val conflictMessage =
                            resources.getQuantityString(R.plurals.notebooks_conflict_files, conflictCount, conflictCount)
                        Toast.makeText(context, "$syncedMessage · $conflictMessage", Toast.LENGTH_SHORT).show()
                    },
                ) {
                    Icon(Icons.Default.Warning, contentDescription = stringResource(R.string.notebooks_sync_conflicts), tint = c.amber)
                }
            } else {
                IconButton(
                    onClick = { Toast.makeText(context, syncedMessage, Toast.LENGTH_SHORT).show() },
                ) {
                    SyncedCheckIcon(contentDescription = stringResource(R.string.notebooks_synced))
                }
            }
        }
    }
}

/**
 * Vertical indent rail + left inset shared by every tree row. Mirrors the
 * prototype math: indent caps at 2 levels (`min(depth, 2) * 20dp`), with a 1.5dp
 * `line2` guide two dp left of the content for any row below the root.
 */
@Composable
private fun TreeRowContainer(depth: Int, content: @Composable () -> Unit) {
    val c = MaterialTheme.grove
    val indent: Dp = (minOf(depth, 2) * 20).dp
    // drawBehind reads the box's own measured size for free; height(IntrinsicSize.Min) used
    // to force an extra intrinsic-measurement pass on every tree row just to size a 1.5dp
    // divider Box to match.
    val railModifier = if (depth > 0) {
        Modifier.drawBehind {
            drawRoundRect(
                color = c.line2,
                topLeft = Offset((indent - 2.dp).toPx(), 0f),
                size = Size(1.5.dp.toPx(), size.height),
                cornerRadius = CornerRadius(2.dp.toPx()),
            )
        }
    } else {
        Modifier
    }
    Box(Modifier.fillMaxWidth().then(railModifier)) {
        Box(Modifier.padding(start = indent)) { content() }
    }
}

/**
 * Drill-down breadcrumb (variant 1b): the vault folder's name, then one crumb
 * per path segment. Tapping the root name returns to the inline tree; tapping a
 * segment jumps to that folder. The last crumb is the current folder, highlighted.
 */
@Composable
private fun Breadcrumb(
    vaultName: String,
    dir: String,
    onExit: () -> Unit,
    onNavigate: (String) -> Unit,
) {
    val c = MaterialTheme.grove
    val segments = dir.split('/').filter { it.isNotEmpty() }

    @Composable
    fun crumb(label: String, current: Boolean, onClick: () -> Unit) {
        Text(
            label,
            fontFamily = PlexMono,
            fontSize = 12.sp,
            color = if (current) c.ink else c.ink3,
            fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .then(if (current) Modifier.background(c.surface2) else Modifier)
                .clickable(onClick = onClick)
                .padding(horizontal = 6.dp, vertical = 3.dp),
        )
    }

    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        crumb(vaultName, current = segments.isEmpty(), onClick = onExit)
        segments.forEachIndexed { i, seg ->
            Text(
                "/",
                fontFamily = PlexMono, fontSize = 12.sp, color = c.ink3,
                modifier = Modifier.padding(horizontal = 1.dp),
            )
            val path = segments.subList(0, i + 1).joinToString("/")
            crumb(seg, current = i == segments.lastIndex, onClick = { onNavigate(path) })
        }
    }
}

/**
 * A folder row. The 42dp tile starts at the same x-position as a [FileRow]'s
 * monogram tile at the same tree level, so folder and file icons line up in a
 * single column; nesting is conveyed only by [TreeRowContainer]'s indent.
 *
 * The expand/collapse affordance sits at the right end of the row, outboard of
 * the pin / conflict indicators. In the inline tree (variant 1a) a normal folder
 * shows a `▾` chevron that animates 180° between collapsed and [expanded]. A
 * folder over [FOLDER_DRILL_THRESHOLD] files ([chevron]) shows a static `›`
 * instead, since tapping it opens the drill-down view rather than expanding in
 * place; the drill-down view itself ([flat]) also shows a static `›`.
 *
 * The tile is a 42dp rounded square (matching the file monogram tiles) with the
 * folder's palette colour: soft-tint fill, a tinted border, and a `▪` glyph. A
 * descendant sync conflict shows a non-interactive amber warning glyph.
 *
 * The top-level folder row sits flush with the root files (no rail): its indent
 * rail belongs to its *children*, so the container depth is one less than the
 * folder's own nesting level. [pinnedStrip] forces that flush depth for a copy
 * shown in the Pinned strip.
 *
 * Long-pressing the row opens a menu mirroring the file row's: pin/unpin,
 * rename, change icon colour, and delete (permanently deletes every descendant file).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderRow(
    node: FolderNode,
    expanded: Boolean,
    chevron: Boolean = false,
    flat: Boolean = false,
    pinnedStrip: Boolean = false,
    /** The running clock's start when it's in a file under this folder, which is collapsed: a live pill. */
    clockStart: LocalDateTime? = null,
    onClick: () -> Unit,
    onPin: () -> Unit = {},
    onUnpin: () -> Unit = {},
    /** Position among the live pins (-1 when not pinned) and their count, for Move up/down. */
    pinIndex: Int = -1,
    pinCount: Int = 0,
    onMovePin: (delta: Int) -> Unit = {},
    onRename: () -> Unit = {},
    onChangeColor: () -> Unit = {},
    onDelete: () -> Unit = {},
) {
    val c = MaterialTheme.grove
    val (fg, bg) = monogramPalette(c, node.colorKey)
    var menuOpen by remember { mutableStateOf(false) }
    TreeRowContainer(depth = if (flat || pinnedStrip) 0 else node.depth - 1) {
      Box {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(13.dp))
                .combinedClickable(onClick = onClick, onLongClick = { menuOpen = true })
                .padding(start = 8.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(bg)
                    .border(1.dp, fg.copy(alpha = 0.4f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text("▪", fontFamily = PlexMono, fontSize = 15.sp, color = fg)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                NameWithClockPill(clockStart) {
                    Text(
                        node.name,
                        fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                        fontSize = 14.5.sp, color = c.ink,
                        modifier = it,
                    )
                }
                Text(
                    buildString {
                        append(countLabel(R.plurals.count_files, node.recursiveOrgCount))
                        if (node.directFolderCount > 0) {
                            append(" / ")
                            append(countLabel(R.plurals.count_folders, node.directFolderCount))
                        }
                    },
                    fontFamily = PlexSans, fontSize = 12.sp, color = c.ink2,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (node.isPinned) {
                Icon(
                    painter = painterResource(R.drawable.ic_pin),
                    contentDescription = null,
                    tint = c.accent,
                    modifier = Modifier.padding(end = 6.dp).size(14.dp),
                )
            }
            if (node.hasConflictDescendant) {
                Icon(
                    Icons.Default.Warning,
                    contentDescription = stringResource(R.string.notebooks_folder_has_conflict),
                    tint = c.amber,
                    modifier = Modifier.size(16.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            // 6dp end inset so the chevron's glyph lands on the same trailing
            // line as the file rows' pin icon (also end = 6.dp) and the top bar's
            // trailing icons. The Box keeps the padding off the rotating "▾" so
            // it stays clear of the graphicsLayer pivot.
            Box(Modifier.padding(end = 6.dp)) {
                if (flat || chevron) {
                    // Tapping the row navigates away (drill-down / flat list), so
                    // the affordance is a static right-pointing chevron.
                    Text("›", fontFamily = PlexMono, fontSize = 15.sp, color = c.ink3)
                } else {
                    // Expands in place: a downward chevron that flips 180° when open,
                    // matching the app's dropdown-picker chevron animation.
                    val chevronAngle by animateFloatAsState(
                        targetValue = if (expanded) 180f else 0f,
                        animationSpec = tween(TREE_EXPAND_MILLIS, easing = FastOutSlowInEasing),
                        label = "folderChevron",
                    )
                    Text(
                        "▾",
                        fontFamily = PlexMono,
                        fontSize = 13.sp,
                        color = c.ink3,
                        modifier = Modifier.graphicsLayer { rotationZ = chevronAngle },
                    )
                }
            }
        }
        GroveDropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
        ) {
            if (node.isPinned) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.notebooks_menu_unpin), fontFamily = PlexSans, color = c.ink) },
                    onClick = { menuOpen = false; onUnpin() },
                )
                PinMoveItems(pinIndex, pinCount, onMovePin, onDone = { menuOpen = false })
            } else {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.notebooks_menu_pin), fontFamily = PlexSans, color = c.ink) },
                    onClick = { menuOpen = false; onPin() },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_rename), fontFamily = PlexSans, color = c.ink) },
                onClick = { menuOpen = false; onRename() },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.notebooks_menu_icon_color), fontFamily = PlexSans, color = c.ink) },
                onClick = { menuOpen = false; onChangeColor() },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_delete), fontFamily = PlexSans, color = c.red) },
                onClick = { menuOpen = false; onDelete() },
            )
        }
      }
    }
}

/** The pinned-row Move up / Move down menu items, styled like the drawer's Favorites menu. */
@Composable
private fun PinMoveItems(pinIndex: Int, pinCount: Int, onMovePin: (delta: Int) -> Unit, onDone: () -> Unit) {
    if (pinIndex < 0) return
    val c = MaterialTheme.grove
    val canMoveUp = pinIndex > 0
    val canMoveDown = pinIndex < pinCount - 1
    DropdownMenuItem(
        text = { Text(stringResource(R.string.action_move_up), fontFamily = PlexSans, color = if (canMoveUp) c.ink else c.ink3) },
        enabled = canMoveUp,
        onClick = { onDone(); onMovePin(-1) },
    )
    DropdownMenuItem(
        text = { Text(stringResource(R.string.action_move_down), fontFamily = PlexSans, color = if (canMoveDown) c.ink else c.ink3) },
        enabled = canMoveDown,
        onClick = { onDone(); onMovePin(1) },
    )
}

@OptIn(ExperimentalFoundationApi::class)
/**
 * A row's name, then the live clock pill 6dp after it when [clockStart] is set.
 * The name gets the passed modifier, so it gives way to the pill on a narrow row.
 */
@Composable
private fun NameWithClockPill(clockStart: LocalDateTime?, name: @Composable (Modifier) -> Unit) {
    if (clockStart == null) {
        name(Modifier)
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        name(Modifier.weight(1f, fill = false))
        LiveClockPill(clockStart)
    }
}

@Composable
private fun FileRow(
    notebook: NotebookItem,
    showFileIcon: Boolean,
    depth: Int,
    showPathSubtitle: Boolean,
    flat: Boolean = false,
    /** Force the pin indicator on: the file itself isn't pinned, but a pinned ancestor folder is. */
    pinnedByFolder: Boolean = false,
    /** The running clock's start when it runs in this file: a live pill after the name. */
    clockStart: LocalDateTime? = null,
    onClick: () -> Unit,
    onOpenConflict: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onChangeIcon: () -> Unit,
    onDelete: () -> Unit,
    onForceReload: () -> Unit,
    onPin: () -> Unit,
    onUnpin: () -> Unit,
    /** Position among the live pins (-1 when not pinned) and their count, for Move up/down. */
    pinIndex: Int = -1,
    pinCount: Int = 0,
    onMovePin: (delta: Int) -> Unit = {},
) {
    val c = MaterialTheme.grove
    val letter = monogramLetter(notebook.displayName)
    val colorKey = notebook.color ?: nameHashPaletteKey(notebook.fileName)
    var menuOpen by remember { mutableStateOf(false) }
    // The monogram tile always starts at the row's own start padding; nesting is
    // conveyed by TreeRowContainer's indent alone, so a file's tile lines up with
    // its sibling folder tiles (which no longer carry a leading caret column).

    TreeRowContainer(depth = if (flat) 0 else depth) {
      Box {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .testTag("notebook_row")
                .semantics { contentDescription = notebook.displayName }
                .combinedClickable(onClick = onClick, onLongClick = { menuOpen = true })
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showFileIcon) {
                MonogramTile(letter = letter, colorKey = colorKey, size = 42.dp)
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                NameWithClockPill(clockStart) {
                    Text(
                        notebook.displayName,
                        fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp, color = c.ink,
                        modifier = it,
                    )
                }
                if (showPathSubtitle && notebook.dir.isNotEmpty()) {
                    Text(
                        "${notebook.dir}/",
                        fontFamily = PlexMono, fontSize = 11.sp, color = c.ink3,
                        modifier = Modifier.padding(top = 1.dp),
                    )
                }
                val ago = remember(notebook.lastModified) { DateUtils.getRelativeTimeSpanString(notebook.lastModified) }
                // Stub rows show only the timestamp until the background parse
                // fills in the count; avoids a "0 notes" flash before the jump.
                Text(
                    if (notebook.isIndexed) {
                        "${countLabel(R.plurals.count_notes, notebook.noteCount)} · $ago"
                    } else {
                        "$ago"
                    },
                    fontFamily = PlexSans, fontSize = 12.5.sp, color = c.ink2,
                )
            }
            if (notebook.isPinned || pinnedByFolder) {
                Icon(
                    painter = painterResource(R.drawable.ic_pin),
                    contentDescription = null,
                    tint = c.accent,
                    modifier = Modifier.padding(end = 6.dp).size(14.dp),
                )
            }
            if (notebook.hasConflict) {
                Pill(stringResource(R.string.notebooks_conflict_pill), fg = c.amber, bg = c.amberSoft, onClick = onOpenConflict)
            }
        }
        GroveDropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
        ) {
            if (notebook.isPinned) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.notebooks_menu_unpin), fontFamily = PlexSans, color = c.ink) },
                    onClick = { menuOpen = false; onUnpin() },
                )
                PinMoveItems(pinIndex, pinCount, onMovePin, onDone = { menuOpen = false })
            } else {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.notebooks_menu_pin), fontFamily = PlexSans, color = c.ink) },
                    onClick = { menuOpen = false; onPin() },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_rename), fontFamily = PlexSans, color = c.ink) },
                onClick = { menuOpen = false; onRename() },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.notebooks_menu_move), fontFamily = PlexSans, color = c.ink) },
                onClick = { menuOpen = false; onMove() },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.notebooks_menu_icon_color), fontFamily = PlexSans, color = c.ink) },
                onClick = { menuOpen = false; onChangeIcon() },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.notebooks_menu_force_reload), fontFamily = PlexSans, color = c.ink) },
                onClick = { menuOpen = false; onForceReload() },
            )
            if (notebook.hasConflict) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.notebooks_menu_resolve_conflict), fontFamily = PlexSans, color = c.amber) },
                    onClick = { menuOpen = false; onOpenConflict() },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_delete), fontFamily = PlexSans, color = c.red) },
                onClick = { menuOpen = false; onDelete() },
            )
        }
      }
    }
}

@Composable
private fun NoVaultState(onChooseFolder: () -> Unit) {
    val c = MaterialTheme.grove
    Box(
        Modifier.fillMaxSize().testTag("notebooks_empty_state"),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("✦", fontFamily = PlexMono, fontSize = 28.sp, color = c.ink3)
            Spacer(Modifier.height(10.dp))
            Text(
                stringResource(R.string.notebooks_no_vault_title),
                fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp, color = c.ink2,
            )
            Text(
                stringResource(R.string.notebooks_no_vault_body),
                fontFamily = PlexSans, fontSize = 13.sp, color = c.ink3,
            )
            Spacer(Modifier.height(16.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(c.accent)
                    .clickable(onClick = onChooseFolder)
                    .padding(horizontal = 22.dp, vertical = 13.dp),
            ) {
                Text(
                    stringResource(R.string.notebooks_no_vault_button),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp, color = c.accentInk,
                )
            }
        }
    }
}

@Composable
private fun CenterMessage(glyph: String, title: String, subtitle: String? = null) {
    val c = MaterialTheme.grove
    // Scrollable though it always fits: pull to refresh only sees drags that something scrolls.
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(glyph, fontFamily = PlexMono, fontSize = 28.sp, color = c.ink3)
            Spacer(Modifier.height(10.dp))
            Text(
                title,
                fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp, color = c.ink2,
            )
            if (subtitle != null) {
                Text(subtitle, fontFamily = PlexSans, fontSize = 13.sp, color = c.ink3)
            }
        }
    }
}

/**
 * "Move to folder…" destination picker (nested-folders plan §6). A bottom sheet
 * that drills the vault folder tree one level at a time: tapping a folder row
 * navigates into it, the breadcrumb jumps back out, and "Move here" targets the
 * folder currently shown. "New folder here" types a fresh sub-path that
 * [com.rrajath.grove.vault.Vault.moveNotebook] creates on the way.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MoveToFolderSheet(
    displayName: String,
    currentDir: String,
    notebooks: List<NotebookItem>,
    onServer: Boolean,
    vaultName: String,
    onConfirm: (newDir: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = MaterialTheme.grove
    var pickerDir by remember { mutableStateOf("") }
    var creatingFolder by remember { mutableStateOf(false) }
    var newFolder by remember { mutableStateOf("") }
    val childFolders = remember(notebooks, pickerDir) {
        drillLevel(notebooks, pickerDir).childFolders
    }

    com.rrajath.grove.ui.components.GroveModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    ) {
        Column(Modifier.padding(horizontal = 14.dp)) {
            Text(
                stringResource(R.string.notebooks_move_title, displayName),
                fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp, color = c.ink,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                stringResource(R.string.notebooks_move_currently_in, currentDir.ifEmpty { vaultName }),
                fontFamily = PlexSans, fontSize = 12.sp, color = c.ink2,
            )
            Spacer(Modifier.height(10.dp))
            Breadcrumb(
                vaultName = vaultName,
                dir = pickerDir,
                onExit = { pickerDir = "" },
                onNavigate = { pickerDir = it },
            )
            Spacer(Modifier.height(12.dp))
            LazyColumn(
                Modifier.heightIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (childFolders.isEmpty()) {
                    item {
                        Text(
                            stringResource(R.string.notebooks_move_no_subfolders),
                            fontFamily = PlexSans, fontSize = 13.sp, color = c.ink3,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    }
                }
                items(childFolders, key = { it.dir }) { node ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .border(1.dp, c.line, RoundedCornerShape(12.dp))
                            .clickable { pickerDir = node.dir }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("▪", fontFamily = PlexMono, fontSize = 15.sp, color = c.ink3)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            node.name,
                            fontFamily = PlexMono, fontWeight = FontWeight.Medium,
                            fontSize = 14.5.sp, color = c.ink, modifier = Modifier.weight(1f),
                        )
                        Text(
                            "${node.recursiveOrgCount}",
                            fontFamily = PlexSans, fontSize = 11.5.sp, color = c.ink3,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("›", fontFamily = PlexMono, fontSize = 15.sp, color = c.ink3)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            if (creatingFolder) {
                val error = if (onServer) FilenameValidation.errorForServerFolder(newFolder) else null
                OutlinedTextField(
                    value = newFolder,
                    onValueChange = { newFolder = it },
                    singleLine = true,
                    isError = error != null,
                    placeholder = { Text(stringResource(R.string.notebooks_folder_name_placeholder), fontFamily = PlexMono, color = c.ink3) },
                    textStyle = TextStyle(fontFamily = PlexMono, color = c.ink),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (error != null) {
                    Text(
                        error.asString(),
                        fontFamily = PlexSans, fontSize = 12.sp, color = c.red,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Spacer(Modifier.height(8.dp))
                val newDir = vaultPath(pickerDir, newFolder.trim().trim('/'))
                MoveConfirmButton(
                    label = stringResource(R.string.notebooks_move_create_here),
                    enabled = newFolder.isNotBlank() && newDir != currentDir && error == null,
                    onClick = { onConfirm(newDir) },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { creatingFolder = true }
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("＋", fontFamily = PlexMono, fontSize = 15.sp, color = c.accent)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.notebooks_move_new_folder),
                        fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp, color = c.accent,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = c.line)
            Row(
                Modifier.padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(c.surface2)
                        .border(1.dp, c.line, RoundedCornerShape(12.dp))
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                ) {
                    Text(
                        stringResource(R.string.action_cancel),
                        fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp, color = c.ink2,
                    )
                }
                MoveConfirmButton(
                    label = stringResource(R.string.notebooks_move_confirm, pickerDir.ifEmpty { vaultName }),
                    enabled = pickerDir != currentDir && !creatingFolder,
                    onClick = { onConfirm(pickerDir) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun MoveConfirmButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = MaterialTheme.grove
    Box(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (enabled) c.accent else c.surface2)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp, color = if (enabled) c.accentInk else c.ink3,
            maxLines = 1,
        )
    }
}

/**
 * Bottom inset added to every notebook list's `contentPadding` so the last row
 * can scroll clear of the floating [NotebooksDock] (≈ 60dp capsule + 6dp Capture
 * overhang + 22dp gap + breathing room). The dock's own `navigationBarsPadding()`
 * handles the system bar.
 */
private val DOCK_CLEARANCE = 96.dp

/**
 * Home-screen reachability dock — replaces the old Capture FAB. M3 Expressive's
 * floating toolbar (design variant 1e): a single `surface2` capsule
 * (`RoundedCornerShape(30.dp)`, `1dp` `line` border, 6dp inner padding, 4dp gap)
 * centred at the bottom of the screen, holding the [left] icon button, a raised
 * pill-shaped "＋ Capture" button in the middle (the primary action — 72dp tall
 * via `requiredHeight`, so it overhangs the capsule ~6dp top and bottom and reads
 * as lifted), and the [right] icon button. The capsule carries a layered drop
 * shadow so it floats above the list scrolling behind it; the Capture pill adds
 * its own accent-tinted shadow. Shown on the tree view and while drilling a
 * folder.
 *
 * [left] / [right] are the already-resolved side buttons ([resolveDock]); a Row
 * lays them out start to end, so they mirror in RTL. Each tap reports its
 * [DockAction] through [onAction].
 */
@Composable
internal fun NotebooksDock(
    left: DockAction,
    right: DockAction,
    onCapture: () -> Unit,
    onAction: (DockAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = MaterialTheme.grove
    val capsuleShape = RoundedCornerShape(30.dp)
    val pillShape = RoundedCornerShape(percent = 50)
    Box(
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(bottom = 22.dp),
        contentAlignment = Alignment.Center,
    ) {
        // A fixed-height capsule: the raised Capture pill overhangs it (see below)
        // and must not be clipped, so the shape is applied via background/shadows
        // (clip = false) rather than a .clip() on this Row. The border is a
        // drawBehind stroke (not Modifier.border, which paints over children) so
        // it passes behind the overhanging Capture pill.
        Row(
            Modifier
                .height(60.dp)
                .shadow(18.dp, capsuleShape, clip = false)
                .shadow(6.dp, capsuleShape, clip = false)
                .background(c.surface2, capsuleShape)
                .drawBehind {
                    val w = 1.dp.toPx()
                    drawRoundRect(
                        color = c.line,
                        topLeft = Offset(w / 2, w / 2),
                        size = Size(size.width - w, size.height - w),
                        cornerRadius = CornerRadius(30.dp.toPx() - w / 2),
                        style = Stroke(w),
                    )
                }
                .padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DockSlotButton(left, onAction)
            // requiredHeight ignores the 48dp content slot so the pill grows to
            // 72dp and, centred, overhangs the capsule by ~6dp top and bottom.
            Row(
                Modifier
                    .requiredHeight(72.dp)
                    .shadow(8.dp, pillShape, clip = false, ambientColor = c.accent, spotColor = c.accent)
                    .background(c.accent, pillShape)
                    .clip(pillShape)
                    .clickable(onClick = onCapture)
                    .testTag("notebooks_capture")
                    .padding(horizontal = 22.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("+", fontFamily = PlexSans, fontSize = 22.sp, color = c.accentInk)
                Spacer(Modifier.width(9.dp))
                Text(
                    stringResource(R.string.notebooks_dock_capture),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp, color = c.accentInk,
                )
            }
            DockSlotButton(right, onAction)
        }
    }
}

/** NEW-badge anchor for a dock side button, so a feature's dot follows whichever slot holds it. */
internal fun dockNewAnchor(action: DockAction): String? = when (action) {
    DockAction.SEARCH -> NewAnchors.DOCK_SEARCH
    DockAction.LINKED_NOTES_LOOKUP, DockAction.NEW_NOTEBOOK, DockAction.AGENDA, DockAction.DAILIES -> null
}

@Composable
private fun DockSlotButton(action: DockAction, onAction: (DockAction) -> Unit) {
    val (icon, description) = when (action) {
        DockAction.SEARCH -> searchIcon() to stringResource(R.string.nav_search)
        DockAction.NEW_NOTEBOOK -> notebookIcon() to stringResource(R.string.notebooks_new_notebook)
        DockAction.AGENDA -> agendaIcon() to stringResource(R.string.nav_agenda)
        DockAction.DAILIES -> dailiesIcon() to stringResource(R.string.nav_dailies)
        DockAction.LINKED_NOTES_LOOKUP -> documentSearchIcon() to stringResource(R.string.linked_notes_lookup_title)
    }
    val button = @Composable {
        // Tagged by storage key, so tests and Maestro flows find a slot whatever the locale.
        DockIconButton(icon, description, "dock_" + action.storageKey) { onAction(action) }
    }
    val anchor = dockNewAnchor(action)
    if (anchor != null) {
        NewDotBadge(anchor, ringColor = MaterialTheme.grove.surface2) { button() }
    } else {
        button()
    }
}

@Composable
private fun DockIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    testTag: String,
    onClick: () -> Unit,
) {
    val c = MaterialTheme.grove
    Box(
        Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(percent = 50))
            .clickable(onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = contentDescription,
            tint = c.ink,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
internal fun IconGlyph(glyph: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            glyph,
            fontFamily = PlexMono,
            fontSize = 22.sp,
            color = MaterialTheme.grove.ink,
        )
    }
}

@Composable
internal fun IconGlyph(icon: androidx.compose.ui.graphics.vector.ImageVector, contentDescription: String? = null, onClick: () -> Unit) {
    Box(
        Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = contentDescription,
            tint = MaterialTheme.grove.ink,
            modifier = Modifier.size(22.dp),
        )
    }
}

/**
 * [text] with the first occurrence of [phrase] drawn in [style] (the red
 * "permanently delete" in the delete dialogs). A translation that doesn't
 * contain [phrase] verbatim just loses the emphasis.
 */
private fun emphasized(text: String, phrase: String, style: SpanStyle): AnnotatedString = buildAnnotatedString {
    append(text)
    val start = if (phrase.isEmpty()) -1 else text.indexOf(phrase)
    if (start >= 0) addStyle(style, start, start + phrase.length)
}

/** Longest a pull waits for its debounced sync pass to start before dropping the spinner. */
private const val PULL_SYNC_START_TIMEOUT_MS = 2_000L

/** Show the bar only once a pass has run this long, so a no-op sync doesn't flash it. */
private const val INDEXING_BAR_SHOW_DELAY_MS = 250L

/** [IndexingProgressBar]'s last determinate fraction, outside the snapshot system. */
private class LastFraction {
    var value: Float? = null
}

private fun SyncState.isBusy(): Boolean = this is SyncState.Checking || this is SyncState.Pulling

/**
 * Thin 2dp bar pinned under the Notebooks top bar while a sync pass runs:
 * indeterminate while scanning for changes ([SyncState.Checking]), then filling
 * with files indexed so far ([SyncState.Pulling] index / total). Collects
 * [syncStates] itself, like [SyncStatusIcon].
 */
@Composable
private fun IndexingProgressBar(syncStates: StateFlow<SyncState>, modifier: Modifier = Modifier) {
    val c = MaterialTheme.grove
    val syncState by syncStates.collectAsStateWithLifecycle()
    val busy = syncState.isBusy()
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(busy) {
        if (busy) {
            delay(INDEXING_BAR_SHOW_DELAY_MS)
            visible = true
        } else {
            visible = false
        }
    }
    // Keep the last fraction through the fade-out instead of snapping back to indeterminate.
    // A plain holder, not state: writing state read in this same composition would
    // invalidate it and run a second pass on every sync tick.
    val lastFraction = remember { LastFraction() }
    val fraction: Float? = when (val sync = syncState) {
        is SyncState.Pulling -> sync.index.toFloat() / sync.total.coerceAtLeast(1)
        is SyncState.Checking -> null
        else -> lastFraction.value
    }
    lastFraction.value = fraction
    val animated by animateFloatAsState(fraction ?: 0f, tween(200), label = "indexingProgress")
    val description = stringResource(R.string.notebooks_indexing)
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier
            .fillMaxWidth()
            .testTag("notebooks_indexing_bar")
            .semantics { contentDescription = description },
    ) {
        val barModifier = Modifier.fillMaxWidth().height(2.dp)
        if (fraction != null) {
            LinearProgressIndicator(
                progress = { animated.coerceIn(0f, 1f) },
                modifier = barModifier,
                color = c.accent,
                trackColor = Color.Transparent,
                strokeCap = StrokeCap.Butt,
                gapSize = 0.dp,
                drawStopIndicator = {},
            )
        } else {
            LinearProgressIndicator(
                modifier = barModifier,
                color = c.accent,
                trackColor = Color.Transparent,
                strokeCap = StrokeCap.Butt,
                gapSize = 0.dp,
            )
        }
    }
}
