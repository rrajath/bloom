package com.rrajath.grove.ui.capture

import com.rrajath.grove.org.StatisticsCookies
import com.rrajath.grove.ui.components.clock.ClockControl
import androidx.compose.runtime.rememberUpdatedState
import com.rrajath.grove.ui.util.resolve
import com.rrajath.grove.ui.clock.ClockDialogsHost
import android.content.res.Resources
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.LocalActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rrajath.grove.R
import com.rrajath.grove.capture.CaptureContext
import com.rrajath.grove.capture.CaptureInserter
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.DatetreeType
import com.rrajath.grove.capture.FilePerTargetPath
import com.rrajath.grove.capture.ExpandedTemplate
import com.rrajath.grove.capture.PlaceholderExpander
import com.rrajath.grove.capture.SharedPayload
import com.rrajath.grove.capture.RoamFileId
import com.rrajath.grove.capture.RoamHead
import com.rrajath.grove.capture.RoamNodeResult
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.capture.TemplateKind
import com.rrajath.grove.capture.captureIdCount
import com.rrajath.grove.capture.idSwaps
import com.rrajath.grove.capture.swapIdsKeepingSelection
import com.rrajath.grove.capture.withIdSwaps
import com.rrajath.grove.capture.formatLink
import com.rrajath.grove.capture.templateSlug
import com.rrajath.grove.attach.AttachDirChange
import com.rrajath.grove.attach.AttachOwner
import com.rrajath.grove.attach.fileOwner
import com.rrajath.grove.attach.withAttachedOwner
import com.rrajath.grove.org.LineEditing
import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.org.OrgHeadline
import com.rrajath.grove.org.OrgMutations
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.org.OrgTimestamp
import com.rrajath.grove.org.newOrgId
import com.rrajath.grove.org.orgLocale
import com.rrajath.grove.ui.components.EditorFabMorphMillis
import com.rrajath.grove.ui.components.ReadEditToggle
import com.rrajath.grove.ui.components.GroveTopBar
import com.rrajath.grove.ui.components.Pill
import com.rrajath.grove.ui.components.annotateOrgInline
import com.rrajath.grove.ui.components.rememberImeVisible
import com.rrajath.grove.ui.screens.BodyBlocks
import com.rrajath.grove.ui.editor.currentLineHighlight
import com.rrajath.grove.ui.editor.AutoLinkSuggestionStrip
import com.rrajath.grove.ui.editor.AutoSaveTimestamp
import com.rrajath.grove.ui.editor.BlockTemplateSuggestionStrip
import com.rrajath.grove.ui.editor.applyBlockTemplate
import com.rrajath.grove.ui.editor.rememberBlockTrigger
import com.rrajath.grove.ui.editor.PropertyKeySuggestionStrip
import com.rrajath.grove.ui.editor.applyPropertyKey
import com.rrajath.grove.ui.editor.rememberPropertyKeySuggestions
import com.rrajath.grove.ui.editor.rememberPropertyKeyTrigger
import com.rrajath.grove.ui.editor.EditorBottomMarginLines
import com.rrajath.grove.ui.editor.EditorToolbar
import com.rrajath.grove.ui.editor.KeepCursorClearOfBottom
import com.rrajath.grove.ui.editor.MetadataSheet
import com.rrajath.grove.ui.editor.NodeSuggestionStrip
import com.rrajath.grove.ui.editor.SuggestionSlot
import com.rrajath.grove.ui.attach.AttachDirNoticeDialog
import com.rrajath.grove.ui.attach.ProvideAttachmentRendering
import androidx.activity.compose.BackHandler
import com.rrajath.grove.ui.attach.DeleteAttachmentsCheckbox
import com.rrajath.grove.ui.editor.SuggestionSlotHeight
import com.rrajath.grove.ui.editor.rememberAttachController
import com.rrajath.grove.ui.editor.AttachOverlays
import com.rrajath.grove.ui.editor.WordAtCursor
import com.rrajath.grove.ui.editor.scrollAwareTopInset
import com.rrajath.grove.ui.editor.filterAutoLinkSuggestions
import com.rrajath.grove.ui.editor.formatAutoLinkInsertion
import com.rrajath.grove.ui.editor.isInPreface
import com.rrajath.grove.ui.editor.wordAtCursor
import com.rrajath.grove.ui.util.asString
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import com.rrajath.grove.ui.editor.orgInputTransformation
import com.rrajath.grove.ui.editor.EditorTextDirection
import com.rrajath.grove.ui.editor.OrgSyntaxHighlight
import com.rrajath.grove.ui.editor.applyEdit
import com.rrajath.grove.ui.editor.applyToolbarLink
import com.rrajath.grove.ui.editor.insertAtCursor
import com.rrajath.grove.ui.editor.toolbarLinkPicker
import com.rrajath.grove.ui.editor.toolbarTimestampPicker
import com.rrajath.grove.ui.editor.wrapSelection
import com.rrajath.grove.ui.screens.IconGlyph
import com.rrajath.grove.settings.FontSizePreference
import com.rrajath.grove.ui.theme.ContentFontScale
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.PlexSerif
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.theme.priorityColor
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.IsoFields

/**
 * Whether a Roam capture is a brand-new node or a continuation of a file that
 * already exists (e.g. a second capture into today's daily note). Resolved
 * once from the template's fresh expansion, before the user types anything,
 * and held fixed for the rest of the capture session -- it must not flip
 * back and forth as a title-driven filename changes while typing.
 */
private sealed class RoamAppendState {
    data object Checking : RoamAppendState()
    data object New : RoamAppendState()
    data class ExistingFile(val path: String) : RoamAppendState()
}

