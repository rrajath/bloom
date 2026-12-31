package com.rrajath.grove.ui.screens

import com.rrajath.grove.ui.components.clock.RunningClockMark
import com.rrajath.grove.ui.components.clock.ReadClockChip
import com.rrajath.grove.ui.components.clock.ClockControl
import com.rrajath.grove.ui.clock.ClockDialogsHost
import android.content.ClipData
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.rrajath.grove.R
import com.rrajath.grove.ui.components.GroveDropdownMenu
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalClipboard
import com.rrajath.grove.ui.util.backArrowGlyph
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rrajath.grove.data.FavoriteNote
import com.rrajath.grove.data.containsIdOf
import com.rrajath.grove.data.matches
import com.rrajath.grove.org.BlockParser
import com.rrajath.grove.org.INTRO_LINE_INDEX
import com.rrajath.grove.org.OrgBlock
import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.org.OrgHeadline
import com.rrajath.grove.org.OrgMutations
import com.rrajath.grove.org.OrgTimestamp
import com.rrajath.grove.org.runningClock
import com.rrajath.grove.org.clockSummary
import com.rrajath.grove.settings.FontSizePreference
import com.rrajath.grove.ui.components.ReadEditToggle
import com.rrajath.grove.ui.components.rememberTapFlash
import com.rrajath.grove.ui.vault.RepeatAdvance
import com.rrajath.grove.ui.components.CollapsibleBlockSection
import com.rrajath.grove.ui.components.CollapsibleKvSection
import com.rrajath.grove.ui.components.CollapsibleLogSection
import com.rrajath.grove.ui.components.blockWordWraps
import com.rrajath.grove.ui.components.FavoriteStar
import com.rrajath.grove.ui.components.GroveToast
import com.rrajath.grove.ui.components.ProvideSheetToast
import com.rrajath.grove.attach.AttachmentInventory
import com.rrajath.grove.attach.ParagraphSegment
import com.rrajath.grove.attach.attrOrgWidth
import com.rrajath.grove.attach.hasImageLink
import com.rrajath.grove.attach.isAttrOnlyRun
import com.rrajath.grove.attach.splitParagraphAtImages
import com.rrajath.grove.ui.attach.AttachmentImage
import com.rrajath.grove.ui.attach.HeadingDeleteAttachmentsSheet
import com.rrajath.grove.ui.attach.ProvideAttachmentRendering
import com.rrajath.grove.ui.attach.LocalAttachmentRender
import com.rrajath.grove.ui.attach.chipLinksIn
import com.rrajath.grove.ui.attach.fileNotFoundMessage
import com.rrajath.grove.ui.attach.rememberChipRun
import com.rrajath.grove.ui.components.GroveTopBar
import com.rrajath.grove.ui.components.GroveUndoSnackbar
import com.rrajath.grove.ui.editor.MetadataSheet
import com.rrajath.grove.ui.components.OrgTableView
import com.rrajath.grove.ui.components.Pill
import com.rrajath.grove.ui.components.annotateOrgInline
import com.rrajath.grove.ui.components.doubleTapToEdit
import com.rrajath.grove.ui.components.rowTap
import com.rrajath.grove.ui.components.EditorMenuFab
import com.rrajath.grove.ui.components.linkPressHandler
import com.rrajath.grove.ui.components.orgInlineLinks
import com.rrajath.grove.ui.components.orgInlineStartsRtl
import com.rrajath.grove.ui.components.ScrollJumpButtons
import com.rrajath.grove.ui.newbadge.NewAnchors
import com.rrajath.grove.ui.newbadge.NewDotBadge
import com.rrajath.grove.ui.theme.ContentFontScale
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.PlexSerif
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.theme.priorityColor
import com.rrajath.grove.ui.util.IntSetSaver
import com.rrajath.grove.ui.vault.DocumentUiState
import com.rrajath.grove.ui.vault.DocumentViewModel
import com.rrajath.grove.ui.vault.NoteRef
import com.rrajath.grove.ui.vault.PendingEdit
import com.rrajath.grove.ui.vault.compactFileLabel
import com.rrajath.grove.ui.vault.headlineFor
import com.rrajath.grove.ui.util.asString

/**
 * Read mode per design spec §5: rendered note (own body + subtree).
 * Edit mode is M5; the toggle shows a hint until then.
 */
