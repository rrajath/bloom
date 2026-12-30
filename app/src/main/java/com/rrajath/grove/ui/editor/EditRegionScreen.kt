package com.rrajath.grove.ui.editor

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rrajath.grove.R
import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.linkednotes.fileRoamExcluded
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.RoamNodeResult
import com.rrajath.grove.capture.formatLink
import com.rrajath.grove.org.INTRO_LINE_INDEX
import com.rrajath.grove.org.LineEditing
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.org.cursorAfterLineEdits
import com.rrajath.grove.settings.FontSizePreference
import com.rrajath.grove.ui.attach.AttachDirNoticeDialog
import com.rrajath.grove.ui.components.GroveUndoSnackbar
import com.rrajath.grove.ui.vault.OutlineSnack
import com.rrajath.grove.ui.components.ReadEditToggle
import com.rrajath.grove.ui.components.GroveTopBar
import com.rrajath.grove.ui.components.KeyboardHiddenLinkedReferencesBar
import com.rrajath.grove.ui.components.LinkedReferencesSheet
import com.rrajath.grove.ui.components.ScrollJumpButtons
import com.rrajath.grove.ui.components.rememberImeVisible
import com.rrajath.grove.ui.screens.IconGlyph
import com.rrajath.grove.ui.theme.ContentFontScale
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.util.asString
import com.rrajath.grove.ui.util.backArrowGlyph
import com.rrajath.grove.ui.vault.NoteRef
import com.rrajath.grove.ui.vault.compactFileLabel
import java.time.LocalTime
import kotlinx.coroutines.launch

/**
 * Raw org editor scoped to the file's preface: its leading `#+KEY:` lines. Opened by
 * double-tapping the outline's PREFACE section. Covers only that keyword run: the
 * property drawer above it and the intro below it have their own editors.
 */
@Composable
fun EditPrefaceScreen(
    fileName: String,
    onBack: () -> Unit,
    editModeFontSize: FontSizePreference = FontSizePreference.MEDIUM,
    capitalizeHeadings: Boolean = true,
    /** Settings § Notes: tint the logical line holding the caret. */
    highlightCurrentLine: Boolean = true,
    /** Settings § Notes: gutter of real file line numbers. */
    showLineNumbers: Boolean = false,
    viewModel: EditorViewModel = viewModel(factory = EditorViewModel.Factory),
) = EditRegionScreen(
    fileName, EditRegion.PREFACE, noteId = null, onBack = onBack,
    editModeFontSize = editModeFontSize, capitalizeHeadings = capitalizeHeadings,
    highlightCurrentLine = highlightCurrentLine, showLineNumbers = showLineNumbers, viewModel = viewModel,
)

/**
 * Raw org editor scoped to the file's intro: the heading-less content between the
 * preface and the first `*` heading. Opened by double-tapping that content in read
 * mode. Covers only the content itself, not the `#+KEY:` lines or the property
 * drawer above it.
 */
@Composable
fun EditIntroScreen(
    fileName: String,
    onBack: () -> Unit,
    editModeFontSize: FontSizePreference = FontSizePreference.MEDIUM,
    capitalizeHeadings: Boolean = true,
    /** Settings § Notes: tint the logical line holding the caret. */
    highlightCurrentLine: Boolean = true,
    /** Settings § Notes: gutter of real file line numbers. */
    showLineNumbers: Boolean = false,
    /** Settings § Linked Notes: link suggestions while typing (see [EditRegionScreen]). */
    roamSuggestionsEnabled: Boolean = false,
    viewModel: EditorViewModel = viewModel(factory = EditorViewModel.Factory),
) = EditRegionScreen(
    fileName, EditRegion.INTRO, noteId = null, onBack = onBack,
    editModeFontSize = editModeFontSize, capitalizeHeadings = capitalizeHeadings,
    highlightCurrentLine = highlightCurrentLine, showLineNumbers = showLineNumbers,
    roamSuggestionsEnabled = roamSuggestionsEnabled, viewModel = viewModel,
)

/**
 * Regions whose editor offers Roam link suggestions while typing: the whole file
 * and the Intro, both body text. The preface, drawers and blocks hold metadata.
 */
internal fun linkSuggestionsRegion(region: EditRegion): Boolean =
    region == EditRegion.WHOLE_FILE || region == EditRegion.INTRO

/**
 * The strings for one kind of region: its title bar label, the save-icon toasts and
 * the leave dialog's body. Whole sentences per kind, so translations can agree in
 * gender and number instead of slotting a noun into a shared sentence.
 */
private enum class RegionStrings(
    @StringRes val title: Int,
    @StringRes val lastSaved: Int,
    @StringRes val neverSaved: Int,
    @StringRes val unsaved: Int,
) {
    INTRO(R.string.editor_region_intro, R.string.editor_intro_last_saved, R.string.editor_intro_never_saved, R.string.editor_intro_unsaved),
    PREFACE(R.string.editor_region_preface, R.string.editor_preface_last_saved, R.string.editor_preface_never_saved, R.string.editor_preface_unsaved),
    PROPERTIES(R.string.editor_region_properties, R.string.editor_properties_last_saved, R.string.editor_properties_never_saved, R.string.editor_properties_unsaved),
    LOGBOOK(R.string.editor_region_logbook, R.string.editor_logbook_last_saved, R.string.editor_logbook_never_saved, R.string.editor_logbook_unsaved),
    BLOCK(R.string.editor_region_block, R.string.editor_block_last_saved, R.string.editor_block_never_saved, R.string.editor_block_unsaved),
    FILE(R.string.editor_region_file, R.string.editor_file_last_saved, R.string.editor_file_never_saved, R.string.editor_file_unsaved),
}