/**
 * Capture editor (design spec §8): prompts for `%^{…}` values, then a
 * pre-expanded mono editor with the cursor at `%cursor`. Save inserts into
 * the template's target file.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CaptureEditorScreen(
    templateId: String,
    onClose: () -> Unit,
    /**
     * Fired once the draft is persisted. [savedRoamFilePath] is the vault path
     * of the file just written, but only for a Roam node or Dailies
     * ([com.rrajath.grove.capture.CaptureTemplate.isFilePerTarget]) capture (null for a PLAIN entry) -- that's what the caller uses to
     * offer a "Visit file" snackbar action; a PLAIN capture inserts into an
     * existing notebook the user is presumably already looking at, so no
     * snackbar is warranted there.
     */
    onSaved: (CaptureSaved) -> Unit,
    /** Settings § Notes: font-size lever for the editor field. App chrome is unaffected. */
    editModeFontSize: FontSizePreference = FontSizePreference.MEDIUM,
    /** Settings § Notes: uppercase the first letter typed into a heading. */
    capitalizeHeadings: Boolean = true,
    /** Settings § Notes: tint the logical line holding the caret. */
    highlightCurrentLine: Boolean = true,
    /**
     * Settings § Linked Notes (experimental) suggestions
     * ([com.rrajath.grove.settings.GroveSettings.linkedNotesSuggestionsActive]): gates the Roam
     * providers (file/heading link chips, roam-node chips), which only ever apply to a
     * Roam node or Dailies capture. The suggestion strip slot itself is present for
     * every capture kind while the keyboard is up.
     */
    roamSuggestionsEnabled: Boolean = false,
    /** Opens an inline image from the Read preview in the full-screen viewer. */
    onOpenImage: ((path: String, name: String) -> Unit)? = null,
    /**
     * Content shared into the app, when the share sheet opened this capture: fills
     * `%shared_text` / `%shared_url`. Null for every other capture.
     */
    share: SharedPayload? = null,
    /**
     * Each emission writes the draft now, as leaving the app does: the share flow
     * flushes an open editor before a new share replaces it.
     */
    flushRequests: Flow<Unit>? = null,
    /**
     * Opens Settings › Linked Notes at the Dailies location row, from the Dailies
     * capture's not-set prompt. The caller leaves the capture as part of it. Null
     * renders the prompt without a link.
     */
    onOpenDailiesSettings: (() -> Unit)? = null,
    viewModel: CaptureViewModel = viewModel(factory = CaptureViewModel.Factory),
) {
    val c = MaterialTheme.grove
    val templates by viewModel.templates.collectAsStateWithLifecycle()
    val saveState by viewModel.saveState.collectAsStateWithLifecycle()
    val clipboard = LocalClipboard.current
    // Deep links (launcher shortcuts, widget, or a hand-typed bloom://capture/x
    // URL) pass the template's opaque id, but a manually-typed link is more
    // likely to use the visible name (e.g. "TODO") or the dash-separated slug
    // shown on the template editor's capture-link section, so fall back to a
    // case-insensitive name match, then a slug match, before giving up.
    val template = templates.firstOrNull { it.id == templateId }
        ?: templates.firstOrNull { it.name.equals(templateId, ignoreCase = true) }
        ?: templates.firstOrNull { templateSlug(it.name) == templateId.lowercase() }
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext
            as com.rrajath.grove.GroveApplication
    val keywords by app.keywords.collectAsStateWithLifecycle()

    // An explicit save finished; the attach-dir check below runs before onSaved.
    var savedEvent by remember { mutableStateOf<CaptureSavedEvent?>(null) }
    // Set once the draft is thrown away, so a background flush can't write it back.
    var discarded by remember { mutableStateOf(false) }
    LaunchedEffect(saveState) {
        val saved = saveState as? SaveState.Saved
        if (saved != null) {
            viewModel.resetSaveState()
            savedEvent = CaptureSavedEvent(
                CaptureSaved(saved.filePath, roam = template?.isFilePerTarget == true, ignored = saved.ignored),
            )
        }
    }

    // Only once templates have actually loaded (they start as an empty list
    // while the DataStore read is in flight) is a still-missing match a real
    // "no such template" rather than a load-in-progress false negative.
    val notFoundContext = LocalContext.current
    val notFoundResources = LocalResources.current
    LaunchedEffect(template, templates) {
        if (template == null && templates.isNotEmpty()) {
            Toast.makeText(
                notFoundContext,
                notFoundResources.getString(R.string.capture_template_not_found, templateId),
                Toast.LENGTH_LONG,
            ).show()
            onClose()
        }
    }

    if (template == null) return

    // A Dailies capture needs Settings § Linked Notes' Dailies location; until one is
    // picked, ask for it instead of opening the editor, so nothing is ever written.
    val dailiesLocationSet by viewModel.dailiesLocationSet.collectAsStateWithLifecycle()
    if (template.kind == TemplateKind.DAILY && !dailiesLocationSet) {
        AlertDialog(
            onDismissRequest = onClose,
            containerColor = c.surface,
            modifier = Modifier.testTag("capture_dailies_location_not_set"),
            text = {
                com.rrajath.grove.ui.components.PromptLinkText(
                    prompt = stringResource(R.string.capture_dailies_location_not_set_prompt),
                    linkText = stringResource(R.string.dailies_location_settings_link),
                    onLink = { onOpenDailiesSettings?.invoke() },
                    fontSize = 14.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = onClose) {
                    Text(stringResource(R.string.action_ok), fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, color = c.accent)
                }
            },
        )
        return
    }

    val now = remember { LocalDateTime.now() }
    // The capture's org IDs: one per %id / %(id), and always one for a Roam node's
    // file :ID: (captureIdCount). Checking an ID against the vault queries the index,
    // which on a cold share or widget launch can be the first Room access, so the
    // editor doesn't wait for it: it renders on its first frame with provisional IDs
    // (unchecked newOrgId()s), and the allocator confirms them afterwards (claim). A
    // provisional ID the vault already uses (with random UUIDs, practically never)
    // maps to its replacement in idSwaps, which is applied to the buffer below and to
    // everything a save writes. Null until confirmed; saves wait for it (awaitIds).
    val idCount = remember(template) { template.captureIdCount() }
    val provisionalIds = remember(template) { List(idCount) { newOrgId() } }
    var confirmedIdSwaps by remember(template) {
        mutableStateOf(if (idCount == 0) emptyMap<String, String>() else null)
    }
    LaunchedEffect(template) {
        if (idCount > 0) confirmedIdSwaps = idSwaps(provisionalIds, app.orgIdAllocator.claim(provisionalIds))
    }
    val prompts = remember(template) {
        val body = if (template.isFilePerTarget) template.newFileTemplate else template.template
        PlaceholderExpander.prompts(body)
    }
    var promptValues by remember(template) { mutableStateOf<Map<String, String>?>(null) }

    if (prompts.isNotEmpty() && promptValues == null) {
        PromptDialog(
            prompts = prompts,
            onCancel = onClose,
            onDone = { promptValues = it },
        )
        return
    }
    val ids = provisionalIds

    val context = remember(template, promptValues, ids, share) {
        val body = if (template.isFilePerTarget) template.newFileTemplate else template.template
        // Only read the clipboard when the template actually uses %clipboard.
        // Android 13+ shows a system toast on every clipboard read, so reading
        // unconditionally would confuse users whose templates don't need it.
        val clipboardText =
            if (body.contains("%clipboard")) {
                // getClipEntry() has no real suspension point on Android (it's a
                // synchronous Binder call under the hood), so runBlocking here
                // just reads it inline instead of introducing an async gap that
                // could race with textState below reading a stale, clipboard-less
                // CaptureContext.
                runBlocking { clipboard.getClipEntry() }?.clipData?.let { data ->
                    if (data.itemCount > 0) data.getItemAt(0)?.text?.toString() else null
                } ?: ""
            } else {
                ""
            }
        CaptureContext(
            now = now,
            clipboard = clipboardText,
            sharedText = share?.text ?: "",
            sharedUrl = share?.url ?: "",
            promptValues = promptValues ?: emptyMap(),
            // Allocated once per capture, not regenerated on every expand() call.
            id = ids.firstOrNull().orEmpty(),
            extraIds = ids.drop(1),
        )
    }
    // The file :ID: a new Roam node is saved with, for what needs it before Save
    // (attachment dirs, the Read-mode preview): the provisional one until confirmed.
    val roamFileId = confirmedIdSwaps?.get(context.id) ?: context.id
    // A Roam draft never shows the file-level :PROPERTIES: drawer: the :ID: is
    // added by the view model on save, and any other properties the template's
    // drawer carries are held here and put back on top of the draft on save.
    val roamSplit = remember(template, context) {
        if (!template.isFilePerTarget) return@remember null
        // The title is never prompted for: it expands blank with the
        // cursor on it, and the user types it straight into the draft.
        val full = PlaceholderExpander.expand(template.newFileTemplate, context)
        RoamFileId.splitDrawer(full.text, full.cursorOffset)
    }
    val expanded = remember(template, context) {
        if (roamSplit != null) {
            ExpandedTemplate(roamSplit.second, roamSplit.third)
        } else {
            CaptureInserter.withHeadingStars(
                PlaceholderExpander.expand(template.template, context),
                template.location,
            )
        }
    }

    // An "under heading" template whose first line isn't a heading (e.g. a
    // `- [ ] %?` checklist item under "Shopping List") captures content into
    // that heading's body. The heading shows read-only above the field, and
    // the draft is body text, so the empty-heading guard doesn't apply.
    val bodyOnly = remember(template, expanded) {
        template.kind == TemplateKind.PLAIN && CaptureInserter.isBodyOnly(expanded.text, template.location)
    }
    // An "under heading" target's outline path for the target bar, and whether
    // the heading couldn't be found in the file, so the user is warned before
    // saving (the save would fail).
    var targetOutline by remember(template) { mutableStateOf<List<String>?>(null) }
    var targetHeadingMissing by remember(template) { mutableStateOf(false) }
    // The depth the entry's heading lands at, once the target heading is
    // found: the draft is re-leveled to it (see below) so its stars match
    // the file, as a top/bottom-of-file or plain date tree draft's already do.
    var targetEntryLevel by remember(template) { mutableStateOf<Int?>(null) }
    LaunchedEffect(template) {
        val location = template.location
        val hasHeading = location is TargetLocation.UnderHeading ||
            (location is TargetLocation.Datetree && location.hasHeading)
        if (template.kind != TemplateKind.PLAIN || !hasHeading) return@LaunchedEffect
        val info = viewModel.loadTargetInfo(template)
        targetOutline = info?.outline
        targetHeadingMissing = info == null
        targetEntryLevel = info?.entryLevel
    }

    /** [text]'s preamble (`#+KEY:` lines) head vs. everything after it --
     *  the same boundary CaptureViewModel.roamBody splits on when a Roam
     *  capture lands on an already-existing file. */
    fun roamBodySplit(text: String): Pair<String, String> = RoamHead.split(text, keywords)

    fun resolvedRoamPathFor(text: String): String? = FilePerTargetPath.resolve(template, text, now)

    var roamAppendState by remember(expanded) {
        mutableStateOf<RoamAppendState>(
            if (template.isFilePerTarget) RoamAppendState.Checking else RoamAppendState.New,
        )
    }
    LaunchedEffect(expanded) {
        if (!template.isFilePerTarget) return@LaunchedEffect
        val path = resolvedRoamPathFor(expanded.text)
        roamAppendState = if (path == null) {
            RoamAppendState.New
        } else {
            if (viewModel.roamFileExists(path)) RoamAppendState.ExistingFile(path) else RoamAppendState.New
        }
    }

    // For a continuation of an existing file, only the new body is editable
    // (the file's existing content isn't shown, just like a plain capture;
    // the target bar says it's an existing file), so the field starts
    // out holding just the body half of the fresh expansion, cursor re-based
    // into it.
    // A var so re-leveling the untouched draft to the target's depth (below)
    // moves the baseline with it and doesn't count as an edit.
    // A draft filled in from a share is content the user chose to keep, not a
    // blank form: its baseline is empty, so Back, the idle autosave and leaving
    // the app save it even when nothing was typed.
    var initialText by remember(expanded, roamAppendState) {
        mutableStateOf(
            if (share != null) {
                ""
            } else {
                (roamAppendState as? RoamAppendState.ExistingFile)?.let { roamBodySplit(expanded.text).second } ?: expanded.text
            }
        )
    }
    val textState = remember(expanded, roamAppendState) {
        val appendState = roamAppendState
        if (appendState is RoamAppendState.ExistingFile) {
            val (head, body) = roamBodySplit(expanded.text)
            val headOffset = if (head.isEmpty()) 0 else head.length + 1
            TextFieldState(body, TextRange((expanded.cursorOffset - headOffset).coerceIn(0, body.length)))
        } else {
            TextFieldState(expanded.text, TextRange(expanded.cursorOffset))
        }
    }
    // Snapshot-backed, so every keystroke recomposes the draft-dependent UI
    // (auto-save indicator, discard prompt) just as the old TextFieldValue did.
    // derivedStateOf so an unrelated recomposition (readMode, metadataOpen, …)
    // doesn't re-copy the whole buffer; only an actual text change does. Keyed
    // on textState itself: a Roam capture's Checking -> New/ExistingFile
    // transition recreates textState with a fresh TextFieldState (see its own
    // remember above), and an unkeyed derivedStateOf here would permanently
    // close over the original Checking-era instance -- silently orphaning
    // every keystroke into the field the user actually sees and edits.
    val draftText by remember(textState) { derivedStateOf { textState.text.toString() } }
    val openTimestampPicker = toolbarTimestampPicker(textState) { template?.name.orEmpty() }
    // Attachments. The buffer is a snippet bound for the target file, so the attach
    // dir and file links resolve against that file. A heading at the cursor owns the
    // files as in the note editor; with none, attach falls back to the target file on
    // disk. A new Roam node is the exception: its buffer is the whole new file, so its
    // own file-level :ID: owns them. The path is fixed when the field is created (the
    // Roam filename follows the title as it's typed); only its folder matters for the
    // :ID: dir, and links into a new Roam node are [[attachment:…]], not relative.
    val roamNewFile = template.isFilePerTarget && roamAppendState is RoamAppendState.New
    val attachTarget = remember(textState) {
        when (val appendState = roamAppendState) {
            is RoamAppendState.ExistingFile -> appendState.path
            RoamAppendState.Checking, RoamAppendState.New -> if (template.isFilePerTarget) {
                resolvedRoamPathFor(expanded.text)
                    ?: if (template.roamDirectory.isBlank()) "capture.org" else "${template.roamDirectory}/capture.org"
            } else {
                template.targetFile
            }
        }
    }
    // Owners this capture attached files to, so a :DIR: added, removed or changed
    // before Save moves those files (see AttachDirChange). The no-heading fallback's
    // owner is the target file on disk, which the snippet can't edit, so it's left out.
    var attachBaseline by remember(textState) { mutableStateOf(emptyList<AttachOwner>()) }
    val attach = rememberAttachController(
        textState, attachTarget, bufferReady = true,
        addDiskFileId = if (roamNewFile) null else viewModel::addFileId,
        // Resolve against the target file with the entry where Save puts it, so a
        // target heading's or the file's :DIR: is inherited. Roam nodes keep the
        // file as owner (an append isn't meant for the file's last heading).
        fileContext = if (template.isFilePerTarget) {
            null
        } else {
            {
                viewModel.attachFileContext(
                    template, textState.text.toString(), context.withIdSwaps(confirmedIdSwaps.orEmpty()), bodyOnly,
                )
            }
        },
        markDiskHeading = if (template.isFilePerTarget) null else viewModel::markAttachHeading,
        // The new node's :ID: is added on save (RoamFileId.withFileId), not shown in
        // the field, so attach must use that same ID rather than mint another one.
        pendingFileId = if (roamNewFile) roamFileId else null,
        onOwnerAttached = { owner ->
            if (owner !is AttachOwner.File || roamNewFile) attachBaseline = withAttachedOwner(attachBaseline, owner)
        },
    )
    var attachDirNotice by remember { mutableStateOf<Pair<List<AttachDirChange>, CaptureSavedEvent>?>(null) }
    var attachDirMoving by remember { mutableStateOf(false) }
    val attachDirScope = rememberCoroutineScope()
    /** The `:DIR:` moves the draft's text implies for owners this capture attached files to. */
    suspend fun pendingAttachDirChanges(): List<AttachDirChange> {
        if (attachBaseline.isEmpty()) return emptyList()
        return runCatching {
            var doc = OrgParser.parse(draftText)
            // A new Roam node gets its file :ID: on save, not in the field.
            val file = doc.fileOwner()
            if (roamNewFile && file.id == null && file.dirProperty == null) {
                doc = OrgParser.parse(OrgMutations.upsertFileProperty(doc, "ID", roamFileId))
            }
            app.attachDirMoves.detect(attachTarget, attachBaseline, doc)
        }.getOrDefault(emptyList())
    }
    LaunchedEffect(savedEvent) {
        val event = savedEvent ?: return@LaunchedEffect
        val changes = pendingAttachDirChanges()
        if (changes.isEmpty()) {
            savedEvent = null
            onSaved(event.saved)
        } else {
            attachDirNotice = changes to event
        }
    }
    attachDirNotice?.let { (changes, event) ->
        AttachDirNoticeDialog(changes, busy = attachDirMoving) {
            if (attachDirMoving) return@AttachDirNoticeDialog
            attachDirMoving = true
            attachDirScope.launch {
                val outcome = app.attachDirMoves.apply(changes)
                // A clash renamed a file (point the links at the new name), or a heading needs its new :ID:.
                if (outcome.editsText) {
                    viewModel.renameLinksAfterMove(event.roamFilePath ?: attachTarget, outcome)
                }
                attachDirNotice = null
                attachDirMoving = false
                savedEvent = null
                onSaved(event.saved)
            }
        }
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(roamAppendState) {
        if (roamAppendState !is RoamAppendState.Checking) focusRequester.requestFocus()
    }
    val scrollState = rememberScrollState()
    // Written from the field's onTextLayout; read only by KeepCursorClearOfBottom's flow.
    var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    KeepCursorClearOfBottom(textState, scrollState, { textLayout }, EditorBottomMarginLines)

    var showDiscardDialog by remember { mutableStateOf(false) }
    // The discard dialog's "Also delete attachments" box; starts checked, as in the notebook delete sheet.
    var deleteAttachmentsOnDiscard by remember { mutableStateOf(true) }
    var showEmptyHeadingAlert by remember { mutableStateOf(false) }
    var showEmptyTitleAlert by remember { mutableStateOf(false) }
    var metadataOpen by remember { mutableStateOf(false) }
    var readMode by remember { mutableStateOf(false) }
    val allTags by viewModel.allTags.collectAsStateWithLifecycle()

    // Inline auto-link suggestion strip -- same mechanism as EditNoteScreen,
    // gated on the Roam capture flow only.
    val roamSuggestionsActive = roamSuggestionsEnabled && template.isFilePerTarget
    LaunchedEffect(Unit) { if (roamSuggestionsActive) viewModel.loadAutoLinkIndex(template) }
    val autoLinkIndex by viewModel.autoLinkIndex.collectAsStateWithLifecycle()
    var autoLinkTrigger by remember { mutableStateOf<WordAtCursor?>(null) }
    var expandedChipKeys by remember(autoLinkTrigger?.range) { mutableStateOf(emptySet<String>()) }
    val autoLinkSuggestions = remember(autoLinkTrigger?.text, autoLinkIndex) {
        val idx = autoLinkIndex
        val word = autoLinkTrigger?.text
        if (idx == null || word == null) emptyList() else filterAutoLinkSuggestions(idx, word)
    }

    // Selection-triggered roam-node suggestions: parallel to the typing-triggered
    // auto-link strip above, but for a non-collapsed selection instead of a word
    // at a collapsed cursor. Gated the same way roamSuggestionsActive already gates
    // the typing-based strip.
    val coroutineScope = rememberCoroutineScope()
    val roamNodeTemplates by viewModel.roamNodeSuggestionTemplates.collectAsStateWithLifecycle()
    var roamNodeSelection by remember { mutableStateOf<Pair<String, TextRange>?>(null) }
    var roamNodeExpandedKeys by remember(roamNodeSelection?.second) { mutableStateOf(emptySet<String>()) }
    // One parse per draft change, shared by draftHeadline and the Read-mode
    // preview (each used to parse the draft on its own).
    val draftDoc = remember(draftText, keywords) { OrgParser.parse(draftText, keywords) }
    // Every Roam capture's file gets an :ID: on save (RoamFileId), so it's always
    // a linkable roam file; roamNodeSelection is only ever set for a Roam capture.
    val roamNodeSuggestionActive = roamNodeSelection != null && roamNodeTemplates.isNotEmpty()

    // Keyed on textState too: a Roam capture's Checking -> New/ExistingFile
    // transition (below) recreates textState with a fresh TextFieldState, same
    // as draftText's derivedStateOf above. Keying on roamSuggestionsActive alone
    // left this permanently watching the abandoned Checking-era instance,
    // so real keystrokes never reached it and the strip never had anything
    // to show.
    LaunchedEffect(roamSuggestionsActive, textState) {
        if (!roamSuggestionsActive) {
            autoLinkTrigger = null
            roamNodeSelection = null
            return@LaunchedEffect
        }
        snapshotFlow { textState.text.toString() to textState.selection }.collect { (text, selection) ->
            autoLinkTrigger = wordAtCursor(text, selection)?.takeIf { it.text.length >= 3 && !isInPreface(text, selection.start) }
            roamNodeSelection = selection.takeIf { !it.collapsed && !isInPreface(text, it.min) }
                ?.let { sel -> text.substring(sel.min, sel.max) to sel }
                ?.takeIf { (selected, _) -> !selected.contains('\n') }
        }
    }

    // `<q` / `<e` / `<s` block-template chip: every capture kind, no setting gate.
    val blockTrigger by rememberBlockTrigger(textState)
    val propertyKeyCounts by viewModel.propertyKeyCounts.collectAsStateWithLifecycle()
    val propertyKeyTrigger by rememberPropertyKeyTrigger(textState)
    val propertyKeySuggestions = rememberPropertyKeySuggestions(
        textState, propertyKeyTrigger, propertyKeyCounts, viewModel::loadPropertyKeyCounts,
    )

    // Outside a body-only capture the draft is a single heading (the template
    // or withHeadingStars above supplies its "* " line), so this is what the
    // metadata sheet and the read-mode preview both edit/render.
    val draftHeadline = draftDoc.headlines.firstOrNull()

    /** Metadata-sheet edits: parse the draft, apply an [OrgMutations] transform,
     *  write the result back into the field. No auto-archive path (unlike
     *  EditorViewModel.changeKeyword): the entry isn't saved anywhere yet, so
     *  marking it done has nothing to archive. */
    // The clock actions read and replace the draft after a suspend (and again
    // from the switch dialog), so they go through the field, not this frame's draftDoc.
    val currentKeywords by rememberUpdatedState(keywords)
    val readDraft = remember(textState) { { OrgParser.parse(textState.text.toString(), currentKeywords) } }
    val replaceDraft = remember(textState) {
        { from: String, to: String ->
            if (textState.text.toString() != from) {
                false
            } else {
                textState.applyEdit { tfv -> TextFieldValue(to, TextRange(tfv.selection.start.coerceAtMost(to.length))) }
                true
            }
        }
    }

    fun mutateDraft(block: (OrgDocument, OrgHeadline) -> String) {
        textState.applyEdit { tfv ->
            val doc = OrgParser.parse(tfv.text, keywords)
            val headline = doc.headlines.firstOrNull() ?: return@applyEdit null
            val newText = block(doc, headline)
            if (newText == tfv.text) null else TextFieldValue(newText, TextRange(tfv.selection.start.coerceAtMost(newText.length)))
        }
    }

    // Mirrors the note editor's auto-save indicator: a tappable save (floppy)
    // icon in the top bar, shown once the draft has been edited or saved at
    // least once. Green + tap-to-save-now while dirty; grey + tap-for-last-
    // saved-toast once clean, exactly like EditNoteScreen/EditRegionScreen.
    var lastAutoSavedAt by remember { mutableStateOf<LocalTime?>(null) }
    // Text as of the last auto-save, so dirty can be computed by comparison.
    var lastAutoSavedText by remember(expanded, roamAppendState) { mutableStateOf(initialText) }
    val dirty = draftText != lastAutoSavedText

    // Under a heading, the entry's depth is only known once the file loads:
    // re-level the draft then, so it shows (and the user types sub-headings
    // relative to) the stars it will be saved with. Saving re-levels the same
    // way, so this is display only. Body-only drafts have no heading to move.
    LaunchedEffect(targetEntryLevel, textState) {
        val level = targetEntryLevel ?: return@LaunchedEffect
        if (bodyOnly) return@LaunchedEffect
        val before = textState.text.toString()
        val untouched = before == initialText
        textState.applyEdit { tfv ->
            val out = CaptureInserter.relevelDraft(ExpandedTemplate(tfv.text, tfv.selection.start), level)
            if (out.text == tfv.text) null
            else TextFieldValue(out.text, TextRange(out.cursorOffset.coerceIn(0, out.text.length)))
        }
        val after = textState.text.toString()
        if (untouched && after != before) {
            initialText = after
            if (lastAutoSavedText == before) lastAutoSavedText = after
        }
    }
    // A provisional ID the allocator replaced: swap it in the field (keeping the
    // cursor) and in the dirty/discard baselines, so the swap reads as no edit.
    // Keyed on textState too: a Roam capture's Checking -> New/ExistingFile
    // transition rebuilds the field from the provisional expansion.
    LaunchedEffect(confirmedIdSwaps, textState) {
        val swaps = confirmedIdSwaps ?: return@LaunchedEffect
        if (swaps.isEmpty()) return@LaunchedEffect
        textState.applyEdit { tfv ->
            swapIdsKeepingSelection(tfv.text, tfv.selection, swaps)?.let { (text, selection) -> TextFieldValue(text, selection) }
        }
        initialText = initialText.withIdSwaps(swaps)
        lastAutoSavedText = lastAutoSavedText.withIdSwaps(swaps)
    }
    val toastContext = LocalContext.current
    val resources = LocalResources.current

    /**
     * The Roam node's target file. A continuation of an already-existing file
     * keeps the path resolved once at capture start ([RoamAppendState]); a
     * brand-new node keeps recomputing from the draft's live `#+title:` line
     * (same `now` the rest of the draft's timestamps use, so a `%<...>`
     * filename pattern doesn't drift while the user is still typing). Null
     * when the title is blank/missing, or the existence check hasn't landed yet.
     */
    /** Runs [save] once the provisional IDs are confirmed: at once, nearly always. */
    fun awaitIds(save: () -> Unit) {
        if (confirmedIdSwaps != null) save()
        else coroutineScope.launch {
            snapshotFlow { confirmedIdSwaps }.first { it != null }
            save()
        }
    }

    /** [text] with confirmed IDs, in case the buffer swap above hasn't run yet. */
    fun savedText(text: String): String = text.withIdSwaps(confirmedIdSwaps.orEmpty())

    /** [context] with confirmed IDs: a Roam node's file :ID: comes from it at save. */
    fun savedContext(): CaptureContext = context.withIdSwaps(confirmedIdSwaps.orEmpty())

    /** What the view model writes for a Roam capture: a new file's draft with the
     *  template's hidden non-ID drawer properties back on top, or just the body. */
    fun roamSaveText(): String = savedText(
        if (roamAppendState is RoamAppendState.ExistingFile) draftText
        else RoamFileId.joinDrawer(roamSplit?.first.orEmpty(), draftText),
    )

    fun resolvedRoamPath(): String? = when (val appendState = roamAppendState) {
        is RoamAppendState.ExistingFile -> appendState.path
        RoamAppendState.Checking -> null
        RoamAppendState.New -> resolvedRoamPathFor(draftText)
    }

    // Links are relative to the file Save writes; a Roam draft with no title yet has
    // no file name, but attachTarget's folder is already the right one.
    val openLinkPicker = toolbarLinkPicker(viewModel.linkPicker, textState) {
        (if (template.isFilePerTarget) resolvedRoamPath() else null) ?: attachTarget
    }

    /** Immediate autosave, used by the idle timer and by tapping the dirty save icon. */
    fun saveNow() = awaitIds {
        if (template.isFilePerTarget) {
            resolvedRoamPath()?.let { path ->
                viewModel.autosaveRoam(path, roamSaveText(), savedContext(), template)
                lastAutoSavedAt = LocalTime.now()
                lastAutoSavedText = draftText
            }
        } else if (bodyOnly) {
            if (draftText.isNotBlank()) {
                viewModel.autosave(template, savedText(draftText), savedContext(), bodyOnly = true)
                lastAutoSavedAt = LocalTime.now()
                lastAutoSavedText = draftText
            }
        } else if (!CaptureInserter.hasBlankHeading(draftText)) {
            viewModel.autosave(template, savedText(draftText), savedContext())
            lastAutoSavedAt = LocalTime.now()
            lastAutoSavedText = draftText
        }
    }

    fun tryClose() {
        if (draftText != initialText || attach.hasSessionAttachments) showDiscardDialog = true else onClose()
    }

    /**
     * [deleteAttachments]: also delete the files attached during this capture
     * (stopping a copy still running) and what the no-heading fallback added
     * on disk: the :ID: in the target file, or the :ID: and attachment tag in
     * the heading a body-only capture's text goes into. Queued after the draft removal (the
     * view model's draft lock is first come, first served).
     */
    fun discard(deleteAttachments: Boolean) {
        discarded = true
        if (template.isFilePerTarget) {
            resolvedRoamPath()?.let { viewModel.discardRoamDraft(it) }
        } else {
            viewModel.discardDraft(template)
        }
        if (deleteAttachments) {
            attach.addedDiskFileId?.let { viewModel.removeAddedFileId(attachTarget, it) }
            attach.addedDiskHeading?.let { viewModel.removeAddedHeadingMarks(attachTarget, it) }
            attach.discardSessionAttachments()
        }
        onClose()
    }

    // Idle auto-save: wait for a 5s pause in typing before persisting the
    // draft. A note with no heading yet (just the auto-inserted "* ") is
    // skipped rather than saved, the same blank-heading state that blocks
    // the explicit Save button in trySave() below, so autosave never writes
    // a heading-less entry the user hasn't confirmed.
    LaunchedEffect(draftText) {
        delay(5_000)
        // Not once Save went through (the attach-folder notice can keep the screen up),
        // nor after a discard (the screen stays composed while it animates out).
        if (dirty && savedEvent == null && !discarded) saveNow()
    }

    // The app going to the background: write what the idle timer hasn't yet, so
    // a process kill can't drop it. The activity's lifecycle, not this back-stack
    // entry's: closing the capture stops the entry too, right after a discard.
    // Same skips as the idle timer, read live (not `dirty`, which can lag a frame).
    val activity = LocalActivity.current as? LifecycleOwner
    if (activity != null) {
        LifecycleEventEffect(Lifecycle.Event.ON_STOP, lifecycleOwner = activity) {
            if (!discarded && savedEvent == null && draftText != lastAutoSavedText) saveNow()
        }
    }

    LaunchedEffect(flushRequests) {
        flushRequests?.collect {
            if (!discarded && savedEvent == null && draftText != lastAutoSavedText) saveNow()
        }
    }

    fun trySave() = awaitIds {
        if (template.isFilePerTarget) {
            val resolvedPath = resolvedRoamPath()
            if (resolvedPath == null) {
                showEmptyTitleAlert = true
            } else {
                viewModel.saveRoam(resolvedPath, roamSaveText(), savedContext(), template)
            }
        } else if (bodyOnly) {
            // A blank body is refused by the view model ("Nothing to save").
            viewModel.save(template, savedText(draftText), savedContext(), bodyOnly = true)
        } else if (CaptureInserter.hasBlankHeading(draftText)) {
            showEmptyHeadingAlert = true
        } else {
            viewModel.save(template, savedText(draftText), savedContext())
        }
    }

    /**
     * System back keeps the capture, unlike the close button: an untouched draft
     * just closes (dropping any autosave of it); one with text the idle autosave
     * hasn't written yet, or a `:DIR:` edit whose files haven't moved, goes
     * through Save (blank-heading alert, attach-folder notice, then onSaved);
     * an already autosaved one closes as is. Only a copy still running asks
     * first: its links aren't in the draft yet.
     */
    var leaving by remember { mutableStateOf(false) }
    fun leaveOnBack() {
        if (leaving || savedEvent != null || saveState is SaveState.Saving) return
        when {
            attach.isCopying -> showDiscardDialog = true
            draftText == initialText ->
                if (attach.hasSessionAttachments) showDiscardDialog = true else discard(deleteAttachments = false)
            // Not `dirty`: that val is from the last composition and can lag the buffer.
            draftText != lastAutoSavedText -> trySave()
            else -> {
                leaving = true
                coroutineScope.launch {
                    val moves = pendingAttachDirChanges()
                    leaving = false
                    if (moves.isEmpty()) onClose() else trySave()
                }
            }
        }
    }
    BackHandler { leaveOnBack() }

    Scaffold(
        containerColor = c.bg,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            GroveTopBar(
                leading = {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = ::tryClose)
                            .padding(12.dp),
                    ) {
                        Text("×", fontFamily = PlexSans, fontSize = 22.sp, color = c.ink)
                    }
                    if (dirty || lastAutoSavedAt != null) {
                        Icon(
                            Icons.Outlined.Save,
                            contentDescription = stringResource(if (dirty) R.string.read_unsaved_save else R.string.capture_saved),
                            tint = if (dirty) c.green else c.ink3,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    if (dirty) {
                                        saveNow()
                                    } else {
                                        val formatted = lastAutoSavedAt?.let(AutoSaveTimestamp::format)
                                        Toast.makeText(
                                            toastContext,
                                            resources.getString(R.string.capture_autosaved_at, formatted),
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                }
                                .padding(10.dp),
                        )
                    }
                },
                title = {
                    Text(
                        template.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = c.ink,
                    )
                },
                actions = {
                    // The metadata sheet edits keyword/priority/tags/planning on the
                    // draft's single headline, which a Roam-node draft doesn't have
                    // (it starts headline-less: file-level :PROPERTIES:/#+title: plus
                    // body). Hidden for that kind rather than shown-but-inert, and for
                    // a body-only capture, whose heading already exists in the file.
                    if (!template.isFilePerTarget && !bodyOnly) {
                        IconGlyph("☰", onClick = { metadataOpen = true })
                    }
                    ReadEditToggle(isEditing = !readMode, onToggle = { readMode = !readMode })
                },
            )
        },
    ) { padding ->
        // ime.getBottom > 0 tracks the live keyboard height, unlike isImeVisible's
        // visibility flag, which can get stuck true after a gesture-dismiss that
        // leaves the field focused.
        val imeVisible by rememberImeVisible()
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                // union (not sum) of nav-bar and ime bottom insets: the ime inset
                // already spans down to the screen edge when the keyboard is up,
                // so adding navigationBarsPadding on top double-counted it and
                // left a gap above the keyboard.
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime).only(WindowInsetsSides.Bottom)),
        ) {
            val roamPath = remember(draftText, roamAppendState) {
                if (template.isFilePerTarget) resolvedRoamPath() else null
            }
            CaptureTargetBar(
                template = template,
                today = now.toLocalDate(),
                targetOutline = targetOutline,
                targetHeadingMissing = targetHeadingMissing,
                bodyOnly = bodyOnly,
                roamPath = roamPath,
                roamFileExists = roamAppendState is RoamAppendState.ExistingFile,
            )
            (saveState as? SaveState.Failed)?.let { failed ->
                Text(
                    failed.message.asString(),
                    fontFamily = PlexSans, fontSize = 13.sp, color = c.red,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
                )
            }
            // The suggestion slot: there for every capture kind whenever the keyboard
            // is up, chips or not and whichever providers are on (the Roam ones only
            // ever fill it for a Roam capture).
            val slotShown = roamAppendState !is RoamAppendState.Checking &&
                (imeVisible || roamNodeSuggestionActive)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (readMode) {
                  // Inline images and attachment chips, resolved against the target file.
                  // A new Roam node's :ID: only lands on save, so the preview sees it added.
                  val previewDoc = remember(draftDoc, roamNewFile) {
                      if (roamNewFile) OrgParser.parse(RoamFileId.withFileId(draftText, roamFileId), keywords) else draftDoc
                  }
                  val previewHeadline = previewDoc.headlines.firstOrNull()
                  ProvideAttachmentRendering(
                    orgFile = attachTarget,
                    doc = previewDoc,
                    preferLines = null,
                    openTarget = {},
                    toast = attach::showToast,
                    openImage = onOpenImage,
                  ) {
                    if (bodyOnly) {
                        DraftIntroPreview(
                            doc = previewDoc,
                            showTitle = false,
                            modifier = Modifier.fillMaxSize().padding(bottom = 80.dp),
                        )
                    } else if (previewHeadline != null) {
                        DraftPreview(
                            doc = previewDoc,
                            headline = previewHeadline,
                            modifier = Modifier.fillMaxSize().padding(bottom = 80.dp),
                        )
                    } else {
                        // A Roam-node draft starts headline-less (#+title: plus
                        // body, no leading "* " yet), so
                        // there's no OrgHeadline for DraftPreview to key off of.
                        DraftIntroPreview(
                            doc = previewDoc,
                            modifier = Modifier.fillMaxSize().padding(bottom = 80.dp),
                        )
                    }
                  }
                } else if (roamAppendState !is RoamAppendState.Checking) {
                    ContentFontScale(editModeFontSize) {
                        // The field owns its own vertical scrolling (rather than
                        // being wrapped in Modifier.verticalScroll): that is what
                        // lets Compose auto-scroll while a selection handle is
                        // dragged past the top or bottom edge, and keeps the cursor
                        // visible when the keyboard shrinks the viewport.
                        Column(Modifier.fillMaxSize()) {
                            if (targetHeadingMissing) {
                                TargetHeadingMissingWarning(template.targetFile)
                            }
                            BasicTextField(
                                state = textState,
                                inputTransformation = remember(keywords, capitalizeHeadings) {
                                    orgInputTransformation(keywords, capitalizeHeadings)
                                },
                                outputTransformation = remember(c, keywords) {
                                    OrgSyntaxHighlight(c, keywords, trailingBlankLines = EditorBottomMarginLines)
                                },
                                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                                lineLimits = TextFieldLineLimits.MultiLine(),
                                textStyle = TextStyle(
                                    fontFamily = PlexMono, fontSize = 14.sp,
                                    lineHeight = 1.9.em, color = c.ink,
                                    textDirection = EditorTextDirection,
                                ),
                                cursorBrush = SolidColor(c.accent),
                                onTextLayout = { getResult -> textLayout = getResult() },
                                scrollState = scrollState,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    // Scrolls away like Read mode's top contentPadding.
                                    .scrollAwareTopInset(scrollState, 20.dp)
                                    // Clears the floating Save button; while the
                                    // suggestion strip shows (Save inside it), exactly
                                    // the strip, so no gap opens above its hairline.
                                    .padding(
                                        start = 20.dp, end = 20.dp,
                                        bottom = if (slotShown) SuggestionSlotHeight else 80.dp,
                                    )
                                    .currentLineHighlight(highlightCurrentLine, textState, scrollState, { textLayout }, bleed = 20.dp)
                                    .testTag("capture_body_field")
                                    .focusRequester(focusRequester),
                            )
                        }
                    }
                }
                // Save: one button for both states, so it morphs (size, corners, shadow,
                // label) instead of swapping. Keyboard down it is a 54dp FAB floating
                // bottom-right; keyboard up it shrinks to the compact 36dp form drawn over
                // the strip's trailing slot, which only reserves its width. Stays available
                // in Read mode too, so a metadata-only capture (state/dates/tags set from
                // the sheet, no further typing) can be saved without switching to Edit.
                val density = LocalDensity.current
                var saveWidth by remember { mutableStateOf(0.dp) }
                // Lift from the row's bottom edge: 16dp when floating, or the inset that
                // centres the 36dp button in the 50dp strip.
                val saveLift by animateDpAsState(
                    if (slotShown) (SuggestionSlotHeight - 36.dp) / 2 else 16.dp,
                    tween(EditorFabMorphMillis),
                    label = "saveLift",
                )
                // The strip sits flush on the toolbar; without it, Save floats on its own
                // (above the keyboard while it's up, since the column is ime-padded).
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth(),
                ) {
                    if (slotShown) {
                        SuggestionSlot(
                            Modifier.align(Alignment.BottomStart),
                            trailing = { Spacer(Modifier.width(saveWidth)) },
                        ) {
                            // Link and block chips only while typing: with the keyboard down they'd just cover the draft.
                            val block = blockTrigger
                            val keyTrigger = propertyKeyTrigger
                            // Inside a drawer, a typed `:PRO` is a key, not a new drawer.
                            if (imeVisible && keyTrigger != null && propertyKeySuggestions.isNotEmpty()) {
                                PropertyKeySuggestionStrip(
                                    keys = propertyKeySuggestions,
                                    onPick = { key -> textState.applyPropertyKey(keyTrigger, key) },
                                    modifier = Modifier.align(Alignment.CenterStart),
                                )
                            } else if (imeVisible && block != null && keyTrigger == null) {
                                BlockTemplateSuggestionStrip(
                                    template = block.template,
                                    onPick = { textState.applyBlockTemplate(block) },
                                    modifier = Modifier.align(Alignment.CenterStart),
                                )
                            } else if (imeVisible && autoLinkSuggestions.isNotEmpty()) {
                                AutoLinkSuggestionStrip(
                                    suggestions = autoLinkSuggestions,
                                    expandedKeys = expandedChipKeys,
                                    onToggleExpand = { key -> expandedChipKeys = expandedChipKeys + key },
                                    onPick = { suggestion ->
                                        val range = autoLinkTrigger?.range ?: return@AutoLinkSuggestionStrip
                                        val linkText = formatAutoLinkInsertion(suggestion)
                                        textState.edit {
                                            replace(range.start, range.end, linkText)
                                            selection = TextRange(range.start + linkText.length)
                                        }
                                        autoLinkTrigger = null
                                    },
                                    modifier = Modifier.align(Alignment.CenterStart),
                                )
                            } else if (roamNodeSuggestionActive) {
                                // Unlike link chips, not tied to the keyboard: a long-press
                                // selection is often made with it down, and the strip sits in
                                // the field's bottom clearance either way.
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
                                            val result = viewModel.createOrLinkRoamNode(template, selectedText)
                                            if (result == null) return@launch
                                            val lo = selectedRange.min.coerceIn(0, textState.text.length)
                                            val hi = selectedRange.max.coerceIn(lo, textState.text.length)
                                            val linkText = result.formatLink()
                                            textState.edit {
                                                replace(lo, hi, linkText)
                                                selection = TextRange(lo + linkText.length)
                                            }
                                            val message = when (result) {
                                                is RoamNodeResult.Linked ->
                                                    resources.getString(R.string.capture_roam_linked, result.title)
                                                is RoamNodeResult.Created ->
                                                    resources.getString(R.string.capture_roam_created, result.title)
                                            }
                                            Toast.makeText(toastContext, message, Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    modifier = Modifier.align(Alignment.CenterStart),
                                )
                            }
                        }
                    }
                    CaptureSaveButton(
                        compact = slotShown,
                        saving = saveState is SaveState.Saving,
                        enabled = saveState !is SaveState.Saving && roamAppendState !is RoamAppendState.Checking,
                        onClick = { trySave() },
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 16.dp)
                            .offset { IntOffset(0, -saveLift.roundToPx()) }
                            // Only the compact width matters: that is what the strip reserves.
                            .onSizeChanged { if (slotShown) saveWidth = with(density) { it.width.toDp() } },
                    )
                }
                // Keyboard down, the progress snackbar clears the floating 54dp Save FAB
                // (16dp off the bottom); keyboard up, it floats above the suggestion strip.
                AttachOverlays(attach, bottomInset = if (slotShown) SuggestionSlotHeight else 70.dp)
            }
            if (!readMode && imeVisible) EditorToolbar(
                // Not while a Roam capture is still checking whether its file exists:
                // the field is about to be replaced.
                onLinkLongPress = if (roamAppendState is RoamAppendState.Checking) null else openLinkPicker,
                onTimestampLongPress = openTimestampPicker,
                onWrap = { marker -> textState.applyEdit { wrapSelection(it, marker) } },
                onInsert = { snippet -> textState.applyEdit { insertAtCursor(it, snippet) } },
                onLink = { textState.applyToolbarLink(clipboard) },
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
                // Not while checking, as for the link picker above.
                onAttach = if (roamAppendState is RoamAppendState.Checking) null else {
                    {
                        keyboard?.hide()
                        attach.open()
                    }
                },
            )
        }
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            containerColor = c.surface,
            title = {
                Text(
                    stringResource(R.string.editor_discard_blank_title),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp, color = c.ink,
                )
            },
            text = {
                Column {
                    Text(
                        stringResource(R.string.capture_discard_body),
                        fontFamily = PlexSans, fontSize = 14.sp, color = c.ink2,
                    )
                    if (attach.hasSessionAttachments) {
                        DeleteAttachmentsCheckbox(
                            checked = deleteAttachmentsOnDiscard,
                            detail = captureAttachmentsDetail(
                                LocalResources.current,
                                attach.addedFiles.size,
                                addedTo = attach.addedDiskFileId?.let { attachTarget.substringAfterLast('/') }
                                    ?: attach.addedDiskHeading?.title,
                                idAdded = attach.addedDiskFileId != null || attach.addedDiskHeading?.marks?.id != null,
                                tagAdded = attach.addedDiskHeading?.marks?.tag,
                            ),
                        ) { deleteAttachmentsOnDiscard = it }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showDiscardDialog = false
                    trySave()
                }) {
                    Text(stringResource(R.string.action_save), color = c.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showDiscardDialog = false
                    discard(deleteAttachments = attach.hasSessionAttachments && deleteAttachmentsOnDiscard)
                }) {
                    Text(stringResource(R.string.action_discard), color = c.red)
                }
            },
        )
    }

    if (showEmptyHeadingAlert) {
        AlertDialog(
            onDismissRequest = { showEmptyHeadingAlert = false },
            containerColor = c.surface,
            title = {
                Text(
                    stringResource(R.string.capture_add_heading_title),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp, color = c.ink,
                )
            },
            text = {
                Text(
                    stringResource(R.string.capture_add_heading_body),
                    fontFamily = PlexSans, fontSize = 14.sp, color = c.ink2,
                )
            },
            confirmButton = {
                TextButton(onClick = { showEmptyHeadingAlert = false }) {
                    Text(stringResource(R.string.action_ok), color = c.accent, fontWeight = FontWeight.SemiBold)
                }
            },
        )
    }

    if (showEmptyTitleAlert) {
        AlertDialog(
            onDismissRequest = { showEmptyTitleAlert = false },
            containerColor = c.surface,
            title = {
                Text(
                    stringResource(R.string.capture_add_title_title),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp, color = c.ink,
                )
            },
            text = {
                Text(
                    stringResource(R.string.capture_add_title_body),
                    fontFamily = PlexSans, fontSize = 14.sp, color = c.ink2,
                )
            },
            confirmButton = {
                TextButton(onClick = { showEmptyTitleAlert = false }) {
                    Text(stringResource(R.string.action_ok), color = c.accent, fontWeight = FontWeight.SemiBold)
                }
            },
        )
    }

    if (metadataOpen) {
        MetadataSheet(
            headline = draftHeadline,
            keywords = keywords,
            allTags = allTags,
            onChangeKeyword = { kw ->
                mutateDraft { d, h -> OrgMutations.changeKeyword(d, h, kw, d.keywords, LocalDateTime.now()) }
            },
            onSetPriority = { p -> mutateDraft { d, h -> OrgMutations.setPriority(d, h, p) } },
            onSetTags = { tags -> mutateDraft { d, h -> OrgMutations.setTags(d, h, tags) } },
            onSetPlanningDates = { dates ->
                mutateDraft { d, h -> OrgMutations.setPlanningAndActiveTimestamps(d, h, dates) }
            },
            onAddNote = { note ->
                val stamp = LocalDateTime.now().let {
                    OrgTimestamp(it.toLocalDate(), time = it.toLocalTime().withSecond(0).withNano(0), active = false)
                }
                mutateDraft { d, h -> OrgMutations.appendLogbookNote(d, h, note.trim(), stamp) }
            },
            onGenerateId = {
                coroutineScope.launch {
                    val id = app.orgIdAllocator.next()
                    mutateDraft { d, h -> OrgMutations.upsertProperty(d, h, "ID", id) }
                }
            },
            onRefile = {},
            showRefile = false,
            onIdCopied = {
                Toast.makeText(
                    toastContext,
                    R.string.metadata_toast_org_id_copied,
                    Toast.LENGTH_SHORT,
                ).show()
            },
            clock = if (!viewModel.clocking) ClockControl.Hidden else ClockControl.of(
                draftDoc, draftHeadline,
                onIn = { viewModel.clockInDraft(readDraft, replaceDraft) },
                onOut = { viewModel.clockOutDraft(readDraft, replaceDraft) },
                onCancel = { viewModel.cancelClockDraft(readDraft, replaceDraft) },
            ),
            onDismiss = { metadataOpen = false },
        )
    }

    ClockDialogsHost(viewModel.clockActions)
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            Toast.makeText(toastContext, message.resolve(toastContext), Toast.LENGTH_SHORT).show()
        }
    }
}