@Composable
fun ReadNoteScreen(
    noteRef: NoteRef,
    onBack: () -> Unit,
    onOpenNote: (NoteRef) -> Unit,
    /**
     * Double-tap anywhere switches to edit mode. Double-tapping a specific
     * subheading's title/body passes that heading's line index so the editor
     * can land the cursor there instead of at the top; `null` for taps on
     * the note's own heading/blank space or the Read/Edit toggle.
     */
    onEdit: (Int?) -> Unit,
    /**
     * A breadcrumb segment was tapped: `null` for the file/notebook segment
     * (opens the full outline), or a heading's line index (narrows the
     * outline to that heading's subtree).
     */
    onOpenBreadcrumb: (Int?) -> Unit = {},
    /** The breadcrumb's leading Notebooks segment: back to the Notebooks home. Null hides it. */
    onOpenNotebooks: (() -> Unit)? = null,
    /**
     * A tapped org link resolved to a whole file (`[[file:other.org]]`): open
     * that file's outline. Heading/`id:` links go through [onOpenNote] instead.
     */
    onOpenOutline: (fileName: String) -> Unit = {},
    /**
     * Double-tapping a `:PROPERTIES:` or `:LOGBOOK:` drawer opens an editor scoped to just
     * that drawer. [kind] is `"headingProps"` or `"headingLog"`; [ref] identifies the
     * owning heading.
     */
    onOpenDrawer: (kind: String, ref: NoteRef) -> Unit = { _, _ -> },
    /**
     * Double-tapping a `#+BEGIN_x … #+END_x` block opens an editor scoped to just that
     * block. [line] is the absolute doc line of its `#+BEGIN` (or first affiliated line).
     */
    onOpenBlock: (fileName: String, line: Int) -> Unit = { _, _ -> },
    /** Opens a present inline image in the full-screen viewer: (vault path, filename). */
    onOpenImage: ((path: String, name: String) -> Unit)? = null,
    /** Settings toggle: show collapsible sections for `:PROPERTIES:`/`:LOGBOOK:` drawers. */
    showPropertyDrawers: Boolean = true,
    /** Settings § Notes: font-size lever for the rendered note. App chrome is unaffected. */
    readModeFontSize: FontSizePreference = FontSizePreference.MEDIUM,
    /** Favorited headlines in this file, matched per-heading by customId, marked with a ★. */
    favorites: List<FavoriteNote> = emptyList(),
    /**
     * The intro (heading-less content) was just given a blank heading because a
     * metadata action needed one; the arg is that heading's line. The host re-opens
     * the note at that line so it continues as an ordinary note. Intro refs only.
     */
    onPromotedToHeading: (Int) -> Unit = {},
    /**
     * The note editor's unsaved buffer for this note, when it holds one. Read mode
     * renders it in place of what is on disk, and folds its own mutations back into
     * it, so switching Read ⇄ Edit never has to write the file.
     */
    pendingEdit: PendingEdit? = null,
    /** A read-mode mutation was folded into [pendingEdit]; the arg is the new subtree text. */
    onPendingBufferChanged: (String) -> Unit = {},
    /** [pendingEdit] had to go to disk with a restructuring mutation; the editor should let it go. */
    onPendingPersisted: () -> Unit = {},
    /** Tapping the unsaved-changes indicator: write [pendingEdit] to disk now. */
    onSavePending: () -> Unit = {},
    /**
     * Opened from a reminder's Clock in while another clock runs: clock in on
     * the heading once it shows, so the switch dialog asks about the other clock.
     * Runs once per screen, not again after a rotation or a return.
     */
    clockInOnOpen: Boolean = false,
    /**
     * 0-based body line index (`bodyOf(h)` or `introBody`) to scroll to and briefly
     * highlight with the Reveal wash (tapped Search text match). Runs once per entry.
     */
    revealBodyLine: Int? = null,
    viewModel: DocumentViewModel = viewModel(factory = DocumentViewModel.Factory),
) {
    val c = MaterialTheme.grove
    val state by viewModel.state.collectAsStateWithLifecycle()
    var revealDone by rememberSaveable(noteRef, revealBodyLine) { mutableStateOf(false) }
    // The heading shown, followed through edits that move it (a clock switch that
    // closed a clock above it), in the same composition the new document arrives in.
    var shownLine by rememberSaveable(noteRef) { mutableIntStateOf(noteRef.lineIndex) }
    var remappedFor by remember { mutableStateOf<DocumentUiState.Loaded?>(null) }
    (state as? DocumentUiState.Loaded)?.let { loaded ->
        val lineRemap = loaded.lineRemap
        if (lineRemap != null && remappedFor !== loaded && !noteRef.isIntro) {
            remappedFor = loaded
            lineRemap(shownLine)?.let { shownLine = it }
        }
    }
    val shownRef = if (shownLine == noteRef.lineIndex) noteRef else noteRef.copy(lineIndex = shownLine)
    val allTags by viewModel.allTags.collectAsStateWithLifecycle()
    val refileState by viewModel.refile.collectAsStateWithLifecycle()
    val introPromotedLine by viewModel.introPromotedLine.collectAsStateWithLifecycle()
    LaunchedEffect(introPromotedLine) {
        introPromotedLine?.let { line ->
            viewModel.clearIntroPromoted()
            onPromotedToHeading(line)
        }
    }
    val snack by viewModel.snack.collectAsStateWithLifecycle()
    val toast by viewModel.toast.collectAsStateWithLifecycle()
    val repeatAdvance by viewModel.repeatAdvanced.collectAsStateWithLifecycle()
    // Resolves a tapped org link (heading/id: → Read mode, whole file → outline,
    // external scheme → OS, unresolved → toast). See DocumentViewModel.openOrgLink.
    val onOpenLink: (String) -> Unit = remember(viewModel, onOpenNote, onOpenOutline, shownRef) {
        { target -> viewModel.openOrgLink(target, noteRef.fileName, onOpenNote, onOpenOutline, scopeNote = shownRef) }
    }
    val showToast: (String) -> Unit = remember(viewModel) { { message -> viewModel.showToast(message) } }
    val resources = LocalResources.current
    val deleteScope = rememberCoroutineScope()
    var metadataOpen by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var deleteInventory by remember { mutableStateOf<AttachmentInventory?>(null) }
    // Set on a completed move (refileConfirm/refileToArchive/refileToLastUsed), not a plain
    // cancel/back-out. The move itself (file write + the "Refiled to X" snack) runs async in
    // viewModel.viewModelScope *after* `refile` is already nulled out to close the sheet, so
    // this can't just watch `refile`: leaving immediately would pop this screen's back-stack
    // entry — and with it viewModel's scope — out from under that still-in-flight coroutine.
    // Instead it waits for the snack this move ends with to actually appear and then clear,
    // which both guarantees the write has landed and gives the user the undo window this
    // screen closing shouldn't cut short. A tap on Undo restores this exact note in place
    // (same fileName/lineIndex), so it clears the flag instead of leaving.
    var refileAwaitingLeave by remember { mutableStateOf(false) }
    var refileSnackSeen by remember { mutableStateOf(false) }
    LaunchedEffect(snack) {
        if (!refileAwaitingLeave) return@LaunchedEffect
        if (snack != null) {
            refileSnackSeen = true
        } else if (refileSnackSeen) {
            refileAwaitingLeave = false
            refileSnackSeen = false
            onBack()
        }
    }
    val currentHeadline = (state as? DocumentUiState.Loaded)?.document?.headlineFor(shownRef)
    var clockInPending by rememberSaveable(noteRef) { mutableStateOf(clockInOnOpen) }
    LaunchedEffect(clockInPending, currentHeadline != null) {
        val h = currentHeadline
        if (clockInPending && h != null) {
            clockInPending = false
            // Already running (a second tap on a reminder's Clock in): just show it.
            val doc = (state as? DocumentUiState.Loaded)?.document
            if (doc?.runningClock(h) == null) viewModel.clockIn(h)
        }
    }
    // Reload whenever the screen comes back to the foreground (e.g. returning
    // from the editor) so saved edits show immediately. The ON_RESUME right
    // after this screen enters composition is skipped: the LaunchedEffect
    // below already loads on entry, so that first resume would just be a
    // redundant second load (and a second Loaded emission) of the same file.
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var seenFirstResume by remember(noteRef.fileName) { mutableStateOf(false) }
    androidx.compose.runtime.DisposableEffect(lifecycleOwner, noteRef.fileName) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                if (seenFirstResume) {
                    viewModel.load(noteRef.fileName)
                } else {
                    seenFirstResume = true
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // Registered before the load below (SideEffect runs while composition is
    // applied, LaunchedEffect bodies after) so the very first read already
    // splices in the editor's unsaved buffer.
    androidx.compose.runtime.SideEffect {
        viewModel.setPendingEdit(pendingEdit, onPendingBufferChanged, onPendingPersisted)
    }
    // Re-keyed on pendingEdit as well: every edit the buffer picks up (in the
    // editor, or from this screen's own mutations) re-splices into the rendered
    // document.
    LaunchedEffect(noteRef.fileName, pendingEdit) { viewModel.load(noteRef.fileName) }

    ProvideSheetToast(toast) {
    Scaffold(
        containerColor = c.bg,
        topBar = {
            GroveTopBar(
                leading = {
                    IconGlyph(backArrowGlyph(), onClick = onBack)
                    // Mirrors the editor's save icon: green means what's rendered
                    // here is the editor's unsaved buffer, and a tap writes it.
                    if (pendingEdit != null) {
                        Icon(
                            Icons.Outlined.Save,
                            contentDescription = stringResource(R.string.read_unsaved_save),
                            tint = c.green,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(onClick = onSavePending)
                                .padding(10.dp),
                        )
                    }
                },
                actions = {
                    ReadEditToggle(isEditing = false, onToggle = { onEdit(null) })
                },
                subtitle = {
                    (state as? DocumentUiState.Loaded)?.document?.let { doc ->
                        if (noteRef.isIntro) {
                            // No heading segment: the intro sits above every heading.
                            ReadModeBreadcrumb(noteRef.fileName, emptyList(), onOpenBreadcrumb, onOpenNotebooks = onOpenNotebooks)
                        } else doc.headlineFor(shownRef)?.let { h ->
                            val path = remember(doc, h) {
                                val chain = mutableListOf(h)
                                var p = doc.parent(h)
                                while (p != null) {
                                    chain.add(0, p)
                                    p = doc.parent(p)
                                }
                                chain.toList()
                            }
                            ReadModeBreadcrumb(noteRef.fileName, path, onOpenBreadcrumb, onOpenNotebooks = onOpenNotebooks)
                        }
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().testTag("read_note_screen")) {
        when (val s = state) {
            is DocumentUiState.Loading -> {}
            is DocumentUiState.Error -> Box(
                Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                Text(s.message.asString(), fontFamily = PlexSans, color = c.ink2)
            }

            is DocumentUiState.Loaded -> {
                val doc = s.document
                val headline = doc.headlineFor(shownRef)
                if (noteRef.isIntro && doc.hasIntro) {
                    val listState = rememberLazyListState()
                    Box(Modifier.fillMaxSize().padding(padding)) {
                        ProvideAttachmentRendering(
                            orgFile = noteRef.fileName,
                            doc = doc,
                            preferLines = null,
                            openTarget = onOpenLink,
                            toast = showToast,
                            openImage = onOpenImage,
                        ) {
                        IntroContent(
                            doc = doc,
                            listState = listState,
                            onOpenLink = onOpenLink,
                            onEdit = { onEdit(null) },
                            onOpenBlock = { line -> onOpenBlock(noteRef.fileName, line) },
                            onToggleCheckbox = { line, longPress ->
                                if (longPress) viewModel.toggleChecklistProgress(line)
                                else viewModel.toggleChecklistDone(line)
                            },
                            revealBodyLine = revealBodyLine,
                            revealDone = revealDone,
                            onRevealDone = { revealDone = true },
                            modifier = Modifier.fillMaxSize(),
                        )
                        }
                        Column(
                            Modifier
                                .align(Alignment.BottomEnd)
                                // 16dp end = the end gutter, matching the
                                // Read/Edit toggle above it.
                                .padding(end = 16.dp, bottom = 16.dp),
                            horizontalAlignment = Alignment.End,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            ScrollJumpButtons(listState = listState)
                            NewDotBadge(NewAnchors.TOPBAR_MENU) {
                                EditorMenuFab(onClick = { metadataOpen = true })
                            }
                        }
                    }
                } else if (headline == null) {
                    Box(
                        Modifier.fillMaxSize().padding(padding),
                        contentAlignment = Alignment.Center,
                    ) { Text(stringResource(R.string.read_note_not_found), fontFamily = PlexSans, color = c.ink2) }
                } else {
                    val listState = rememberLazyListState()
                    Box(Modifier.fillMaxSize().padding(padding)) {
                        ContentFontScale(readModeFontSize) {
                        ProvideAttachmentRendering(
                            orgFile = noteRef.fileName,
                            doc = doc,
                            preferLines = remember(doc, headline) { headline.lineIndex until doc.subtreeEndLine(headline) },
                            openTarget = onOpenLink,
                            toast = showToast,
                            openImage = onOpenImage,
                        ) {
                        NoteContent(
                            doc = doc,
                            headline = headline,
                            listState = listState,
                            modifier = Modifier
                                .fillMaxSize()
                                // Fallback: double-tap on blank space (not over any
                                // rendered text run) still switches to edit mode. Taps
                                // that land on actual text are handled per-run below
                                // (doubleTapToEdit on each OrgText/line), which wins the
                                // gesture race against SelectionContainer's own
                                // double-tap-select-word, so in practice this outer
                                // catch-all only ever fires for empty margins.
                                .pointerInput(Unit) {
                                    detectTapGestures(onDoubleTap = { onEdit(null) })
                                },
                            onOpenLink = onOpenLink,
                            fileName = noteRef.fileName,
                            onEditAt = onEdit,
                            onOpenDrawer = onOpenDrawer,
                            onOpenBlock = { line -> onOpenBlock(noteRef.fileName, line) },
                            onToggleCheckbox = { line, longPress ->
                                if (longPress) viewModel.toggleChecklistProgress(line)
                                else viewModel.toggleChecklistDone(line)
                            },
                            showPropertyDrawers = showPropertyDrawers,
                            favorites = favorites,
                            repeatAdvance = repeatAdvance,
                            onRepeatAdvanceShown = viewModel::clearRepeatAdvanced,
                            onClockIn = { viewModel.clockIn(headline) },
                            onClockOut = { viewModel.clockOut(headline) },
                            onCancelClock = { viewModel.cancelClock(headline) },
                            revealBodyLine = revealBodyLine,
                            revealDone = revealDone,
                            onRevealDone = { revealDone = true },
                        )
                        }
                        }
                        Column(
                            Modifier
                                .align(Alignment.BottomEnd)
                                // 16dp end = the end gutter, matching the
                                // Read/Edit toggle above it.
                                .padding(end = 16.dp, bottom = 16.dp),
                            horizontalAlignment = Alignment.End,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            ScrollJumpButtons(listState = listState)
                            NewDotBadge(NewAnchors.TOPBAR_MENU) {
                                EditorMenuFab(onClick = { metadataOpen = true })
                            }
                        }
                    }
                }
            }
        }
        GroveUndoSnackbar(
            snack = snack,
            onUndo = {
                // Restores this exact note (same fileName/lineIndex) in place, so the
                // pending auto-leave from the move this snack belongs to must not fire.
                refileAwaitingLeave = false
                refileSnackSeen = false
                viewModel.undo()
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(padding)
                .padding(bottom = 16.dp),
        )
        GroveToast(
            toast = toast,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(padding)
                .padding(bottom = 16.dp),
        )
        }
    }

    if (metadataOpen) {
        val headline = currentHeadline
        val doc = (state as? DocumentUiState.Loaded)?.document
        if (noteRef.isIntro && doc != null && doc.hasIntro) {
            // No heading yet: every chip first inserts a blank top-level heading
            // above the content (one atomic edit), then applies its change; the
            // screen then re-opens the note at that heading. Refile is hidden —
            // there's nothing to move until the content has a heading.
            val now = { java.time.LocalDateTime.now() }
            val resources = LocalResources.current
            val none = stringResource(R.string.metadata_toast_none)
            MetadataSheet(
                headline = null,
                keywords = doc.keywords,
                allTags = allTags,
                onChangeKeyword = { kw ->
                    metadataOpen = false
                    viewModel.withIntroHeading(resources.getString(R.string.metadata_toast_state, kw ?: none)) { d, h ->
                        OrgMutations.changeKeyword(d, h, kw, d.keywords, now())
                    }
                },
                onSetPriority = { p ->
                    metadataOpen = false
                    viewModel.withIntroHeading(resources.getString(R.string.metadata_toast_priority, p?.let { "#$it" } ?: none)) { d, h ->
                        OrgMutations.setPriority(d, h, p)
                    }
                },
                onSetTags = { tags ->
                    metadataOpen = false
                    viewModel.withIntroHeading("") { d, h -> OrgMutations.setTags(d, h, tags) }
                },
                onSetPlanningDates = { dates ->
                    metadataOpen = false
                    viewModel.withIntroHeading(resources.getString(R.string.metadata_toast_planning_updated)) { d, h ->
                        OrgMutations.setPlanningAndActiveTimestamps(d, h, dates)
                    }
                },
                onAddNote = { note ->
                    metadataOpen = false
                    viewModel.withIntroHeading(resources.getString(R.string.metadata_toast_note_added)) { d, h ->
                        OrgMutations.appendLogbookNote(
                            d, h, note.trim(),
                            OrgTimestamp(
                                now().toLocalDate(),
                                time = now().toLocalTime().withSecond(0).withNano(0),
                                active = false,
                            ),
                        )
                    }
                },
                onGenerateId = {
                    metadataOpen = false
                    viewModel.generateIntroId(resources.getString(R.string.metadata_toast_org_id_generated))
                },
                onRefile = {},
                showRefile = false,
                showFavorite = true,
                isFavorite = favorites.any { it.lineIndex == INTRO_LINE_INDEX },
                onToggleFavorite = { viewModel.toggleIntroFavorite() },
                targetLabel = stringResource(R.string.read_intro_metadata_target),
                onDismiss = { metadataOpen = false },
            )
        } else if (headline != null && doc != null) {
            MetadataSheet(
                headline = headline,
                keywords = doc.keywords,
                allTags = allTags,
                onChangeKeyword = { kw -> viewModel.setState(headline, kw) },
                onSetPriority = { p -> viewModel.setPriority(headline, p) },
                onSetTags = { tags -> viewModel.setTags(headline, tags) },
                onSetPlanningDates = { dates -> viewModel.setPlanningDates(headline, dates) },
                onAddNote = { note -> viewModel.addNote(headline, note) },
                onGenerateId = { viewModel.generateId(headline) },
                onRefile = { metadataOpen = false; viewModel.startRefile(headline) },
                showFavorite = true,
                isFavorite = favorites.any { it.matches(headline) },
                onToggleFavorite = { viewModel.toggleFavorite(headline) },
                onIdCopied = { viewModel.showToast(resources.getString(R.string.metadata_toast_org_id_copied)) },
                onDelete = {
                    metadataOpen = false
                    deleteScope.launch {
                        val inv = viewModel.headingDeleteAttachments(setOf(headline.lineIndex))
                        if (inv.isEmpty) confirmDelete = true else deleteInventory = inv
                    }
                },
                clock = ClockControl.of(
                    doc, headline,
                    onIn = { viewModel.clockIn(headline) },
                    onOut = { viewModel.clockOut(headline) },
                    onCancel = { viewModel.cancelClock(headline) },
                ),
                onDismiss = { metadataOpen = false },
            )
        }
    }

    val deleteHeadline = currentHeadline
    deleteInventory?.let { inv ->
        if (deleteHeadline != null) {
            HeadingDeleteAttachmentsSheet(
                title = deleteHeadline.title,
                count = 1,
                inventory = inv,
                onDelete = { deleteAttachments ->
                    refileAwaitingLeave = true
                    viewModel.deleteNotes(setOf(deleteHeadline.lineIndex), inv.takeIf { deleteAttachments })
                    deleteInventory = null
                },
                onDismiss = { deleteInventory = null },
            )
        }
    }

    if (confirmDelete && deleteHeadline != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = c.surface,
            title = {
                Text(
                    stringResource(R.string.outline_delete_one_title),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp, color = c.ink,
                )
            },
            text = {
                Text(
                    stringResource(R.string.outline_delete_one_body),
                    fontFamily = PlexSans, fontSize = 14.sp, color = c.ink2,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    refileAwaitingLeave = true
                    viewModel.deleteNotes(setOf(deleteHeadline.lineIndex))
                    confirmDelete = false
                }) { Text(stringResource(R.string.action_delete), color = c.red, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text(stringResource(R.string.action_cancel), color = c.ink2)
                }
            },
        )
    }

    ClockDialogsHost(viewModel.clockActions)

    refileState?.let { refile ->
        val doc = (state as? DocumentUiState.Loaded)?.document
        RefileSheet(
            state = refile,
            currentFileName = noteRef.fileName,
            currentDoc = doc,
            onPickNotebook = viewModel::refilePickNotebook,
            onDrillInto = viewModel::refileDrillInto,
            onBack = viewModel::refileBack,
            onCancel = viewModel::refileCancel,
            onConfirm = { refileAwaitingLeave = true; viewModel.refileConfirm() },
            onArchive = { refileAwaitingLeave = true; viewModel.refileToArchive() },
            onPickLastUsed = { refileAwaitingLeave = true; viewModel.refileToLastUsed() },
            onSelectSearchResult = viewModel::refileSelectSearchResult,
        )
    }
    }
}

/**
 * Path to the current heading, e.g. "shopping.org › Errands › Groceries",
 * led by a "Notebooks" segment when [onOpenNotebooks] is set.
 * Every segment is tappable: Notebooks returns to the Notebooks home, the file
 * segment opens the full outline, each heading segment narrows the outline to
 * that heading's subtree. The file
 * segment is folder-compacted (see [compactFileLabel]) and the whole trail
 * scrolls horizontally on one line instead of wrapping, so a long roam path
 * never crowds the top bar.
 */
@Composable
internal fun ReadModeBreadcrumb(
    fileName: String,
    path: List<OrgHeadline>,
    onOpenBreadcrumb: (Int?) -> Unit,
    modifier: Modifier = Modifier,
    onOpenNotebooks: (() -> Unit)? = null,
) {
    val c = MaterialTheme.grove
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onOpenNotebooks != null) {
            Text(
                stringResource(R.string.nav_notebooks),
                fontFamily = PlexMono, fontSize = 11.5.sp, color = c.ink3,
                maxLines = 1,
                modifier = Modifier.clickable(onClick = onOpenNotebooks).testTag("breadcrumb_notebooks"),
            )
            Text(" › ", fontFamily = PlexMono, fontSize = 11.5.sp, color = c.ink3, maxLines = 1)
        }
        Text(
            compactFileLabel(fileName),
            fontFamily = PlexMono, fontSize = 11.5.sp, color = c.ink3,
            maxLines = 1,
            modifier = Modifier.clickable { onOpenBreadcrumb(null) },
        )
        path.forEach { h ->
            Text(" › ", fontFamily = PlexMono, fontSize = 11.5.sp, color = c.ink3, maxLines = 1)
            Text(
                h.title,
                fontFamily = PlexMono, fontSize = 11.5.sp, color = c.ink3,
                maxLines = 1,
                modifier = Modifier.clickable { onOpenBreadcrumb(h.lineIndex) },
            )
        }
    }
}

/**
 * Read view for a file's heading-less content (everything before the first `*`).
 * Renders only that content, as org body blocks — no title, no heading, no
 * subtree. Double-tap switches to the intro editor; links and checkboxes work
 * as in [NoteContent].
 */
@Composable
private fun IntroContent(
    doc: OrgDocument,
    listState: LazyListState,
    onOpenLink: (String) -> Unit,
    onEdit: () -> Unit,
    onOpenBlock: (Int) -> Unit,
    /** Toggle a checklist box: `longPress` false = tap (done), true = long-press (in-progress). */
    onToggleCheckbox: (line: Int, longPress: Boolean) -> Unit,
    revealBodyLine: Int? = null,
    revealDone: Boolean = false,
    onRevealDone: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val c = MaterialTheme.grove
    val lineReveal = rememberBodyLineReveal(revealBodyLine?.takeIf { it >= 0 })
    BodyLineRevealEffect(lineReveal, listState, revealDone, onRevealDone)
    var boxCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var linkMenuState by remember { mutableStateOf<Pair<String, IntOffset>?>(null) }
    val openLink = onOpenLink
    val onLinkLongPress: (String, Offset, LayoutCoordinates) -> Unit = remember {
        { target, textLocalPos, textCoords ->
            boxCoords?.let {
                val boxLocalPos = it.localPositionOf(textCoords, textLocalPos)
                linkMenuState = target to IntOffset(boxLocalPos.x.toInt(), boxLocalPos.y.toInt())
            }
        }
    }
    val body = remember(doc) { doc.introBody.toList() }

    Box(Modifier.onGloballyPositioned { boxCoords = it }) {
        LazyColumn(
            state = listState,
            modifier = modifier.pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { onEdit() })
            },
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 48.dp),
        ) {
            item(key = "intro-body") {
                SelectionContainer {
                    Column(Modifier.onGloballyPositioned { lineReveal.itemCoords = it }) {
                        BodyBlocks(body, doc.introStart, onToggleCheckbox, openLink, onLinkLongPress, onEdit, onOpenBlock, reveal = lineReveal)
                    }
                }
            }
            item(key = "bottom-spacer") { Spacer(Modifier.height(40.dp)) }
        }

        val (target, anchorOffset) = linkMenuState ?: (null to IntOffset.Zero)
        if (target != null && anchorOffset != IntOffset.Zero) {
            Box(Modifier.offset { anchorOffset }) {
                GroveDropdownMenu(
                    expanded = true,
                    onDismissRequest = { linkMenuState = null },
                ) {
                    LinkActionMenuItems(target, onDismiss = { linkMenuState = null })
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NoteContent(
    doc: OrgDocument,
    headline: OrgHeadline,
    fileName: String,
    onOpenLink: (String) -> Unit,
    onEditAt: (Int?) -> Unit,
    onOpenDrawer: (kind: String, ref: NoteRef) -> Unit,
    onOpenBlock: (Int) -> Unit,
    /** Toggle a checklist box: `longPress` false = tap (done), true = long-press (in-progress). */
    onToggleCheckbox: (line: Int, longPress: Boolean) -> Unit,
    listState: LazyListState,
    modifier: Modifier = Modifier,
    showPropertyDrawers: Boolean = true,
    favorites: List<FavoriteNote> = emptyList(),
    /** Pending "a repeater just advanced" event; see [DocumentViewModel.repeatAdvanced]. */
    repeatAdvance: RepeatAdvance? = null,
    /** [repeatAdvance] has been flashed; the arg is its id. */
    onRepeatAdvanceShown: (Long) -> Unit = {},
    /** The idle clock chip was tapped: clock in on the shown heading. */
    onClockIn: () -> Unit = {},
    /** The running clock chip was tapped: clock it out. */
    onClockOut: () -> Unit = {},
    /** The running clock chip's long-press cancel was confirmed. */
    onCancelClock: () -> Unit = {},
    /** 0-based line index within `doc.bodyOf(headline)` to scroll to and highlight once. */
    revealBodyLine: Int? = null,
    revealDone: Boolean = false,
    onRevealDone: () -> Unit = {},
) {
    val c = MaterialTheme.grove
    val targetOwnBodyLine = revealBodyLine?.let { it - headline.bodyDedicatedLineCount }?.takeIf { it >= 0 }
    val lineReveal = rememberBodyLineReveal(targetOwnBodyLine)
    BodyLineRevealEffect(lineReveal, listState, revealDone, onRevealDone)
    // Marking a recurring task done keeps its keyword and only moves the date,
    // so flash just the SCHEDULED/DEADLINE chip(s) that moved, for the user to
    // notice. Same flash as the timestamp picker's preview.
    val scheduledFlash = rememberTapFlash("scheduledAdvanceFlash")
    val deadlineFlash = rememberTapFlash("deadlineAdvanceFlash")
    LaunchedEffect(repeatAdvance) {
        val advance = repeatAdvance ?: return@LaunchedEffect
        if (advance.lineIndex == headline.lineIndex) {
            if (advance.planning.scheduled) scheduledFlash.trigger()
            if (advance.planning.deadline) deadlineFlash.trigger()
        }
        onRepeatAdvanceShown(advance.id)
    }
    // Per-section collapse state, reset when the viewed note changes; all
    // sections start collapsed (design/Grove.dc.html lines 499-552).
    val collapsibleExpanded = remember(fileName, headline.lineIndex) { mutableStateMapOf<String, Boolean>() }
    var boxCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var linkMenuState by remember { mutableStateOf<Pair<String, IntOffset>?>(null) }
    val openLink = onOpenLink
    val onLinkLongPress: (String, Offset, LayoutCoordinates) -> Unit = remember {
        { target, textLocalPos, textCoords ->
            // Convert text-local position to outer-Box-local position
            boxCoords?.let {
                val boxLocalPos = it.localPositionOf(textCoords, textLocalPos)
                linkMenuState = target to IntOffset(boxLocalPos.x.toInt(), boxLocalPos.y.toInt())
            }
        }
    }

    // O(document) traversals, computed once per document instead of per
    // recomposition. Body lines are resolved per-row inside the LazyColumn
    // items below, so only on-screen headings pay that cost.
    //
    // This heading's OWN tags, not doc.inheritedTags(headline): every other
    // field in this same header row (keyword, priority, title) is this
    // heading's own, and the metadata sheet opened from this row edits (and
    // shows) headline.tags only. Rendering inherited tags here made a
    // successful, correctly-persisted tap-to-remove look like a no-op
    // whenever the removed tag was also present via an ancestor heading or
    // #+FILETAGS: — the sheet's own row lost the chip, but this header kept
    // showing it via inheritance.
    val tags = remember(doc, headline) { headline.tags }
    // Minus the leading bare active-timestamp line: it renders as a chip below the
    // title instead (headline.dedicatedActiveTimestamps).
    val ownBody = remember(doc, headline) { doc.bodyWithoutDedicatedTimestamp(headline) }
    val ownBodyStart = remember(doc, headline) { doc.bodyStartWithoutDedicatedTimestamp(headline) }
    val subtree = remember(doc, headline) { doc.subtree(headline) }
    // O(1) favorite lookup per row instead of an O(favorites) `.any` scan per row per
    // recomposition; split by whether the favorite matches on customId or raw lineIndex
    // (see FavoriteNote.matches).
    val favoriteCustomIds = remember(favorites) { favorites.mapNotNull { it.customId }.toSet() }
    val favoriteLineIndices = remember(favorites) {
        favorites.filter { it.customId == null }.map { it.lineIndex }.toSet()
    }
    fun isFavorite(h: OrgHeadline): Boolean {
        return favoriteCustomIds.containsIdOf(h) || h.lineIndex in favoriteLineIndices
    }

    // A heading whose subtree is huge or very deep (e.g. a 2000-heading "note")
    // used to render every descendant heading + body eagerly in one scrolling
    // Column, which janked the open, the scroll and the back navigation. Such
    // notes now open with their inner headings folded, so only the note body +
    // a one-level section list mount; small notes still open fully expanded.
    // doc/subtree are already loaded by the time this composable is reached, so
    // the default collapse set is seeded directly in the initializer — the
    // first frame renders already collapsed instead of a fully expanded frame
    // that folds one frame later. The rememberSaveable slot still protects any
    // later user expand/collapse across recomposition.
    var collapsed by rememberSaveable(fileName, headline.lineIndex, stateSaver = IntSetSaver) {
        mutableStateOf(defaultReadCollapse(doc, subtree))
    }
    val visibleRows = remember(subtree, collapsed) { visibleReadRows(subtree, collapsed) }

    Box(
        Modifier.onGloballyPositioned { boxCoords = it }
    ) {
        // One SelectionContainer per section (the note's own body, then each
        // visible heading). Cross-section selection was given up so the subtree
        // could stop being one eager Column and virtualize: a drag-select now
        // stays within a section.
        LazyColumn(
            state = listState,
            modifier = modifier.testTag("read_note_scroll"),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 48.dp),
        ) {
            item(key = "own") {
                SelectionContainer {
                    Column(Modifier.onGloballyPositioned { lineReveal.itemCoords = it }) {
                        // An RTL title mirrors the tags, keyword and title rows, like a child heading.
                        val titleRtl = remember(headline.title) { orgInlineStartsRtl(headline.title) }
                        CompositionLocalProvider(LocalLayoutDirection provides if (titleRtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                        // Tag chips, wrapping between pills when they outgrow the row (#91).
                        if (tags.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                verticalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                tags.forEach { tag ->
                                    Pill(tag, fg = c.accent, bg = c.accentSoft, outline = true)
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                        }

                        // Title
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            headline.keyword?.let { kw ->
                                val (fg, bg) = if (doc.keywords.isDone(kw)) c.green to c.greenSoft
                                else c.amber to c.amberSoft
                                Pill(kw, fg = fg, bg = bg)
                                Spacer(Modifier.width(8.dp))
                            }
                            headline.priority?.let { p ->
                                Text(
                                    "[#$p]",
                                    fontFamily = PlexMono, fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp, color = c.priorityColor(p),
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                        }
                        Row(verticalAlignment = Alignment.Top) {
                            OrgText(
                                headline.title, onOpenLink = openLink, onLinkLongPress = onLinkLongPress,
                                onDoubleTapAt = { onEditAt(null) },
                                style = TextStyle(
                                    fontFamily = PlexSerif, fontWeight = FontWeight.SemiBold,
                                    fontSize = 25.sp, color = c.ink, lineHeight = 1.3.em,
                                ),
                                modifier = Modifier.weight(1f).testTag("read_note_title"),
                            )
                            if (remember(headline, favoriteCustomIds, favoriteLineIndices) { isFavorite(headline) }) {
                                Spacer(Modifier.width(8.dp))
                                FavoriteStar(modifier = Modifier.padding(top = 6.dp), size = 24.dp)
                            }
                        }
                        }

                        // Planning line (SCHEDULED/DEADLINE/CLOSED) is immediately after the
                        // heading in the raw org file, before any drawers, so it
                        // renders first here too, matching edit mode's line order.
                        // Both chips share a row and wrap to a second line only if
                        // they don't fit side by side.
                        // The clock chip (always shown, so this row always is): the
                        // heading's own running clock ticks each second in its leaf;
                        // idle, it shows the mode-line total, refreshed each minute
                        // while a clock runs further down the subtree. One summary
                        // per parse, shared by every heading on screen.
                        val ownClockStart = remember(doc, headline) { doc.runningClock(headline)?.start }
                        val subtreeRunning = remember(doc, headline) { doc.clockSummary.isRunningInSubtree(headline) }
                        val closedClockMinutes = remember(doc, headline, ownClockStart) {
                            if (ownClockStart == null) 0
                            else doc.clockSummary.modeLineClosedMinutes(headline, java.time.LocalDateTime.now())
                        }
                        val loggedClockMinutes = remember(doc, headline, ownClockStart, subtreeRunning) {
                            if (ownClockStart != null || subtreeRunning) 0
                            else doc.clockSummary.modeLineMinutes(headline, java.time.LocalDateTime.now())
                        }
                        val liveLoggedMinutes: ((java.time.LocalDateTime) -> Int)? = remember(doc, headline, ownClockStart, subtreeRunning) {
                            if (ownClockStart == null && subtreeRunning) {
                                { now -> doc.clockSummary.modeLineMinutes(headline, now) }
                            } else {
                                null
                            }
                        }
                        run {
                            Spacer(Modifier.height(6.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                headline.planning.scheduled?.let {
                                    PlanningChip(
                                        remember(it) { it.formatHuman() },
                                        icon = Icons.Outlined.CalendarMonth,
                                        fg = c.blue,
                                        bg = c.blueSoft,
                                        flash = scheduledFlash.color,
                                    )
                                }
                                headline.planning.deadline?.let {
                                    PlanningChip(
                                        remember(it) { it.formatHuman() },
                                        icon = Icons.Filled.Flag,
                                        fg = c.red,
                                        bg = c.redSoft,
                                        flash = deadlineFlash.color,
                                    )
                                }
                                // Bare active timestamps (events): a filled dot in the
                                // violet event colour. Only the dedicated line after the
                                // heading — inline `<…>` stamps stay in the body text.
                                headline.dedicatedActiveTimestamps.forEach {
                                    PlanningChip(
                                        remember(it) { it.formatHuman() },
                                        icon = Icons.Filled.Circle,
                                        fg = c.violet,
                                        bg = c.violetSoft,
                                        iconSize = 8.dp,
                                    )
                                }
                                // CLOSED: muted, since it's history rather than an upcoming date.
                                headline.planning.closed?.let {
                                    PlanningChip(remember(it) { it.formatHuman() }, icon = Icons.Filled.Check, fg = c.ink3, bg = c.surface2)
                                }
                                ReadClockChip(
                                    runningStart = ownClockStart,
                                    closedMinutes = closedClockMinutes,
                                    loggedMinutes = loggedClockMinutes,
                                    onClockIn = onClockIn,
                                    onClockOut = onClockOut,
                                    onCancel = onCancelClock,
                                    modifier = Modifier.align(Alignment.CenterVertically),
                                    liveLoggedMinutes = liveLoggedMinutes,
                                )
                            }
                        }

                        // Note's own :PROPERTIES: and :LOGBOOK: drawers (CREATED lives
                        // in :PROPERTIES:, shown there only, not as a separate line).
                        if (showPropertyDrawers && (headline.properties.isNotEmpty() || headline.logbook.isNotEmpty())) {
                            Spacer(Modifier.height(10.dp))
                            val ownRef = NoteRef(fileName, headline.lineIndex, headline.customId)
                            if (headline.properties.isNotEmpty()) {
                                CollapsibleKvSection(
                                    label = ":PROPERTIES:",
                                    entries = headline.properties.map { (k, v) -> ":$k:" to v },
                                    expanded = collapsibleExpanded["own"] == true,
                                    onToggle = {
                                        collapsibleExpanded["own"] = collapsibleExpanded["own"] != true
                                    },
                                    onDoubleTap = { onOpenDrawer("headingProps", ownRef) },
                                )
                            }
                            if (headline.logbook.isNotEmpty()) {
                                if (headline.properties.isNotEmpty()) Spacer(Modifier.height(6.dp))
                                CollapsibleLogSection(
                                    label = ":LOGBOOK:",
                                    lines = headline.logbook,
                                    expanded = collapsibleExpanded["own-logbook"] == true,
                                    onToggle = {
                                        collapsibleExpanded["own-logbook"] = collapsibleExpanded["own-logbook"] != true
                                    },
                                    onDoubleTap = { onOpenDrawer("headingLog", ownRef) },
                                )
                            }
                            Spacer(Modifier.height(20.dp))
                        }
                        Spacer(Modifier.height(16.dp))

                        // Own body
                        BodyBlocks(ownBody, ownBodyStart, onToggleCheckbox, openLink, onLinkLongPress, { onEditAt(null) }, onOpenBlock, reveal = lineReveal)
                    }
                }
            }

            // Subtree, one item per visible heading, sized by relative depth.
            // Headings nested under a folded ancestor aren't in `visibleRows`
            // at all, so they never compose.
            items(visibleRows, key = { it.lineIndex }) { child ->
                val childCollapsed = child.lineIndex in collapsed
                ReadHeadingRow(
                    doc = doc,
                    child = child,
                    fileName = fileName,
                    relLevel = (child.level - headline.level).coerceAtLeast(1),
                    isCollapsed = childCollapsed,
                    isFavorite = remember(child, favoriteCustomIds, favoriteLineIndices) { isFavorite(child) },
                    onToggleFold = {
                        collapsed = if (childCollapsed) collapsed - child.lineIndex
                        else collapsed + child.lineIndex
                    },
                    collapsibleExpanded = collapsibleExpanded,
                    showPropertyDrawers = showPropertyDrawers,
                    onOpenDrawer = onOpenDrawer,
                    onEditAt = onEditAt,
                    onToggleCheckbox = onToggleCheckbox,
                    onOpenLink = openLink,
                    onLinkLongPress = onLinkLongPress,
                    onOpenBlock = onOpenBlock,
                )
            }

            item(key = "bottom-spacer") { Spacer(Modifier.height(40.dp)) }
        }

        // Zero-size anchor Box at the press location; DropdownMenu anchors to it
        val (target, anchorOffset) = linkMenuState ?: (null to IntOffset.Zero)
        if (target != null && anchorOffset != IntOffset.Zero) {
            Box(
                Modifier.offset { anchorOffset }
            ) {
                GroveDropdownMenu(
                    expanded = true,
                    onDismissRequest = { linkMenuState = null },
                ) {
                    LinkActionMenuItems(target, onDismiss = { linkMenuState = null })
                }
            }
        }
    }
}

/**
 * One heading inside a Read-mode scroll: disclosure caret (foldable headings only),
 * keyword pill, priority, title sized by [relLevel], "… N" child count when folded,
 * ★, its own drawers, then its body (unmounted while folded). Shared by note Read
 * mode ([NoteContent], where [relLevel] is the depth below the enclosing note) and
 * the whole-file view (`ReadFileScreen`, which passes the heading's absolute level).
 * Each row is its own [SelectionContainer], so a drag-select stays within a heading.
 */
@Composable
internal fun ReadHeadingRow(
    doc: OrgDocument,
    child: OrgHeadline,
    fileName: String,
    relLevel: Int,
    isCollapsed: Boolean,
    isFavorite: Boolean,
    onToggleFold: () -> Unit,
    /** Expanded state of this row's `:PROPERTIES:` / `:LOGBOOK:` sections, keyed per heading. */
    collapsibleExpanded: SnapshotStateMap<String, Boolean>,
    showPropertyDrawers: Boolean,
    onOpenDrawer: (kind: String, ref: NoteRef) -> Unit,
    onEditAt: (Int?) -> Unit,
    onToggleCheckbox: (line: Int, longPress: Boolean) -> Unit,
    onOpenLink: (String) -> Unit,
    onLinkLongPress: (String, Offset, LayoutCoordinates) -> Unit,
    onOpenBlock: (Int) -> Unit,
) {
    val c = MaterialTheme.grove
    val body = remember(doc, child) { doc.bodyOf(child) }
    val foldable = remember(doc, child) { doc.hasDescendants(child) }
    val titleRtl = remember(child.title) { orgInlineStartsRtl(child.title) }
    Column {
        Spacer(Modifier.height(20.dp))
        SelectionContainer {
            Column {
                // An RTL title mirrors the whole row, so the caret, keyword and
                // priority sit beside the title's first word on the right.
                CompositionLocalProvider(LocalLayoutDirection provides if (titleRtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                // Top-aligned so the keyword pill stays on the first line
                // when the title wraps.
                Row(verticalAlignment = Alignment.Top) {
                    // Disclosure control: a tap folds/unfolds this
                    // heading's subtree. Drawn like the outline's caret.
                    // Only foldable headings reserve the space, so leaf
                    // headings stay flush with the body like before.
                    if (foldable) {
                        Box(
                            Modifier
                                .size(22.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(onClick = onToggleFold),
                            contentAlignment = Alignment.Center,
                        ) {
                            Canvas(Modifier.size(9.dp)) {
                                val path = if (isCollapsed) {
                                    // Collapsed points toward the text: right, or left in an RTL row.
                                    val back = if (layoutDirection == LayoutDirection.Rtl) size.width else 0f
                                    Path().apply {
                                        moveTo(back, 0f); lineTo(back, size.height)
                                        lineTo(size.width - back, size.height / 2f); close()
                                    }
                                } else {
                                    Path().apply {
                                        moveTo(0f, 0f); lineTo(size.width, 0f)
                                        lineTo(size.width / 2f, size.height); close()
                                    }
                                }
                                drawPath(path, color = c.ink3)
                            }
                        }
                        Spacer(Modifier.width(6.dp))
                    }
                    child.keyword?.let { kw ->
                        val (fg, bg) = if (doc.keywords.isDone(kw)) c.green to c.greenSoft
                        else c.amber to c.amberSoft
                        Pill(kw, fg = fg, bg = bg)
                        Spacer(Modifier.width(8.dp))
                    }
                    child.priority?.let { p ->
                        Text(
                            "[#$p]",
                            fontFamily = PlexMono, fontWeight = FontWeight.Bold,
                            fontSize = 12.sp, color = c.priorityColor(p),
                            modifier = Modifier.padding(top = 2.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    OrgText(
                        child.title, onOpenLink = onOpenLink, onLinkLongPress = onLinkLongPress,
                        onDoubleTapAt = { onEditAt(child.lineIndex) },
                        style = TextStyle(
                            fontFamily = PlexSerif, fontWeight = FontWeight.SemiBold,
                            fontSize = when (relLevel) {
                                1 -> 19.sp
                                2 -> 17.sp
                                else -> 16.sp
                            },
                            color = c.ink,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    if (isCollapsed && foldable) {
                        Spacer(Modifier.width(6.dp))
                        val directChildCount = remember(doc, child) { doc.directChildren(child).size }
                        Text(
                            "… $directChildCount",
                            fontFamily = PlexMono, fontSize = 12.sp, color = c.ink3,
                            modifier = Modifier.padding(top = 3.dp),
                        )
                    }
                    if (remember(doc, child) { doc.runningClock(child) != null }) {
                        Spacer(Modifier.width(8.dp))
                        val clockedIn = stringResource(R.string.clock_clocked_in)
                        RunningClockMark(
                            15.dp, c.green,
                            modifier = Modifier.padding(top = 2.dp),
                            contentDescription = clockedIn,
                        )
                    }
                    if (isFavorite) {
                        Spacer(Modifier.width(8.dp))
                        FavoriteStar(modifier = Modifier.padding(top = 2.dp))
                    }
                }
                }
                if (showPropertyDrawers && (child.properties.isNotEmpty() || child.logbook.isNotEmpty())) {
                    Spacer(Modifier.height(10.dp))
                    val childRef = NoteRef(fileName, child.lineIndex, child.customId)
                    if (child.properties.isNotEmpty()) {
                        CollapsibleKvSection(
                            label = ":PROPERTIES:",
                            entries = child.properties.map { (k, v) -> ":$k:" to v },
                            expanded = collapsibleExpanded["child:${child.lineIndex}"] == true,
                            onToggle = {
                                val key = "child:${child.lineIndex}"
                                collapsibleExpanded[key] = collapsibleExpanded[key] != true
                            },
                            onDoubleTap = { onOpenDrawer("headingProps", childRef) },
                        )
                    }
                    if (child.logbook.isNotEmpty()) {
                        if (child.properties.isNotEmpty()) Spacer(Modifier.height(6.dp))
                        CollapsibleLogSection(
                            label = ":LOGBOOK:",
                            lines = child.logbook,
                            expanded = collapsibleExpanded["child-logbook:${child.lineIndex}"] == true,
                            onToggle = {
                                val key = "child-logbook:${child.lineIndex}"
                                collapsibleExpanded[key] = collapsibleExpanded[key] != true
                            },
                            onDoubleTap = { onOpenDrawer("headingLog", childRef) },
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                } else {
                    Spacer(Modifier.height(8.dp))
                }
                // A folded heading shows only its title + "… N"; its
                // body and descendants stay unmounted.
                if (!isCollapsed) {
                    BodyBlocks(body, child.bodyStart, onToggleCheckbox, onOpenLink, onLinkLongPress, { onEditAt(child.lineIndex) }, onOpenBlock)
                }
            }
        }
    }
}

/**
 * A note whose subtree has more than this many headings opens with its inner
 * headings folded, so only the note body + a one-level section list mount.
 * Below it, the read view opens fully expanded (no behavior change).
 */
internal const val LARGE_SUBTREE_THRESHOLD = 60

/**
 * Line indices to fold when the note first opens: for a large subtree, every
 * descendant heading that itself has descendants, so the reader lands on the
 * note body + a one-level section list. Empty for a small subtree (opens fully
 * expanded, unchanged behavior).
 */
internal fun defaultReadCollapse(doc: OrgDocument, subtree: List<OrgHeadline>): Set<Int> =
    if (subtree.size > LARGE_SUBTREE_THRESHOLD) {
        subtree.asSequence().filter { doc.hasDescendants(it) }.map { it.lineIndex }.toSet()
    } else {
        emptySet()
    }

/**
 * The subset of [subtree] to actually render: every heading except those nested
 * under a folded ancestor. Same document-order walk as the outline's
 * `visibleHeadlines`.
 */
internal fun visibleReadRows(subtree: List<OrgHeadline>, collapsed: Set<Int>): List<OrgHeadline> {
    val result = ArrayList<OrgHeadline>(subtree.size)
    var hideDeeperThan: Int? = null
    for (h in subtree) {
        val hide = hideDeeperThan
        if (hide != null) {
            if (h.level > hide) continue
            hideDeeperThan = null
        }
        result.add(h)
        if (h.lineIndex in collapsed) hideDeeperThan = h.level
    }
    return result
}

/** Text that renders org inline markup and hands link taps/long-presses to [onOpenLink]/[onLinkLongPress]. */
@Composable
internal fun OrgText(
    text: String,
    onOpenLink: (String) -> Unit,
    onLinkLongPress: (String, Offset, LayoutCoordinates) -> Unit,
    modifier: Modifier = Modifier,
    style: TextStyle = TextStyle.Default,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    /** Double-tap anywhere in this run switches to edit mode. Word-selection
     * via long-press, and link taps, are unaffected (see [doubleTapToEdit]). */
    onDoubleTapAt: (() -> Unit)? = null,
    /** Draw local-file links as 1d attachment chips when [LocalAttachmentRender] is provided (note bodies). */
    attachmentChips: Boolean = false,
    /** See [annotateOrgInline]. */
    monoSize: TextUnit = 13.5.sp,
    codeBackground: Color = MaterialTheme.grove.surface2,
) {
    val c = MaterialTheme.grove
    val render = if (attachmentChips) LocalAttachmentRender.current else null
    val chips = remember(text, render != null) { if (render != null) chipLinksIn(text) else emptyList() }
    val chipRun = if (render != null && chips.isNotEmpty()) rememberChipRun(chips, render) else null
    val annotated = remember(text, c, onOpenLink, chips, monoSize, codeBackground) {
        annotateOrgInline(
            text, c, onOpenLink,
            inlineIds = chips.associate { it.range to it.id },
            monoSize = monoSize,
            codeBackground = codeBackground,
        )
    }
    val links = remember(text, chips) {
        val plain = orgInlineLinks(text)
        if (chips.isEmpty()) {
            plain
        } else {
            // orgInlineLinks and chipLinksIn walk the same tokens in order, so the
            // nth chip is the nth link whose target it shares; placeholders are
            // numbered in text order.
            val chipTargets = ArrayDeque(chips.map { it.rawTarget })
            var placeholder = 0
            plain.map { link ->
                if (chipTargets.firstOrNull() == link.target) {
                    chipTargets.removeFirst()
                    link.copy(placeholder = placeholder++)
                } else {
                    link
                }
            }
        }
    }
    // A missing chip's tap toasts instead of opening.
    val chipRes = LocalResources.current
    val onTapLink: (String) -> Unit = remember(onOpenLink, chips, chipRun?.missing, render, chipRes) {
        { target ->
            val chip = chips.firstOrNull { it.rawTarget == target }
            if (chip != null && render != null && chipRun?.missing?.get(chip.id) == true) {
                render.toast(fileNotFoundMessage(chipRes, chip.link.fileName))
            } else {
                onOpenLink(target)
            }
        }
    }
    // Compose's unspecified direction is the layout direction (LTR), not the
    // content's; Content picks each line's direction from its first strong
    // character, so a Persian line reads right-to-left and aligns right.
    val directedStyle = remember(style) {
        if (style.textDirection == TextDirection.Unspecified) style.copy(textDirection = TextDirection.Content) else style
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var textCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    // Wrapper to pass text's coordinates to the long-press handler
    val wrappedOnLongPress: (String, Offset) -> Unit = { target, textLocalPos ->
        textCoords?.let { onLinkLongPress(target, textLocalPos, it) }
    }

    Text(
        annotated,
        style = directedStyle,
        maxLines = maxLines,
        overflow = overflow,
        inlineContent = chipRun?.inlineContent ?: emptyMap(),
        onTextLayout = { layout = it },
        modifier = modifier
            // Only the long-press menu reads textCoords, and only when there's a link to act
            // on; skip the per-run positioned callback otherwise (it fires every visible run
            // every LazyColumn scroll frame).
            .then(if (links.isNotEmpty()) Modifier.onGloballyPositioned { textCoords = it } else Modifier)
            .doubleTapToEdit(
                layoutResult = { layout },
                links = links,
                enabled = onDoubleTapAt != null,
                onDoubleTap = { onDoubleTapAt?.invoke() },
            )
            .linkPressHandler(
                links = links,
                layoutResult = { layout },
                onTap = onTapLink,
                onLongPress = wrappedOnLongPress,
            ),
    )
}

/** Copy link / Share link: the actions offered when long-pressing a link in read mode. */
@Composable
internal fun LinkActionMenuItems(target: String, onDismiss: () -> Unit) {
    val c = MaterialTheme.grove
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    DropdownMenuItem(
        text = { Text(stringResource(R.string.read_copy_link), fontFamily = PlexSans, fontSize = 14.sp, color = c.ink) },
        onClick = {
            scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("link", target))) }
            onDismiss()
        },
    )
    DropdownMenuItem(
        text = { Text(stringResource(R.string.read_share_link), fontFamily = PlexSans, fontSize = 14.sp, color = c.ink) },
        onClick = {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, target)
            }
            context.startActivity(Intent.createChooser(intent, null))
            onDismiss()
        },
    )
}

/**
 * A planning date shown as a soft-tinted chip (SCHEDULED blue calendar,
 * DEADLINE red flag, CLOSED muted ink3 check). [text] is the human form (`OrgTimestamp.formatHuman`),
 * not the raw org stamp: Read mode is prose, Edit mode is where the literal
 * `<2026-07-30 Thu>` belongs. [flash] is painted over [bg] (transparent at
 * rest; see [rememberTapFlash]) to point out a date that just moved.
 */
@Composable
private fun PlanningChip(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    fg: Color,
    bg: Color,
    iconSize: Dp = 13.dp,
    flash: Color = Color.Transparent,
) {
    Row(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .background(flash)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(iconSize))
        Text(text, fontFamily = PlexMono, fontSize = 12.5.sp, color = fg)
    }
}

/**
 * Per-item ordinal (1-based) for a [OrgBlock.ListBlock]'s ordered items, so a
 * numbered sub-list nested under a bullet restarts at 1 instead of counting
 * through the whole flat [items] list. Counting resets whenever a shallower
 * item is seen (closing the sub-list) or a bullet appears at the same indent
 * (breaking the numbered run); unordered items get 0 (unused by the caller).
 */
private fun orderedListOrdinals(items: List<OrgBlock.ListItem>): IntArray {
    val ordinals = IntArray(items.size)
    val counts = mutableMapOf<Int, Int>()
    for ((idx, item) in items.withIndex()) {
        counts.keys.filter { it > item.indent }.forEach { counts.remove(it) }
        if (item.ordered) {
            val next = (counts[item.indent] ?: 0) + 1
            counts[item.indent] = next
            ordinals[idx] = next
        } else {
            counts.remove(item.indent)
        }
    }
    return ordinals
}

/**
 * Index of each `#+ATTR_*`-only keyword run that sits directly above (no blank
 * line) a paragraph opening with an image link, mapped to its `#+ATTR_ORG`
 * width (null when it has none). Those runs belong to the image.
 */
internal fun imageAttrRuns(blocks: List<OrgBlock>): Map<Int, Int?> {
    val out = mutableMapOf<Int, Int?>()
    for (i in 0 until blocks.size - 1) {
        val run = blocks[i] as? OrgBlock.Block ?: continue
        val para = blocks[i + 1] as? OrgBlock.Paragraph ?: continue
        if (!run.keywordRun || !isAttrOnlyRun(run.contentLines)) continue
        if (para.startLine != run.startLine + run.contentLines.size) continue
        if (splitParagraphAtImages(para.lines).firstOrNull() !is ParagraphSegment.Image) continue
        out[i] = attrOrgWidth(run.contentLines)
    }
    return out
}

@Composable
internal fun BodyBlocks(
    bodyLines: List<String>,
    /** Absolute doc line of `bodyLines[0]`, to resolve a [OrgBlock.ListItem]'s body-relative `line`. */
    lineOffset: Int,
    /** Toggle a checklist box: `longPress` false = tap (done), true = long-press (in-progress). */
    onToggleCheckbox: (line: Int, longPress: Boolean) -> Unit,
    openTarget: (String) -> Unit,
    onLinkLongPress: (String, Offset, LayoutCoordinates) -> Unit,
    onEditAt: () -> Unit,
    /** Double-tap on a `#+BEGIN_x` block body; arg is the absolute doc line of its first line. */
    onOpenBlock: (Int) -> Unit = {},
    /** Optional reveal state to scroll to and briefly highlight one body line. */
    reveal: BodyLineRevealState? = null,
) {
    val c = MaterialTheme.grove
    val haptics = LocalHapticFeedback.current
    // Hoisted so paragraph/list-item text doesn't allocate a fresh TextStyle per row per
    // recomposition.
    val paragraphStyle = remember(c) { TextStyle(fontFamily = PlexSerif, fontSize = 16.sp, lineHeight = 1.65.em, color = c.ink) }
    val listItemStyleActive = remember(c) {
        TextStyle(
            fontFamily = PlexSerif, fontSize = 16.sp,
            lineHeight = 1.55.em, color = c.ink,
            lineHeightStyle = LineHeightStyle(
                alignment = LineHeightStyle.Alignment.Center,
                trim = LineHeightStyle.Trim.None,
            ),
        )
    }
    val listItemStyleDone = remember(c) {
        TextStyle(
            fontFamily = PlexSerif, fontSize = 16.sp,
            lineHeight = 1.55.em, color = c.ink3,
            lineHeightStyle = LineHeightStyle(
                alignment = LineHeightStyle.Alignment.Center,
                trim = LineHeightStyle.Trim.None,
            ),
        )
    }
    val blocks = remember(bodyLines) { BlockParser.parse(bodyLines) }
    // Per-block expand state, keyed by the block's body-relative start line.
    // `#+BEGIN` blocks open expanded (unlike the collapsed-by-default metadata
    // drawers): their content is note content. A standalone keyword run is
    // metadata, so it opens collapsed.
    val blockExpanded = remember(bodyLines) { mutableStateMapOf<Int, Boolean>() }

    val attachments = LocalAttachmentRender.current
    // With attachments on, an `#+ATTR_*`-only keyword run directly above a
    // paragraph that opens with an image is that image's metadata: it gives the
    // image its `:width` and isn't drawn (tech design 7.1).
    val imageAttrs = remember(blocks, attachments != null) {
        if (attachments == null) emptyMap() else imageAttrRuns(blocks)
    }

    blocks.forEachIndexed { blockIdx, block ->
        if (blockIdx in imageAttrs.keys) return@forEachIndexed
        when (block) {
            is OrgBlock.Paragraph -> {
                val segments = remember(block, attachments != null, imageAttrs) {
                    if (attachments == null || block.lines.none(::hasImageLink)) {
                        null
                    } else {
                        splitParagraphAtImages(block.lines, imageAttrs.entries.firstOrNull { it.key == blockIdx - 1 }?.value)
                    }
                }
                if (segments == null || attachments == null) {
                    // Each source line in the paragraph keeps its own visual line
                    // (join with "\n", not " "): a single newline in edit mode is a
                    // line break in read mode too. A blank line already separates
                    // paragraphs upstream in BlockParser. Full width so each line can
                    // align to its own direction: text direction is picked per line
                    // from its first strong character, so an RTL line sits on the right.
                    val paraRange = block.startLine until (block.startLine + block.lines.size)
                    if (reveal != null && reveal.wantsIn(paraRange)) {
                        val relIdx = reveal.targetLine!! - block.startLine
                        Column(Modifier.fillMaxWidth()) {
                            if (relIdx > 0) {
                                OrgText(
                                    block.lines.subList(0, relIdx).joinToString("\n") { it.trim() },
                                    onOpenLink = openTarget, onLinkLongPress = onLinkLongPress,
                                    onDoubleTapAt = onEditAt,
                                    style = paragraphStyle,
                                    modifier = Modifier.fillMaxWidth(),
                                    attachmentChips = true,
                                )
                            }
                            OrgText(
                                block.lines[relIdx].trim(),
                                onOpenLink = openTarget, onLinkLongPress = onLinkLongPress,
                                onDoubleTapAt = onEditAt,
                                style = paragraphStyle,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .bodyLineRevealAnchor(reveal, isTarget = true),
                                attachmentChips = true,
                            )
                            if (relIdx < block.lines.lastIndex) {
                                OrgText(
                                    block.lines.subList(relIdx + 1, block.lines.size).joinToString("\n") { it.trim() },
                                    onOpenLink = openTarget, onLinkLongPress = onLinkLongPress,
                                    onDoubleTapAt = onEditAt,
                                    style = paragraphStyle,
                                    modifier = Modifier.fillMaxWidth(),
                                    attachmentChips = true,
                                )
                            }
                        }
                    } else {
                        OrgText(
                            block.lines.joinToString("\n") { it.trim() },
                            onOpenLink = openTarget, onLinkLongPress = onLinkLongPress,
                            onDoubleTapAt = onEditAt,
                            style = paragraphStyle,
                            modifier = Modifier.fillMaxWidth(),
                            attachmentChips = true,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                } else {
                    segments.forEach { seg ->
                        when (seg) {
                            is ParagraphSegment.Text -> {
                                val relTarget = reveal?.targetLine?.let { it - block.startLine }
                                val matchPositions = if (relTarget != null && seg.lineIndices.isNotEmpty()) {
                                    seg.lineIndices.indices.filter { seg.lineIndices[it] == relTarget }
                                } else {
                                    emptyList()
                                }
                                if (reveal != null && matchPositions.isNotEmpty()) {
                                    val firstMatch = matchPositions.first()
                                    val lastMatch = matchPositions.last()
                                    Column(Modifier.fillMaxWidth()) {
                                        if (firstMatch > 0) {
                                            OrgText(
                                                seg.lines.subList(0, firstMatch).joinToString("\n"),
                                                onOpenLink = openTarget, onLinkLongPress = onLinkLongPress,
                                                onDoubleTapAt = onEditAt,
                                                style = paragraphStyle,
                                                modifier = Modifier.fillMaxWidth(),
                                                attachmentChips = true,
                                            )
                                        }
                                        OrgText(
                                            seg.lines.subList(firstMatch, lastMatch + 1).joinToString("\n"),
                                            onOpenLink = openTarget, onLinkLongPress = onLinkLongPress,
                                            onDoubleTapAt = onEditAt,
                                            style = paragraphStyle,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .bodyLineRevealAnchor(reveal, isTarget = true),
                                            attachmentChips = true,
                                        )
                                        if (lastMatch < seg.lines.lastIndex) {
                                            OrgText(
                                                seg.lines.subList(lastMatch + 1, seg.lines.size).joinToString("\n"),
                                                onOpenLink = openTarget, onLinkLongPress = onLinkLongPress,
                                                onDoubleTapAt = onEditAt,
                                                style = paragraphStyle,
                                                modifier = Modifier.fillMaxWidth(),
                                                attachmentChips = true,
                                            )
                                        }
                                    }
                                } else {
                                    OrgText(
                                        seg.lines.joinToString("\n"),
                                        onOpenLink = openTarget, onLinkLongPress = onLinkLongPress,
                                        onDoubleTapAt = onEditAt,
                                        style = paragraphStyle,
                                        modifier = Modifier.fillMaxWidth(),
                                        attachmentChips = true,
                                    )
                                }
                                Spacer(Modifier.height(12.dp))
                            }
                            is ParagraphSegment.Image -> {
                                val isTargetImage = reveal?.wants(block.startLine + seg.line) == true
                                Box(Modifier.bodyLineRevealAnchor(reveal, isTarget = isTargetImage)) {
                                    AttachmentImage(
                                        link = seg.link,
                                        rawTarget = seg.rawTarget,
                                        docLine = lineOffset + block.startLine + seg.line,
                                        widthAttr = seg.widthAttr,
                                        render = attachments,
                                        onDoubleTap = onEditAt,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            is OrgBlock.ListBlock -> {
                val ordinals = remember(block) { orderedListOrdinals(block.items) }
                Column {
                    block.items.forEachIndexed { i, item ->
                        val done = item.checkbox == 'X' || item.checkbox == 'x'
                        // An RTL item mirrors its row: marker and indent on the right.
                        val rtl = remember(item.text) { orgInlineStartsRtl(item.text) }
                        // A tap anywhere on a checklist row toggles it done; in-progress
                        // stays on the box, since long-pressing the text selects it.
                        val toggle by rememberUpdatedState(onToggleCheckbox)
                        val docLine = lineOffset + item.line
                        val rowToggle = if (item.checkbox != null) {
                            Modifier.rowTap(remember(docLine) { { toggle(docLine, false) } })
                        } else {
                            Modifier
                        }
                        CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .then(rowToggle)
                                .padding(vertical = 2.dp)
                                .padding(start = (8 + item.indent * 20).dp)
                                .bodyLineRevealAnchor(reveal, isTarget = reveal?.wantsIn(item.line..item.endLine) == true),
                            verticalAlignment = Alignment.Top,
                        ) {
                            // Sized to the first line's box (16sp * 1.55 line-height
                            // below = 24.8sp ≈ 25dp) so the glyph centers against just
                            // that line, not the full (possibly multi-line) height of
                            // the item text. Requires the text's LineHeightStyle to be
                            // Center + Trim.None (set below) so the first line really is
                            // 24.8sp tall with the glyph centered in it — otherwise the
                            // default trim collapses the first line and the marker sits
                            // low. Bullets/checkboxes are drawn on a Canvas rather than
                            // as Unicode glyphs: PlexSerif has no •/☐/☑/◧ glyphs, so
                            // those fall back to a different font whose vertical metrics
                            // don't match PlexSerif's, throwing off the centering above.
                            Box(
                                Modifier.width(20.dp).height(25.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                val markColor = if (done) c.ink3 else c.ink2
                                when {
                                    item.checkbox != null -> {
                                        Canvas(
                                            Modifier
                                                .size(18.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                // Tap toggles done; long-press toggles in-progress.
                                                // Own haptic on long-press (hence hapticFeedbackEnabled
                                                // = false), so the buzz lands whatever combinedClickable's
                                                // default does in a future version.
                                                .combinedClickable(
                                                    hapticFeedbackEnabled = false,
                                                    onClick = { onToggleCheckbox(lineOffset + item.line, false) },
                                                    onLongClick = {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        onToggleCheckbox(lineOffset + item.line, true)
                                                    },
                                                )
                                                .padding(1.dp),
                                        ) {
                                            val stroke = 1.5.dp.toPx()
                                            val corner = CornerRadius(3.dp.toPx())
                                            when (item.checkbox) {
                                                'X', 'x' -> {
                                                    drawRoundRect(color = markColor, cornerRadius = corner)
                                                    val check = Path().apply {
                                                        moveTo(size.width * 0.22f, size.height * 0.52f)
                                                        lineTo(size.width * 0.42f, size.height * 0.72f)
                                                        lineTo(size.width * 0.78f, size.height * 0.28f)
                                                    }
                                                    drawPath(
                                                        check,
                                                        color = c.bg,
                                                        style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
                                                    )
                                                }
                                                '-' -> {
                                                    drawRoundRect(color = markColor, cornerRadius = corner, style = Stroke(width = stroke))
                                                    drawLine(
                                                        color = markColor,
                                                        start = Offset(size.width * 0.25f, size.height / 2f),
                                                        end = Offset(size.width * 0.75f, size.height / 2f),
                                                        strokeWidth = stroke,
                                                        cap = StrokeCap.Round,
                                                    )
                                                }
                                                else -> {
                                                    drawRoundRect(color = markColor, cornerRadius = corner, style = Stroke(width = stroke))
                                                }
                                            }
                                        }
                                    }
                                    item.ordered -> {
                                        Text("${ordinals[i]}.", fontFamily = PlexSerif, fontSize = 16.sp, color = markColor)
                                    }
                                    else -> {
                                        Canvas(Modifier.size(6.dp)) { drawCircle(color = markColor) }
                                    }
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            OrgText(
                                item.text,
                                onOpenLink = openTarget, onLinkLongPress = onLinkLongPress,
                                onDoubleTapAt = onEditAt,
                                style = if (done) listItemStyleDone else listItemStyleActive,
                                modifier = Modifier.weight(1f),
                                attachmentChips = true,
                            )
                        }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }

            is OrgBlock.Block -> {
                // `#+BEGIN` blocks open expanded (their content is note content);
                // a standalone keyword run opens collapsed, like a metadata drawer.
                // Auto-expand a collapsed block when the search-revealed line is inside it.
                val blockHasTarget = reveal?.targetLine?.let { blockContainsBodyLine(block, it) } == true
                val expanded = blockExpanded[block.startLine] ?: (!block.keywordRun || blockHasTarget)
                val affIdx = reveal?.targetLine?.let { blockAffiliatedIndex(block, it) }
                val contentIdx = reveal?.targetLine?.let { blockContentIndex(block, it) }
                val wholeBlockTarget = blockHasTarget && affIdx == null && contentIdx == null
                CollapsibleBlockSection(
                    label = block.kind,
                    trailingLabel = block.language,
                    affiliated = block.affiliated,
                    contentLines = block.contentLines,
                    expanded = expanded,
                    onToggle = { blockExpanded[block.startLine] = !expanded },
                    modifier = Modifier.bodyLineRevealAnchor(reveal, isTarget = wholeBlockTarget),
                    onDoubleTap = { onOpenBlock(lineOffset + block.startLine) },
                    wordWrap = blockWordWraps(block.kind, block.keywordRun),
                    highlightAffiliatedIndex = affIdx,
                    highlightContentIndex = contentIdx,
                    highlightProgress = { if (reveal?.active == true) reveal.highlight.value else 0f },
                    onHighlightPositioned = if (affIdx != null || contentIdx != null) {
                        { reveal?.targetCoords = it }
                    } else {
                        null
                    },
                )
                Spacer(Modifier.height(12.dp))
            }

            is OrgBlock.Table -> {
                val tableSourceLine = reveal?.targetLine?.let {
                    (it - block.startLine).takeIf { rel -> rel in block.lines.indices }
                }
                OrgTableView(
                    block.lines,
                    onOpenLink = openTarget,
                    onLinkLongPress = onLinkLongPress,
                    onDoubleTap = onEditAt,
                    highlightSourceLine = tableSourceLine,
                    highlightProgress = { if (reveal?.active == true) reveal.highlight.value else 0f },
                    onHighlightPositioned = if (tableSourceLine != null) {
                        { reveal?.targetCoords = it }
                    } else {
                        null
                    },
                )
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}