private fun regionStrings(region: EditRegion): RegionStrings = when (region) {
    EditRegion.INTRO -> RegionStrings.INTRO
    EditRegion.PREFACE -> RegionStrings.PREFACE
    EditRegion.FILE_PROPERTIES, EditRegion.HEADING_PROPERTIES -> RegionStrings.PROPERTIES
    EditRegion.HEADING_LOGBOOK -> RegionStrings.LOGBOOK
    EditRegion.BLOCK -> RegionStrings.BLOCK
    EditRegion.WHOLE_FILE -> RegionStrings.FILE
}

/** A block's title bar label, read from its buffer (see [blockTitleFromBuffer]). */
private sealed interface BlockTitle {
    /** The org block kind or keyword name, title-cased ("Quote", "Src", "Caption"). Org syntax, not translated. */
    data class Named(val name: String) : BlockTitle
    data object Keywords : BlockTitle
    data object Unknown : BlockTitle
}

/**
 * Block kind for this screen's title bar. Pulled from the buffer's `#+BEGIN_x` line
 * (e.g. "Quote", "Src"); for a standalone `#+KEYWORD:` run it is [BlockTitle.Keywords]
 * (several lines) or the keyword's own name ("Caption"). [BlockTitle.Unknown] ("Block")
 * as a last resort.
 */
private fun blockTitleFromBuffer(buffer: String): BlockTitle {
    val lines = buffer.lineSequence().toList()
    val begin = lines.firstOrNull { Regex("""^\s*#\+(?i:BEGIN_)\S+""").containsMatchIn(it) }
    if (begin != null) {
        val kind = Regex("""^\s*#\+(?i:BEGIN_)(\S+)""").find(begin)?.groupValues?.get(1) ?: return BlockTitle.Unknown
        return BlockTitle.Named(kind.lowercase().replaceFirstChar { it.uppercase() })
    }
    val keyword = Regex("""^\s*#\+(?!(?i:BEGIN_|END_))([A-Za-z][\w-]*):""")
    val names = lines.mapNotNull { keyword.find(it)?.groupValues?.get(1) }
    return when {
        names.isEmpty() -> BlockTitle.Unknown
        names.size == 1 -> BlockTitle.Named(names[0].lowercase().replaceFirstChar { it.uppercase() })
        else -> BlockTitle.Keywords
    }
}

/**
 * Raw org editor scoped to one region of a file: its preface, its intro, a file-level
 * or per-heading `:PROPERTIES:` drawer, or a `:LOGBOOK:` drawer. Opened by double-tapping
 * the matching section (see [doubleTapToEdit] usage in `CollapsibleKvSection` /
 * `CollapsibleLogSection`). Deliberately a smaller sibling of [EditNoteScreen]: no
 * metadata sheet or blank-heading validation, just the same syntax-highlighted text
 * field, dirty/save affordance, idle auto-save, and stale-file handling. The one
 * region with a Read/Edit toggle is [EditRegion.WHOLE_FILE] (see [onSwitchToRead]).
 */