/**
 * Read mode's inline preview (design spec §8 hamburger/read-edit toggle): a
 * lighter render of the draft than [com.rrajath.grove.ui.screens.ReadNoteScreen]'s
 * NoteContent, since a capture draft has no file/vault identity yet to
 * navigate from (links, checkbox-toggle-writes-to-disk, refile all assume a
 * saved note). Body lines get inline org markup via [annotateOrgInline]; block
 * structure (lists, tables, code blocks) renders as plain lines.
 */
@Composable
private fun DraftPreview(doc: OrgDocument, headline: OrgHeadline, modifier: Modifier = Modifier) {
    val c = MaterialTheme.grove
    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        val tags = doc.inheritedTags(headline)
        if (tags.isNotEmpty()) {
            Row {
                tags.forEach { tag ->
                    Pill(tag, fg = c.accent, bg = c.accentSoft, outline = true)
                    Spacer(Modifier.width(7.dp))
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            headline.keyword?.let { kw ->
                val (fg, bg) = if (doc.keywords.isDone(kw)) c.green to c.greenSoft else c.amber to c.amberSoft
                Pill(kw, fg = fg, bg = bg)
                Spacer(Modifier.width(8.dp))
            }
            headline.priority?.let { p ->
                Text(
                    "[#$p]", fontFamily = PlexMono, fontWeight = FontWeight.Bold,
                    fontSize = 12.sp, color = c.priorityColor(p),
                )
                Spacer(Modifier.width(8.dp))
            }
        }
        Text(
            annotateOrgInline(headline.title.ifBlank { stringResource(R.string.capture_no_heading_yet) }, c),
            fontFamily = PlexSerif, fontWeight = FontWeight.SemiBold,
            fontSize = 22.sp, color = if (headline.title.isBlank()) c.ink3 else c.ink, lineHeight = 1.3.em,
        )
        if (headline.planning.scheduled != null || headline.planning.deadline != null) {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                headline.planning.scheduled?.let {
                    Pill("SCHEDULED " + it.formatHuman(), fg = c.blue, bg = c.blueSoft)
                }
                headline.planning.deadline?.let {
                    Pill("DEADLINE " + it.formatHuman(), fg = c.red, bg = c.redSoft)
                }
            }
        }
        val body = doc.bodyOf(headline)
        if (body.any { it.isNotBlank() }) {
            Spacer(Modifier.height(16.dp))
            // The Read-mode block renderer, as in DraftIntroPreview, so attachment
            // images show inline and lists/tables render structured.
            SelectionContainer {
                Column {
                    BodyBlocks(
                        bodyLines = body,
                        lineOffset = headline.bodyStart,
                        onToggleCheckbox = { _, _ -> },
                        openTarget = {},
                        onLinkLongPress = { _, _, _ -> },
                        onEditAt = {},
                    )
                }
            }
        }
    }
}

/**
 * Read mode's inline preview for a headline-less draft: a Roam-node capture
 * expanded from `newFileTemplate` (file-level `:PROPERTIES:`/`#+title:` plus
 * body, no leading `* ` headline yet). Renders the `#+title:` in place of a
 * headline title, then the heading-less content -- what the app elsewhere
 * calls the "intro" (see [OrgDocument.introBody]) -- via [BodyBlocks], the
 * same block renderer [com.rrajath.grove.ui.screens.ReadNoteScreen] uses for
 * a saved file's intro, so lists/tables/code blocks render structured rather
 * than as plain lines. Links and checkboxes are inert here, same rationale as
 * [DraftPreview]: a capture draft has no file/vault identity yet to navigate
 * from or write a checkbox toggle to. Any headlines the user has since typed
 * into the draft render below the intro, in file order.
 */
@Composable
private fun DraftIntroPreview(doc: OrgDocument, modifier: Modifier = Modifier, showTitle: Boolean = true) {
    val c = MaterialTheme.grove
    val title = doc.fileTitle
    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        // A body-only capture hides the title: its heading already exists in the file.
        if (showTitle) {
            Text(
                annotateOrgInline(title?.takeIf { it.isNotBlank() } ?: stringResource(R.string.capture_no_title_yet), c),
                fontFamily = PlexSerif, fontWeight = FontWeight.SemiBold,
                fontSize = 22.sp,
                color = if (title.isNullOrBlank()) c.ink3 else c.ink,
                lineHeight = 1.3.em,
            )
        }
        if (doc.introBody.any { it.isNotBlank() }) {
            if (showTitle) Spacer(Modifier.height(16.dp))
            SelectionContainer {
                Column {
                    BodyBlocks(
                        bodyLines = doc.introBody,
                        lineOffset = doc.introStart,
                        onToggleCheckbox = { _, _ -> },
                        openTarget = {},
                        onLinkLongPress = { _, _, _ -> },
                        onEditAt = {},
                    )
                }
            }
        }
        doc.headlines.forEach { h ->
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                h.keyword?.let { kw ->
                    val (fg, bg) = if (doc.keywords.isDone(kw)) c.green to c.greenSoft else c.amber to c.amberSoft
                    Pill(kw, fg = fg, bg = bg)
                    Spacer(Modifier.width(8.dp))
                }
                h.priority?.let { p ->
                    Text(
                        "[#$p]", fontFamily = PlexMono, fontWeight = FontWeight.Bold,
                        fontSize = 12.sp, color = c.priorityColor(p),
                    )
                    Spacer(Modifier.width(8.dp))
                }
            }
            Text(
                annotateOrgInline(h.title, c),
                fontFamily = PlexSerif, fontWeight = FontWeight.SemiBold,
                fontSize = 18.sp, color = c.ink, lineHeight = 1.3.em,
            )
            val body = doc.bodyOf(h)
            if (body.any { it.isNotBlank() }) {
                Spacer(Modifier.height(8.dp))
                SelectionContainer {
                    Column {
                        BodyBlocks(
                            bodyLines = body,
                            lineOffset = h.bodyStart,
                            onToggleCheckbox = { _, _ -> },
                            openTarget = {},
                            onLinkLongPress = { _, _, _ -> },
                            onEditAt = {},
                        )
                    }
                }
            }
        }
    }
}