@Composable
fun EditRegionScreen(
    fileName: String,
    region: EditRegion,
    noteId: String?,
    onBack: () -> Unit,
    /** Absolute doc line of the tapped `#+BEGIN` (or its first affiliated line); [EditRegion.BLOCK] only. */
    blockLine: Int = -1,
    /** Settings § Notes: font-size lever for the editor field. App chrome is unaffected. */
    editModeFontSize: FontSizePreference = FontSizePreference.MEDIUM,
    /** Settings § Notes: uppercase the first letter typed into a heading. */
    capitalizeHeadings: Boolean = true,
    /** Settings § Notes: tint the logical line holding the caret. */
    highlightCurrentLine: Boolean = true,
    /** Settings § Notes: gutter of real file line numbers. */
    showLineNumbers: Boolean = false,
    /**
     * When set, the top bar carries the [ReadEditToggle] (Edit selected), and both it
     * and Back call this. Neither saves: the FILE route hoists [viewModel] so its
     * Read view renders the unsaved buffer from memory (as note Read mode does), and
     * leaving that Read view is what asks to save.
     */
    onSwitchToRead: (() -> Unit)? = null,
    /**
     * Settings § Linked Notes (experimental): show the Backlinks bar
     * (backlinks). Only wired for [EditRegion.WHOLE_FILE], and only ever
     * renders for a node file (see [linkedNotesScope]).
     */
    showBacklinks: Boolean = false,
    /**
     * Which files take part in linked notes: the Backlinks bar shows only for a
     * node file ([LinkedNotesScope.nodeKey]: in the folder, file-level `:ID:`,
     * not excluded).
     */
    linkedNotesScope: LinkedNotesScope = LinkedNotesScope.Off,
    /**
     * Settings § Linked Notes (experimental) "Show suggestions while typing"
     * ([com.rrajath.grove.settings.GroveSettings.linkedNotesSuggestionsActive]): gates the
     * Roam suggestion providers (file/heading link chips and roam-node chips) only.
     * Link chips run in the [EditRegion.WHOLE_FILE] and [EditRegion.INTRO] editors
     * (see [linkSuggestionsRegion]); roam-node chips in the whole-file editor only.
     */
    roamSuggestionsEnabled: Boolean = false,
    /** [EditRegion.WHOLE_FILE] only: the Backlinks sheet's "open" action. */
    onOpenNote: (NoteRef) -> Unit = {},
    viewModel: EditorViewModel = viewModel(factory = EditorViewModel.Factory),
) {
    val c = MaterialTheme.grove
    val context = LocalContext.current
    val resources = LocalResources.current
    val clipboard = LocalClipboard.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snack by viewModel.snack.collectAsStateWithLifecycle()
    val strings = regionStrings(region)
    val label = if (region == EditRegion.BLOCK) {
        when (val t = blockTitleFromBuffer(state.buffer)) {
            is BlockTitle.Named -> t.name
            BlockTitle.Keywords -> stringResource(R.string.editor_region_keywords)
            BlockTitle.Unknown -> stringResource(strings.title)
        }
    } else {
        stringResource(strings.title)
    }
    val textState = rememberTextFieldState()
    var confirmLeave by remember { mutableStateOf(false) }
    // Set when a Backlinks tap needs to navigate away from a dirty
    // buffer; the leave-confirm dialog below routes there instead of onBack.
    var pendingOpenNote by remember { mutableStateOf<NoteRef?>(null) }
    // Whole-file editor only: (fileId, title) parsed once the buffer first
    // loads, not on every keystroke -- fileId/title don't change mid-edit, and
    // reparsing the whole buffer per keystroke would be wasted work.
    var wholeFileMeta by remember(fileName) { mutableStateOf<Pair<String?, String>?>(null) }
    /** The loaded file's own `ROAM_EXCLUDE`, for [LinkedNotesScope.nodeKey]. */
    var wholeFileRoamExcluded by remember(fileName) { mutableStateOf(false) }
    // The whole file's node key: its :ID: when it is a linked note, else null (no bar, no scan).
    val backlinksNodeKey = wholeFileMeta?.first
        ?.takeIf { region == EditRegion.WHOLE_FILE }
        ?.let { linkedNotesScope.nodeKey(fileName, it, wholeFileRoamExcluded) }
    LaunchedEffect(backlinksNodeKey, wholeFileMeta?.second) {
        val title = wholeFileMeta?.second ?: return@LaunchedEffect
        if (backlinksNodeKey != null) {
            viewModel.loadLinkedReferences(fileName, INTRO_LINE_INDEX, backlinksNodeKey, title)
        } else {
            viewModel.clearLinkedReferences()
        }
    }
    val linkedReferences by viewModel.linkedReferences.collectAsStateWithLifecycle()
    var linkedRefsOpen by remember { mutableStateOf(false) }
    // Inline auto-link suggestion strip (whole-file and Intro editors) -- same
    // mechanism as EditNoteScreen: an index loaded once, and a trigger word
    // recomputed on every text/selection change.
    val autoLinkIndex by viewModel.autoLinkIndex.collectAsStateWithLifecycle()
    val propertyKeyCounts by viewModel.propertyKeyCounts.collectAsStateWithLifecycle()
    val roamNodeTemplates by viewModel.roamNodeSuggestionTemplates.collectAsStateWithLifecycle()
    var autoLinkTrigger by remember { mutableStateOf<WordAtCursor?>(null) }
    var expandedChipKeys by remember(autoLinkTrigger?.range) { mutableStateOf(emptySet<String>()) }
    val autoLinkSuggestions = remember(autoLinkTrigger?.text, autoLinkIndex) {
        val idx = autoLinkIndex
        val word = autoLinkTrigger?.text
        if (idx == null || word == null) emptyList() else filterAutoLinkSuggestions(idx, word)
    }
    // Timestamp of the most recent save (auto or manual); tracked in the
    // ViewModel (state.lastSavedAt) since it now also owns the idle auto-save timer.
    val lastAutoSavedAt = state.lastSavedAt?.toLocalTime()
    val focusRequester = remember { FocusRequester() }
    // False until the region has been loaded into the text field: the field's
    // pre-load contents are not the user's edits and must not be reported.
    var fieldLoaded by remember { mutableStateOf(false) }
    // Attachments, for the whole-file editor and the Intro (which attaches to the
    // file's own :DIR: / :ID:, read from disk since the Intro buffer leaves out
    // the file's property drawer).
    val attach = when (region) {
        EditRegion.WHOLE_FILE -> rememberAttachController(
            textState, fileName, fieldLoaded, onOwnerAttached = viewModel::noteAttachedOwner,
        )
        EditRegion.INTRO -> rememberAttachController(
            textState, fileName, fieldLoaded,
            addDiskFileId = viewModel::addFileId,
            introOfFile = true,
            onOwnerAttached = viewModel::noteAttachedOwner,
        )
        else -> null
    }
    // Text last written into the field programmatically (initial load only, here).
    // The snapshotFlow below echoes every write straight back; that echo must not
    // be reported as a user edit, which would wrongly mark a freshly opened
    // region dirty.
    var echoToSkip by remember { mutableStateOf<String?>(null) }

    fun setText(text: String, cursor: TextRange) {
        echoToSkip = text
        textState.edit {
            replace(0, length, text)
            selection = cursor
        }
    }

    fun leave() {
        when {
            // Back from the whole-file editor lands in its Read view, which keeps
            // showing the unsaved buffer; only leaving that view asks to save.
            onSwitchToRead != null -> onSwitchToRead()
            state.dirty -> confirmLeave = true
            // Nothing unsaved, but an auto-save may have written a :DIR: edit: check first.
            else -> viewModel.save(onSaved = onBack)
        }
    }
    fun openNote(target: NoteRef) {
        if (state.dirty) {
            pendingOpenNote = target
            confirmLeave = true
        } else {
            onOpenNote(target)
        }
    }
    androidx.activity.compose.BackHandler { leave() }

    // Coming back from the whole-file Read view with unsaved changes: the buffer
    // survived in the hoisted view model, and re-reading the file would drop it.
    val resumedDirty = remember(fileName, region) {
        val s = viewModel.state.value
        s.dirty && s.region == region && s.fileName == fileName
    }
    LaunchedEffect(fileName, noteId, region) {
        if (!resumedDirty) viewModel.loadRegion(fileName, noteId, region, blockLine)
    }
    LaunchedEffect(Unit) { if (linkSuggestionsRegion(region)) viewModel.loadAutoLinkIndex() }
    // Recomputed on every text/selection change so it tracks whatever word is
    // being typed right now; see EditNoteScreen's identical wiring.
    LaunchedEffect(roamSuggestionsEnabled, region) {
        if (!roamSuggestionsEnabled || !linkSuggestionsRegion(region)) {
            autoLinkTrigger = null
            return@LaunchedEffect
        }
        snapshotFlow { textState.text.toString() to textState.selection }.collect { (text, selection) ->
            autoLinkTrigger = wordAtCursor(text, selection)?.takeIf { it.text.length >= 3 && !isInPreface(text, selection.start) }
        }
    }
    LaunchedEffect(state.loading, state.loadRevision) {
        if (!state.loading && state.error == null) {
            setText(state.buffer, TextRange(0))
            fieldLoaded = true
            if (region == EditRegion.WHOLE_FILE) {
                val doc = OrgParser.parse(state.buffer, state.keywords)
                val title = doc.fileTitle ?: fileName.removeSuffix(".org")
                wholeFileMeta = doc.fileId to title
                wholeFileRoamExcluded = doc.fileRoamExcluded()
            }
        }
    }
    // A sync replaced the text: show it, cursor kept (see EditNoteScreen's identical effect).
    LaunchedEffect(state.bufferRevision) {
        if (!fieldLoaded || state.bufferRevision == 0L) return@LaunchedEffect
        val buffer = state.buffer
        if (buffer != textState.text.toString()) {
            val cursor = cursorAfterLineEdits(textState.text.toString(), buffer, textState.selection.start)
            setText(buffer, TextRange(cursor))
        }
    }
    // Report the user's own edits back to the view model. The programmatic writes
    // above are filtered out, so only real typing marks the region dirty.
    LaunchedEffect(Unit) {
        snapshotFlow { textState.text.toString() }.collect { text ->
            if (!fieldLoaded) return@collect
            if (text == echoToSkip) {
                echoToSkip = null
                return@collect
            }
            viewModel.onBufferChange(text)
        }
    }
    val highlight = remember(c, state.keywords) { OrgSyntaxHighlight(c, state.keywords) }
    val openLinkPicker = toolbarLinkPicker(viewModel.linkPicker, textState) { fileName }
    val openTimestampPicker = toolbarTimestampPicker(textState) { wholeFileMeta?.second ?: fileName.removeSuffix(".org") }

    // Idle auto-save (Settings § Notes → Auto-save notes) runs inside
    // EditorViewModel now, so it isn't a per-keystroke Compose effect here.

    val scrollState = rememberScrollState()

    Scaffold(
        containerColor = c.bg,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            GroveTopBar(
                leading = {
                    IconGlyph(backArrowGlyph(), onClick = ::leave)
                    if (state.dirty || lastAutoSavedAt != null) {
                        Icon(
                            Icons.Outlined.Save,
                            contentDescription = stringResource(if (state.dirty) R.string.editor_save_unsaved else R.string.editor_save_saved),
                            tint = if (state.dirty) c.green else c.ink3,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    if (state.dirty) {
                                        viewModel.save()
                                    } else {
                                        val message = lastAutoSavedAt?.let {
                                            resources.getString(strings.lastSaved, AutoSaveTimestamp.format(it))
                                        } ?: resources.getString(strings.neverSaved)
                                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                                    }
                                }
                                .padding(10.dp),
                        )
                    }
                },
                title = {
                    // Whole-file editor has no region label to show; the file name
                    // itself moves to the subtitle row below (see ReadFileScreen).
                    if (onSwitchToRead == null) {
                        Text(
                            label,
                            fontFamily = PlexMono, fontWeight = FontWeight.SemiBold,
                            fontSize = 17.sp, color = c.ink,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    }
                },
                subtitle = {
                    // Folder-compacted, single line: scrolls horizontally like the
                    // Read mode breadcrumb instead of wrapping the fixed-height row.
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        Text(
                            compactFileLabel(fileName),
                            fontFamily = PlexMono, fontSize = 11.5.sp, color = c.ink3,
                            maxLines = 1,
                        )
                    }
                },
                actions = {
                    if (onSwitchToRead != null) {
                        // Never saves: the FILE route's Read view renders this buffer
                        // from memory (PendingEdit), as note Read mode does.
                        ReadEditToggle(isEditing = true, onToggle = onSwitchToRead)
                    }
                },
            )
        },
    ) { padding ->
        // ime.getBottom > 0 tracks the live keyboard height, unlike isImeVisible's
        // visibility flag; see EditNoteScreen's identical wiring.
        val imeVisible by rememberImeVisible()
        val isRoamFile = backlinksNodeKey != null
        // While the Backlinks bar is up it runs to the screen's bottom edge, under
        // the nav bar, exactly like the Read view's Scaffold bottomBar does.
        val backlinksBarShown = showBacklinks && isRoamFile && !imeVisible
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                // union (not safeDrawing alone): the bar below and the toolbar must
                // sit inside this same inset-padded Column -- see EditNoteScreen.
                .then(
                    if (backlinksBarShown) Modifier
                    else Modifier.windowInsetsPadding(
                        WindowInsets.navigationBars.union(WindowInsets.ime).only(WindowInsetsSides.Bottom),
                    ),
                ),
        ) {
            state.error?.let { error ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(error.asString(), fontFamily = PlexSans, color = c.ink2)
                }
                return@Column
            }
            WholeFileEditorBody(
                attach = attach,
                state = state,
                textState = textState,
                scrollState = scrollState,
                highlight = highlight,
                focusRequester = focusRequester,
                autoLinkSuggestions = autoLinkSuggestions,
                expandedChipKeys = expandedChipKeys,
                autoLinkTriggerRange = autoLinkTrigger?.range,
                onToggleExpandChip = { key -> expandedChipKeys = expandedChipKeys + key },
                onClearAutoLinkTrigger = { autoLinkTrigger = null },
                onOverwriteStale = { viewModel.save(force = true) },
                onReloadStale = { viewModel.dismissStale(); viewModel.loadRegion(fileName, noteId, region, blockLine) },
                onCompareStale = viewModel::compareStale,
                onReloadFromServer = viewModel::reloadFromServer,
                snack = snack,
                editModeFontSize = editModeFontSize,
                capitalizeHeadings = capitalizeHeadings,
                highlightCurrentLine = highlightCurrentLine,
                showLineNumbers = showLineNumbers,
                showBacklinks = showBacklinks,
                isRoamFile = isRoamFile,
                linkedCount = linkedReferences.linkedCount,
                unlinkedCount = linkedReferences.unlinkedCount,
                onOpenLinkedRefs = { linkedRefsOpen = true },
                imeVisible = imeVisible,
                onLink = { textState.applyToolbarLink(clipboard) },
                onLinkLongPress = openLinkPicker,
                onTimestampLongPress = openTimestampPicker,
                modifier = Modifier.fillMaxSize(),
                // Intro gets the slot too, for the block-template chip, and the property
                // drawers for the property-key chips. Link chips run in the Intro too
                // (linkSuggestionsRegion); roam-node chips stay whole-file only.
                suggestionSlotEnabled = region == EditRegion.WHOLE_FILE || region == EditRegion.INTRO ||
                    region == EditRegion.FILE_PROPERTIES || region == EditRegion.HEADING_PROPERTIES,
                roamNodeEnabled = roamSuggestionsEnabled && region == EditRegion.WHOLE_FILE && wholeFileMeta?.first != null,
                roamNodeTemplates = roamNodeTemplates,
                autoLinkIndex = autoLinkIndex,
                propertyKeyCounts = propertyKeyCounts,
                loadPropertyKeyCounts = viewModel::loadPropertyKeyCounts,
                createOrLinkRoamNode = viewModel::createOrLinkRoamNode,
            )
        }
    }

    if (confirmLeave) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmLeave = false },
            containerColor = c.surface,
            title = {
                Text(
                    stringResource(R.string.editor_unsaved_title),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp, color = c.ink,
                )
            },
            text = {
                Text(
                    stringResource(strings.unsaved),
                    fontFamily = PlexSans, fontSize = 14.sp, color = c.ink2,
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    confirmLeave = false
                    val target = pendingOpenNote.also { pendingOpenNote = null }
                    viewModel.save(onSaved = { if (target != null) onOpenNote(target) else onBack() })
                }) { Text(stringResource(R.string.action_save), color = c.accent, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = {
                    confirmLeave = false
                    val target = pendingOpenNote.also { pendingOpenNote = null }
                    // Undo what an idle auto-save wrote since the last Save, then drop the
                    // buffer: a hoisted view model (whole-file editor) would otherwise
                    // bring the discarded text back on return.
                    viewModel.discardChanges {
                        viewModel.reset()
                        if (target != null) onOpenNote(target) else onBack()
                    }
                }) { Text(stringResource(R.string.action_discard), color = c.red) }
            },
        )
    }

    val attachDirNotice by viewModel.attachDirNotice.collectAsStateWithLifecycle()
    attachDirNotice?.let { AttachDirNoticeDialog(it.changes, busy = it.busy, onOk = viewModel::acknowledgeAttachDirNotice) }

    StaleCompareScreen(state.fileName, state.compare, onResolve = viewModel::resolveStale, onClose = viewModel::closeCompare)

    if (linkedRefsOpen) {
        LinkedReferencesSheet(
            title = wholeFileMeta?.second ?: fileName.removeSuffix(".org"),
            result = linkedReferences,
            onOpenReference = { refFileName, lineIndex, id ->
                linkedRefsOpen = false
                openNote(NoteRef(refFileName, lineIndex, id))
            },
            onDismiss = { linkedRefsOpen = false },
        )
    }
}