/**
 * Shown above a body-only capture's field when the target heading couldn't be
 * found in [targetFile], so the user learns before saving that the capture has
 * nowhere to go.
 */
@Composable
private fun TargetHeadingMissingWarning(targetFile: String) {
    val c = MaterialTheme.grove
    Text(
        stringResource(R.string.capture_heading_missing, targetFile),
        fontFamily = PlexSans, fontSize = 13.sp, color = c.red,
        modifier = Modifier.padding(start = 20.dp, top = 12.dp, end = 20.dp),
    )
}

/** Where the capture lands, below the top bar; datetree targets add the date trail and day chip. */
@Composable
private fun CaptureTargetBar(
    template: CaptureTemplate,
    today: LocalDate,
    /** Under-heading target's ancestors + the heading itself; null while loading or missing. */
    targetOutline: List<String>?,
    targetHeadingMissing: Boolean,
    bodyOnly: Boolean,
    /** Roam node: the resolved file path, or null until the draft has a title. */
    roamPath: String?,
    roamFileExists: Boolean,
) {
    val c = MaterialTheme.grove
    val location = template.location
    if (template.kind == TemplateKind.PLAIN && location is TargetLocation.Datetree) {
        DatetreeBreadcrumb(template, location, today, targetOutline, targetHeadingMissing)
        return
    }
    val label = buildAnnotatedString {
        val fileStyle = SpanStyle(color = c.accent, fontWeight = FontWeight.SemiBold)
        if (template.isFilePerTarget) {
            if (roamPath != null) {
                withStyle(fileStyle) { append(roamPath) }
            } else {
                if (template.roamDirectory.isNotBlank()) {
                    withStyle(fileStyle) { append(template.roamDirectory.trimEnd('/') + "/") }
                }
                withStyle(SpanStyle(color = c.ink3)) { append("…") }
            }
        } else {
            withStyle(fileStyle) { append(template.targetFile) }
            withStyle(SpanStyle(color = c.ink2)) {
                val headings = when {
                    targetOutline != null -> targetOutline
                    targetHeadingMissing && location is TargetLocation.UnderHeading ->
                        listOf(location.headingLabel.orEmpty())
                    else -> emptyList()
                }
                headings.forEach { append(" › "); append(StatisticsCookies.strip(it)) }
            }
        }
    }
    val (pill, pillFg, pillBg) = when {
        template.isFilePerTarget ->
            if (roamFileExists) Triple(R.string.capture_pill_existing, c.accent, c.accentSoft)
            else Triple(R.string.capture_pill_new_file, c.green, c.greenSoft)
        location is TargetLocation.UnderHeading -> when {
            targetHeadingMissing -> Triple(R.string.capture_pill_not_found, c.red, c.redSoft)
            bodyOnly -> Triple(R.string.capture_pill_under_heading, c.accent, c.accentSoft)
            location.appendLast -> Triple(R.string.capture_pill_last_child, c.accent, c.accentSoft)
            else -> Triple(R.string.capture_pill_first_child, c.accent, c.accentSoft)
        }
        location is TargetLocation.TopOfFile -> Triple(R.string.capture_pill_top_of_file, c.accent, c.accentSoft)
        else -> Triple(R.string.capture_pill_bottom_of_file, c.accent, c.accentSoft)
    }
    CaptureTargetBarFrame {
        // Middle-ellipsized so a long path keeps both the file and the target heading visible.
        Text(
            label,
            fontFamily = PlexMono, fontSize = 11.5.sp, color = c.ink2,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.MiddleEllipsis,
            modifier = Modifier.weight(1f).testTag("capture_target_path"),
        )
        Spacer(Modifier.width(8.dp))
        Pill(stringResource(pill), fg = pillFg, bg = pillBg)
    }
}

@Composable
private fun CaptureTargetBarFrame(content: @Composable RowScope.() -> Unit) {
    val c = MaterialTheme.grove
    Row(
        Modifier
            .fillMaxWidth()
            .background(c.surface)
            .border(1.dp, c.line)
            .padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun DatetreeBreadcrumb(
    template: CaptureTemplate,
    location: TargetLocation.Datetree,
    today: LocalDate,
    /** The "Inside heading" outline, ancestors first; null while loading or missing. */
    targetOutline: List<String>?,
    targetHeadingMissing: Boolean,
) {
    val c = MaterialTheme.grove
    val headings = when {
        !location.hasHeading -> emptyList()
        targetOutline != null -> targetOutline
        else -> listOfNotNull(location.path.lastOrNull() ?: location.id?.let { "#$it" })
    }
    // Year, then month or ISO week; the last node (day, or month for a month
    // tree) is the highlighted chip.
    val month = today.month.getDisplayName(java.time.format.TextStyle.FULL, orgLocale())
    val (branch, leaf) = when (location.treeType) {
        DatetreeType.DAY -> listOf(CaptureInserter.yearTitle(today), month) to
            "${OrgTimestamp.dayAbbrev(today)} ${today.dayOfMonth}"
        DatetreeType.WEEK -> listOf(
            today.get(IsoFields.WEEK_BASED_YEAR).toString(),
            "W%02d".format(today.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)),
        ) to "${OrgTimestamp.dayAbbrev(today)} ${today.dayOfMonth}"
        DatetreeType.MONTH -> listOf(CaptureInserter.yearTitle(today)) to month
    }
    CaptureTargetBarFrame {
        // The  t breadcrumb shares the row with the trailing pill; only the file
        // name and heading path may shrink (ellipsized), so nothing ever wraps vertically.
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                template.targetFile,
                fontFamily = PlexMono, fontWeight = FontWeight.SemiBold,
                fontSize = 11.5.sp, color = c.accent,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (headings.isNotEmpty()) {
                Text(
                    headings.joinToString(separator = " › ", prefix = " › ", transform = StatisticsCookies::strip),
                    fontFamily = PlexMono, fontSize = 11.5.sp, color = c.ink2,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            Text(
                branch.joinToString(separator = " › ", prefix = " › ", postfix = " › "),
                fontFamily = PlexMono, fontSize = 11.5.sp, color = c.ink2,
                maxLines = 1,
            )
            Box(
                Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(c.accentSoft)
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            ) {
                Text(
                    leaf,
                    fontFamily = PlexMono, fontSize = 11.5.sp, color = c.ink,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        if (targetHeadingMissing) Pill(stringResource(R.string.capture_pill_not_found), fg = c.red, bg = c.redSoft)
        else Pill(stringResource(R.string.capture_pill_auto_created), fg = c.green, bg = c.greenSoft)
    }
}

@Composable
private fun PromptDialog(
    prompts: List<String>,
    onCancel: () -> Unit,
    onDone: (Map<String, String>) -> Unit,
) {
    val c = MaterialTheme.grove
    var values by remember { mutableStateOf(prompts.associateWith { "" }) }
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = c.surface,
        title = {
            Text(
                prompts.singleOrNull() ?: stringResource(R.string.capture_prompt_fill_in),
                fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, color = c.ink,
            )
        },
        text = {
            Column {
                prompts.forEach { prompt ->
                    if (prompts.size > 1) {
                        Text(prompt, fontFamily = PlexSans, fontSize = 13.sp, color = c.ink2)
                    }
                    OutlinedTextField(
                        value = values[prompt].orEmpty(),
                        onValueChange = { values = values + (prompt to it) },
                        singleLine = true,
                        textStyle = TextStyle(fontFamily = PlexSans, color = c.ink),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onDone(values) }) {
                Text(stringResource(R.string.capture_prompt_continue), color = c.accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel), color = c.ink2) }
        },
    )
}

/**
 * Capture Editor's Save button. Floating (keyboard down) it is a 54dp FAB, 18dp
 * corners, accent shadow, like the other FABs; [compact] (inside the suggestion
 * strip) it is 36dp tall, 10dp corners, flat. Flipping [compact] morphs between
 * the two over [EditorFabMorphMillis], as EditorMenuFab does.
 */
@Composable
private fun CaptureSaveButton(
    compact: Boolean,
    saving: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = MaterialTheme.grove
    val t by animateFloatAsState(if (compact) 1f else 0f, tween(EditorFabMorphMillis), label = "saveMorph")
    val shape = RoundedCornerShape(lerp(18.dp, 10.dp, t))
    Box(
        modifier
            .height(lerp(54.dp, 36.dp, t))
            .shadow(
                elevation = lerp(10.dp, 0.dp, t),
                shape = shape,
                clip = false,
                ambientColor = c.accent,
                spotColor = c.accent,
            )
            .clip(shape)
            .background(c.accent)
            .clickable(enabled = enabled, onClick = onClick)
            .testTag("capture_save")
            .padding(horizontal = lerp(22.dp, 16.dp, t)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(if (saving) R.string.capture_saving else R.string.action_save),
            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
            fontSize = (15f - 1.5f * t).sp, color = c.accentInk,
        )
    }
}

/**
 * The discard dialog's checkbox detail: `2 files added in this capture`, plus
 * `, and the :ID: added to inbox.org` when the no-heading fallback gave the
 * target file one.
 */
/** A finished explicit save, waiting on the attach-dir check before the screen closes. */
private class CaptureSavedEvent(val saved: CaptureSaved) {
    val roamFilePath: String? get() = saved.filePath.takeIf { saved.roam }
}

/**
 * A finished capture save: the file written, whether it's a Roam (file-per-target) node,
 * and whether the ignore rules hide it.
 */
data class CaptureSaved(val filePath: String, val roam: Boolean, val ignored: Boolean) {
    /**
     * The file the app-level "Saved" snackbar names, or null for none: Roam captures always
     * get one (with Visit); other captures close silently unless the file is ignored, so
     * the user learns it won't show in the app.
     */
    val snackFilePath: String? get() = filePath.takeIf { roam || ignored }
}

/** The discard checkbox's detail: the files, plus the `:ID:` and/or attachment tag added to [addedTo] on disk. */
internal fun captureAttachmentsDetail(
    res: Resources,
    fileCount: Int,
    addedTo: String?,
    idAdded: Boolean,
    tagAdded: String?,
): String {
    val files = if (fileCount == 0) {
        res.getString(R.string.capture_attach_still_copying)
    } else {
        res.getQuantityString(R.plurals.capture_attach_files_added, fileCount, fileCount)
    }
    val id = ":ID:".takeIf { idAdded } // i18n: org property name
    val tag = tagAdded?.let { res.getString(R.string.capture_attach_mark_tag, ":$it:") }
    val marks = when {
        id != null && tag != null -> res.getString(R.string.capture_attach_marks_both, id, tag)
        else -> id ?: tag
    }
    return if (addedTo == null || marks == null) files else res.getString(R.string.capture_attach_marks_added, files, marks, addedTo)
}