/**
 * The whole-file editor's content area (text field, toolbar, stale-file banner,
 * scroll jump buttons, auto-link suggestions, Backlinks bar) -- everything
 * [EditRegionScreen] puts inside its `Scaffold`'s content padding, minus the
 * `Scaffold`/`GroveTopBar` wrapper itself. Shared with `com.rrajath.grove.ui.dailies.DailyNoteScreen`,
 * which supplies its own top bar around the same body.
 */
@Composable
internal fun WholeFileEditorBody(
    state: EditorUiState,
    textState: TextFieldState,
    scrollState: ScrollState,
    highlight: OrgSyntaxHighlight,
    focusRequester: FocusRequester,
    autoLinkSuggestions: List<AutoLinkSuggestion>,
    expandedChipKeys: Set<String>,
    autoLinkTriggerRange: TextRange?,
    onToggleExpandChip: (String) -> Unit,
    onClearAutoLinkTrigger: () -> Unit,
    onOverwriteStale: () -> Unit,
    onReloadStale: () -> Unit,
    /** The banner's actions in a remote vault, which replace the two above ([EditorUiState.comparesStale]). */
    onCompareStale: () -> Unit,
    onReloadFromServer: () -> Unit,
    /** The editor's notices ([EditorViewModel.snack]); none here has an Undo. */
    snack: OutlineSnack?,
    editModeFontSize: FontSizePreference,
    capitalizeHeadings: Boolean,
    highlightCurrentLine: Boolean,
    showLineNumbers: Boolean,
    showBacklinks: Boolean,
    isRoamFile: Boolean,
    linkedCount: Int,
    unlinkedCount: Int,
    onOpenLinkedRefs: () -> Unit,
    imeVisible: Boolean,
    onLink: () -> Unit,
    modifier: Modifier = Modifier,
    /** Toolbar `[[]]` long-press (link picker); null keeps the button tap-only. */
    onLinkLongPress: (() -> Unit)? = null,
    /** Toolbar clock long-press (Insert Timestamp picker); null inserts a stamp directly. */
    onTimestampLongPress: (() -> Unit)? = null,
    /** Empty room below the last line. Dailies passes 80dp so its floating date
     *  pills (shown with the keyboard down) don't cover the last line. */
    bottomClearance: androidx.compose.ui.unit.Dp = 18.dp,
    /** Whether this editor has the suggestion strip at all. When true, its [SuggestionSlot]
     *  is reserved above the toolbar whenever the keyboard is up, chips or not, regardless
     *  of which suggestion providers are on (callers gate those: [autoLinkSuggestions] and
     *  [roamNodeEnabled]). */
    suggestionSlotEnabled: Boolean = false,
    /** Selection-triggered roam-node chips (as in EditNoteScreen): the caller gates
     *  this on Settings § Linked Notes suggestions and the file having a file-level `:ID:`.
     *  Only takes effect with [suggestionSlotEnabled]. */
    roamNodeEnabled: Boolean = false,
    roamNodeTemplates: List<CaptureTemplate> = emptyList(),
    /** For flipping the roam-node prompt to "link" when the selection names an existing node. */
    autoLinkIndex: List<AutoLinkSuggestion>? = null,
    /** Vault-wide drawer-key usage counts for the property-key chips ([PropertyKeySuggestionStrip]);
     *  only takes effect with [suggestionSlotEnabled]. */
    propertyKeyCounts: Map<String, Int> = emptyMap(),
    /** Loads [propertyKeyCounts]; called the first time a property key is typed. */
    loadPropertyKeyCounts: () -> Unit = {},
    createOrLinkRoamNode: suspend (CaptureTemplate, String) -> RoamNodeResult? = { _, _ -> null },
    /** Whether the suggestion slot is on screen; Dailies hides its floating date pills
     *  while it is, since with the keyboard down they'd sit on top of the strip. */
    onSuggestionSlotShownChange: (Boolean) -> Unit = {},
    /** Lines kept between the cursor and the field's bottom edge while typing
     *  ([KeepCursorClearOfBottom]); pass the same count as [highlight]'s
     *  `trailingBlankLines`. 0 leaves the field's own cursor tracking alone. */
    bottomMarginLines: Int = 0,
    /** Experimental attachments: paperclip + sheet for this field, or null (no paperclip). */
    attach: AttachController? = null,
    /**
     * Keyboard down, how far the attach progress snackbar sits above the bottom
     * edge: clears anything the host floats there (Dailies' date pills).
     */
    attachBottomInset: androidx.compose.ui.unit.Dp = 0.dp,
) {
    val c = MaterialTheme.grove
    val context = LocalContext.current
    val resources = LocalResources.current
    val keyboard = LocalSoftwareKeyboardController.current
    val coroutineScope = rememberCoroutineScope()
    val scrollButtonThresholdPx = with(LocalDensity.current) { (13.5f * 1.85f * 5).sp.toPx() }
    // A non-collapsed, single-line selection; the auto-link trigger needs a collapsed
    // cursor (see wordAtCursor), so the two strips never compete for the same row.
    var roamNodeSelection by remember { mutableStateOf<Pair<String, TextRange>?>(null) }
    var roamNodeExpandedKeys by remember(roamNodeSelection?.second) { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(roamNodeEnabled) {
        if (!roamNodeEnabled) {
            roamNodeSelection = null
            return@LaunchedEffect
        }
        snapshotFlow { textState.text.toString() to textState.selection }.collect { (text, selection) ->
            roamNodeSelection = selection.takeIf { !it.collapsed && !isInPreface(text, it.min) }
                ?.let { sel -> text.substring(sel.min, sel.max) to sel }
                ?.takeIf { (selected, _) -> !selected.contains('\n') }
        }
    }
    val roamNodeSuggestionActive = suggestionSlotEnabled && roamNodeSelection != null && roamNodeTemplates.isNotEmpty()
    // `<q` / `<e` / `<s` block-template chip: on wherever the slot is, no setting gate.
    val blockTrigger by rememberBlockTrigger(textState)
    val propertyKeyTrigger by rememberPropertyKeyTrigger(textState)
    val propertyKeySuggestions = rememberPropertyKeySuggestions(
        textState, propertyKeyTrigger, propertyKeyCounts, loadPropertyKeyCounts,
    )
    // Reserved while typing (so the text never jumps as link chips come and go), and
    // also shown for a selection with the keyboard down: entering Edit doesn't raise
    // the keyboard, so a long-press selection is often made without it, and the
    // docked strip covers nothing there.
    val suggestionSlotShown = (imeVisible && suggestionSlotEnabled) || roamNodeSuggestionActive
    // Written from the field's onTextLayout; read only by KeepCursorClearOfBottom's flow.
    var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    if (bottomMarginLines > 0) {
        KeepCursorClearOfBottom(textState, scrollState, { textLayout }, bottomMarginLines)
    }
    DisposableEffect(suggestionSlotShown) {
        onSuggestionSlotShownChange(suggestionSlotShown)
        onDispose { onSuggestionSlotShownChange(false) }
    }
    Column(modifier) {
        if (state.staleFile && state.comparesStale) {
            ChangedOnServerBanner(onCompareStale, onReloadFromServer)
        } else if (state.staleFile) {
            StaleFileBanner(onOverwrite = onOverwriteStale, onReload = onReloadStale)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            ContentFontScale(editModeFontSize) {
                val lineNumbers = rememberLineNumberGutter(
                    enabled = showLineNumbers,
                    textState = textState,
                    scrollState = scrollState,
                    layout = { textLayout },
                    firstLineNumber = state.bufferFirstFileLine + 1,
                    focusRequester = focusRequester,
                )
                BasicTextField(
                    state = textState,
                    inputTransformation = remember(state.keywords, capitalizeHeadings) {
                        orgInputTransformation(state.keywords, capitalizeHeadings)
                    },
                    outputTransformation = highlight,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    lineLimits = TextFieldLineLimits.MultiLine(),
                    textStyle = TextStyle(
                        fontFamily = PlexMono, fontSize = 13.5.sp,
                        lineHeight = 1.85.em, color = c.ink,
                        textDirection = EditorTextDirection,
                    ),
                    cursorBrush = SolidColor(c.accent),
                    onTextLayout = { getResult -> textLayout = getResult() },
                    scrollState = scrollState,
                    modifier = Modifier
                        .fillMaxSize()
                        // Scrolls away like Read mode's top contentPadding (see EditNoteScreen).
                        .scrollAwareTopInset(scrollState, 18.dp)
                        .then(lineNumbers?.inputModifier ?: Modifier)
                        // With the suggestion slot below, the space above the strip's 32dp
                        // chips (in its 50dp height) is the gap under the last line, so no more here.
                        .padding(
                            start = lineNumbers?.startPadding ?: 18.dp, end = 18.dp,
                            bottom = if (suggestionSlotShown) 0.dp else bottomClearance,
                        )
                        .currentLineHighlight(
                            highlightCurrentLine, textState, scrollState, { textLayout },
                            bleed = 18.dp, startBleed = lineNumbers?.startPadding ?: 18.dp,
                        )
                        .then(lineNumbers?.drawModifier ?: Modifier)
                        .focusRequester(focusRequester),
                )
            }
            ScrollJumpButtons(
                scrollState = scrollState,
                minScrollDeltaPx = scrollButtonThresholdPx,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp),
            )
            // Not inside the suggestion slot: that slot leaves composition when the
            // keyboard hides, and the paperclip hides the keyboard, so the sheet would
            // vanish, the field would re-show the keyboard, and the sheet would loop.
            // The slot sits below this Box, so nothing covers its bottom edge.
            attach?.let { AttachOverlays(it, bottomInset = if (imeVisible) 0.dp else attachBottomInset) }
            GroveUndoSnackbar(
                snack = snack,
                onUndo = {},
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 16.dp + if (imeVisible) 0.dp else attachBottomInset),
            )
        }
        // Suggestions only while typing: with the keyboard down they'd just cover the text.
        // Docked in their own slot between the text and the toolbar (not overlaid on the
        // field), so the line being typed is never hidden behind the chips. The slot stays
        // reserved (empty) while there are no chips, and even with every suggestion
        // provider off, so the text never jumps up and down as suggestions come and go.
        if (suggestionSlotShown) SuggestionSlot {
            val stripModifier = Modifier.fillMaxWidth().align(Alignment.CenterStart)
            val block = blockTrigger
            val keyTrigger = propertyKeyTrigger
            // Inside a drawer, a typed `:PRO` is a key, not a new drawer.
            if (imeVisible && keyTrigger != null && propertyKeySuggestions.isNotEmpty()) {
                PropertyKeySuggestionStrip(
                    keys = propertyKeySuggestions,
                    onPick = { key -> textState.applyPropertyKey(keyTrigger, key) },
                    modifier = stripModifier,
                )
            } else if (imeVisible && block != null && keyTrigger == null) {
                BlockTemplateSuggestionStrip(
                    template = block.template,
                    onPick = { textState.applyBlockTemplate(block) },
                    modifier = stripModifier,
                )
            } else if (imeVisible && autoLinkSuggestions.isNotEmpty()) {
                AutoLinkSuggestionStrip(
                    suggestions = autoLinkSuggestions,
                    expandedKeys = expandedChipKeys,
                    onToggleExpand = onToggleExpandChip,
                    onPick = { suggestion ->
                        val range = autoLinkTriggerRange ?: return@AutoLinkSuggestionStrip
                        val linkText = formatAutoLinkInsertion(suggestion)
                        textState.edit {
                            replace(range.start, range.end, linkText)
                            selection = TextRange(range.start + linkText.length)
                        }
                        onClearAutoLinkTrigger()
                    },
                    modifier = stripModifier,
                )
            } else if (roamNodeSuggestionActive) {
                val (selectedText, selectedRange) = roamNodeSelection!!
                NodeSuggestionStrip(
                    templates = roamNodeTemplates,
                    selectedText = selectedText,
                    matchesExistingNode = remember(selectedText, autoLinkIndex) {
                        autoLinkIndex?.any { it.titleLower == selectedText.lowercase() } == true
                    },
                    expandedKeys = roamNodeExpandedKeys,
                    onToggleExpand = { key -> roamNodeExpandedKeys = roamNodeExpandedKeys + key },
                    onPick = { template ->
                        roamNodeSelection = null
                        coroutineScope.launch {
                            val result = createOrLinkRoamNode(template, selectedText) ?: return@launch
                            val lo = selectedRange.min.coerceIn(0, textState.text.length)
                            val hi = selectedRange.max.coerceIn(lo, textState.text.length)
                            val linkText = result.formatLink()
                            textState.edit {
                                replace(lo, hi, linkText)
                                selection = TextRange(lo + linkText.length)
                            }
                            val message = when (result) {
                                is RoamNodeResult.Linked ->
                                    resources.getString(R.string.editor_roam_linked, result.title)
                                is RoamNodeResult.Created ->
                                    resources.getString(R.string.editor_roam_created, result.title)
                            }
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = stripModifier,
                )
            }
        }
        // Hidden while the keyboard is up: the bar and the toolbar both sit at
        // the bottom of this Column, and only one of them should own that row
        // at a time -- the toolbar takes it while typing (see EditNoteScreen).
        KeyboardHiddenLinkedReferencesBar(
            visible = showBacklinks && isRoamFile && !imeVisible,
            linkedCount = linkedCount,
            unlinkedCount = unlinkedCount,
            onClick = onOpenLinkedRefs,
        )
        if (imeVisible) EditorToolbar(
            onWrap = { marker -> textState.applyEdit { wrapSelection(it, marker) } },
            onInsert = { snippet -> textState.applyEdit { insertAtCursor(it, snippet) } },
            onLink = { onLink() },
            onHeading = {
                textState.applyEdit {
                    val edit = LineEditing.insertHeadingStar(it.text, it.selection.start)
                    TextFieldValue(edit.text, TextRange(edit.cursor))
                }
            },
            onIndent = { delta ->
                textState.applyEdit {
                    LineEditing.changeListIndent(it.text, it.selection.start, delta)
                        ?.let { edit -> TextFieldValue(edit.text, TextRange(edit.cursor)) }
                }
            },
            onLinkLongPress = onLinkLongPress,
            onTimestampLongPress = onTimestampLongPress,
            onAttach = attach?.let { a ->
                {
                    keyboard?.hide()
                    a.open()
                }
            },
        )
    }
}

@Composable
private fun StaleFileBanner(onOverwrite: () -> Unit, onReload: () -> Unit) {
    val c = MaterialTheme.grove
    Row(
        Modifier
            .fillMaxWidth()
            .testTag("stale_file_banner")
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(c.amberSoft)
            .border(1.dp, c.amber, RoundedCornerShape(11.dp))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.editor_stale_file),
            fontFamily = PlexSans, fontSize = 12.5.sp, color = c.ink,
            modifier = Modifier.weight(1f),
        )
        Text(
            stringResource(R.string.editor_stale_overwrite),
            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp,
            color = c.red,
            modifier = Modifier
                .testTag("stale_file_overwrite")
                .clip(RoundedCornerShape(7.dp))
                .clickable(onClick = onOverwrite)
                .padding(6.dp),
        )
        Text(
            stringResource(R.string.editor_stale_reload),
            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp,
            color = c.accent,
            modifier = Modifier
                .testTag("stale_file_reload")
                .clip(RoundedCornerShape(7.dp))
                .clickable(onClick = onReload)
                .padding(6.dp),
        )
    }
}
