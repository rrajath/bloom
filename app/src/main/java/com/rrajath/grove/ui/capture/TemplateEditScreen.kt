package com.rrajath.grove.ui.capture

import android.content.ClipData
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rrajath.grove.R
import com.rrajath.grove.capture.CaptureInserter
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.DatetreeType
import com.rrajath.grove.capture.FilenamePattern
import com.rrajath.grove.capture.FilenameValidation
import com.rrajath.grove.capture.PlaceholderExpander
import com.rrajath.grove.capture.RoamFileId
import com.rrajath.grove.capture.ShortcutSyncer
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.capture.TemplateKind
import com.rrajath.grove.capture.blank
import com.rrajath.grove.capture.dailiesPatternMismatch
import com.rrajath.grove.capture.orgCaptureTarget
import com.rrajath.grove.capture.templateSlug
import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.org.StatisticsCookies
import com.rrajath.grove.ui.components.ChangeIconColorDialog
import com.rrajath.grove.ui.components.DirectoryField
import com.rrajath.grove.ui.components.GroveTopBar
import com.rrajath.grove.ui.components.HeadingTag
import com.rrajath.grove.ui.components.MonogramTile
import com.rrajath.grove.ui.components.NotebookFileField
import com.rrajath.grove.ui.components.monogramLetter
import com.rrajath.grove.ui.components.nameHashPaletteKey
import com.rrajath.grove.ui.nav.DeepLinks
import com.rrajath.grove.ui.newbadge.MarkNewFeatureSeen
import com.rrajath.grove.ui.newbadge.NewAnchors
import com.rrajath.grove.ui.newbadge.NewDot
import com.rrajath.grove.ui.screens.RefileSheet
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.resolveFor
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.util.asString
import com.rrajath.grove.ui.util.backArrowGlyph
import com.rrajath.grove.ui.vault.RefileUiState
import com.rrajath.grove.ui.vault.fileHeadingSearchIndex
import com.rrajath.grove.ui.vault.headlineAtLine
import com.rrajath.grove.ui.vault.withSearchHit
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate

private val LOCATION_OPTIONS = listOf(
    R.string.template_insert_top,
    R.string.template_insert_bottom,
    R.string.template_insert_under_heading,
    R.string.template_insert_datetree,
)

/** A Dailies template's "Insert at" options: the first two of [LOCATION_OPTIONS], same indices. */
private val DAILY_LOCATION_OPTIONS = LOCATION_OPTIONS.take(2)

/** Which "Insert at" field the file-scoped heading picker sheet is filling. */
private enum class HeadingPickerFor { UNDER_HEADING, DATETREE }

private fun locationIndex(location: TargetLocation): Int = when (location) {
    is TargetLocation.TopOfFile -> 0
    is TargetLocation.BottomOfFile -> 1
    is TargetLocation.UnderHeading -> 2
    is TargetLocation.Datetree -> 3
}

/** Chips inserted at the cursor of the "File name pattern" field on tap: (label shown, text inserted). */
private val FILENAME_PATTERN_CHIPS = listOf(
    "%<%Y%m%d%H%M%S>" to "%<%Y%m%d%H%M%S>",
    "%<%Y-%m-%d>" to "%<%Y-%m-%d>",
    "%(slug)" to "%(slug)",
)

/** A Dailies template's pattern chips: date parts only, no time or slug (see FilenamePattern.dailyErrorFor). */
private val DAILY_PATTERN_CHIPS = listOf(
    "%<%Y-%m-%d>" to "%<%Y-%m-%d>",
    "%<%Y%m%d>" to "%<%Y%m%d>",
)

/** Chips inserted at the cursor of the "New file template" field on tap: (label shown, text inserted). */
private val NEW_FILE_TEMPLATE_CHIPS = listOf(
    "#+title:" to "#+title: ",
    "#+filetags:" to "#+filetags: ",
    "%?" to "%?",
)

/**
 * Template editor (design spec / PRD §7.6). templateId "new" creates a template of
 * [newKind], the section whose "+ Add" opened the editor. A template's kind never
 * changes here: an org template shows the target file fields, a Roam node or Dailies
 * template the file-per-target ones. [dailiesDirectory] is Settings' Dailies location as a
 * full vault path (null while it isn't set), shown read-only for a Dailies template. A Roam node template's folder
 * is relative to [linkedNotesFolder], so its field lists only that folder's subfolders.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TemplateEditScreen(
    templateId: String,
    onBack: () -> Unit,
    newKind: TemplateKind = TemplateKind.PLAIN,
    dailiesDirectory: String? = "",
    /** The linked notes folder, vault-relative ("" = whole vault). */
    linkedNotesFolder: String = "",
    viewModel: TemplatesViewModel = viewModel(factory = TemplatesViewModel.Factory),
) {
    val c = MaterialTheme.grove
    val focusManager = LocalFocusManager.current
    // A focused OutlinedTextField's cursor/selection handle renders in its own Popup, which
    // isn't part of this screen's exit transition — without clearing focus first, it hangs in
    // place over the previous screen while this composable fades out from under it.
    val leave: () -> Unit = { focusManager.clearFocus(force = true); onBack() }
    val templates by viewModel.templates.collectAsStateWithLifecycle()
    val notebooks by viewModel.notebooks.collectAsStateWithLifecycle()
    val directories by viewModel.directories.collectAsStateWithLifecycle()
    val existing = templates.firstOrNull { it.id == templateId }
    // Fixed for this editor session so the monogram colour stays stable while the
    // name is still being typed, and so a new template's id matches what is saved.
    val editingId = remember(existing) { existing?.id ?: viewModel.newId() }
    // What a new template starts from; an existing one's own values win below.
    val blank = remember(editingId, newKind) { CaptureTemplate.blank(editingId, newKind) }

    var name by remember(existing) { mutableStateOf(existing?.name ?: "") }
    var colorKey by remember(existing) { mutableStateOf(existing?.color) }
    var showColorDialog by remember { mutableStateOf(false) }
    // Fixed: set by the "+ Add" that created the template, never edited.
    val kind = existing?.kind ?: newKind
    var targetFile by remember(existing) { mutableStateOf(existing?.targetFile ?: blank.targetFile) }
    val targetFileError = FilenameValidation.errorFor(targetFile)
    var locationIdx by remember(existing) {
        val idx = existing?.location?.let { locationIndex(it) } ?: 1
        // A Dailies template only offers Top / Bottom of file.
        mutableIntStateOf(if (kind == TemplateKind.DAILY) idx.coerceAtMost(DAILY_LOCATION_OPTIONS.lastIndex) else idx)
    }
    // The picked "Under heading" target: the heading's ID (when it has one) plus
    // its outline path. Null until a heading is picked. An older template's
    // title / CUSTOM_ID target is kept as it was until a heading is re-picked.
    var underHeading by remember(existing) {
        mutableStateOf((existing?.location as? TargetLocation.UnderHeading)?.takeIf { it.headingLabel != null })
    }
    // Date tree settings, kept while another "Insert at" option is selected.
    var datetree by remember(existing) {
        mutableStateOf(existing?.location as? TargetLocation.Datetree ?: TargetLocation.Datetree())
    }
    // targetFile parsed, for the heading pickers. Reloaded as the file name is
    // typed (debounced); null while loading or when the file doesn't exist yet.
    var targetDoc by remember { mutableStateOf<OrgDocument?>(null) }
    var targetDocLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(targetFile) {
        targetDoc = null
        targetDocLoaded = false
        delay(250)
        targetDoc = viewModel.loadDoc(targetFile.trim())
        targetDocLoaded = true
    }
    var pickerFor by remember { mutableStateOf<HeadingPickerFor?>(null) }
    var pickerState by remember { mutableStateOf<RefileUiState?>(null) }
    val previewDate = remember { LocalDate.now() }
    var templateText by remember(existing) { mutableStateOf(existing?.template ?: blank.template) }
    val invalidPlaceholders = remember(templateText) {
        PlaceholderExpander.findInvalid(templateText).map { it.token }.distinct()
    }
    var roamDirectory by remember(existing) { mutableStateOf(existing?.roamDirectory ?: "") }
    val directoryError = FilenameValidation.errorForDirectory(roamDirectory)
    var filenamePatternField by remember(existing) {
        mutableStateOf(TextFieldValue(existing?.filenamePattern ?: blank.filenamePattern))
    }
    val filenamePattern = filenamePatternField.text
    val filenamePatternError =
        if (kind == TemplateKind.DAILY) FilenamePattern.dailyErrorFor(filenamePattern) else FilenamePattern.errorFor(filenamePattern)
    var newFileTemplate by remember(existing) {
        mutableStateOf(TextFieldValue(existing?.newFileTemplate ?: blank.newFileTemplate))
    }
    // The :ID: drawer is added automatically (RoamFileId); one written here is ignored.
    val roamTemplateDefinesId = remember(newFileTemplate.text) { RoamFileId.templateDefinesId(newFileTemplate.text) }
    val roamInvalidPlaceholders = remember(newFileTemplate.text) {
        PlaceholderExpander.findInvalid(newFileTemplate.text).map { it.token }.distinct()
    }
    var showPlaceholderHelp by remember { mutableStateOf(false) }
    var emptyLinesBefore by remember(existing) { mutableIntStateOf(existing?.emptyLinesBefore ?: 0) }
    var emptyLinesAfter by remember(existing) { mutableIntStateOf(existing?.emptyLinesAfter ?: 0) }

    fun buildLocation(): TargetLocation = when (locationIdx) {
        0 -> TargetLocation.TopOfFile
        1 -> TargetLocation.BottomOfFile
        2 -> underHeading ?: TargetLocation.UnderHeading()
        else -> datetree
    }

    fun currentTemplate() = CaptureTemplate(
        id = editingId,
        name = name.trim(),
        color = colorKey,
        targetFile = targetFile.trim(),
        location = buildLocation(),
        template = templateText,
        kind = kind,
        roamDirectory = roamDirectory.trim(),
        filenamePattern = filenamePattern.trim(),
        newFileTemplate = newFileTemplate.text,
        emptyLinesBefore = emptyLinesBefore,
        emptyLinesAfter = emptyLinesAfter,
    )
    val dailiesMismatch = kind == TemplateKind.DAILY && dailiesPatternMismatch(currentTemplate(), templates)
    val canSave = name.isNotBlank() && when (kind) {
        TemplateKind.PLAIN -> targetFileError == null && (locationIdx != 2 || underHeading != null)
        TemplateKind.ROAM_NODE -> directoryError == null && filenamePatternError == null
        TemplateKind.DAILY -> filenamePatternError == null
    }

    Scaffold(
        containerColor = c.bg,
        topBar = {
            GroveTopBar(
                leading = {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = leave)
                            .padding(12.dp),
                    ) { Text(backArrowGlyph(), fontFamily = PlexMono, fontSize = 18.sp, color = c.ink) }
                },
                title = {
                    Text(
                        stringResource(if (existing == null) R.string.template_new_title else R.string.template_edit_title),
                        style = MaterialTheme.typography.titleLarge, color = c.ink,
                    )
                },
                actions = {
                    Box(
                        Modifier
                            // GroveTopBar insets its row 8dp; 8dp more puts Save's end edge on
                            // the 16dp content inset, in line with the fields. `end` mirrors in RTL.
                            .padding(end = 8.dp)
                            .testTag("template_save")
                            .clip(RoundedCornerShape(11.dp))
                            .background(if (canSave) c.accent else c.line)
                            .clickable(enabled = canSave) {
                                viewModel.upsert(currentTemplate())
                                leave()
                            }
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                    ) {
                        Text(
                            stringResource(R.string.action_save),
                            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp, color = if (canSave) c.accentInk else c.ink3,
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            FieldLabel(stringResource(R.string.template_field_name))
            Row(verticalAlignment = Alignment.CenterVertically) {
                MonogramTile(
                    letter = monogramLetter(name),
                    colorKey = colorKey ?: nameHashPaletteKey(editingId),
                    size = 56.dp,
                    cornerRadius = 12.dp,
                    dashedBorder = true,
                    addBadge = true,
                    modifier = Modifier.combinedClickable(
                        onClick = { showColorDialog = true },
                        onLongClick = { showColorDialog = true },
                    ),
                )
                Spacer(Modifier.width(10.dp))
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    singleLine = true, modifier = Modifier.weight(1f).testTag("template_name"),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    textStyle = TextStyle(fontFamily = PlexSans),
                    placeholder = { Text(stringResource(R.string.template_name_placeholder), fontFamily = PlexSans, color = c.ink3) },
                )
            }

            if (kind == TemplateKind.PLAIN) {
                FieldLabel(stringResource(R.string.template_field_target_file))
                NotebookFileField(
                    value = targetFile,
                    onValueChange = {
                        targetFile = it
                        // A picked heading belongs to the old file.
                        underHeading = null
                        datetree = datetree.copy(id = null, path = emptyList())
                    },
                    notebooks = notebooks,
                    modifier = Modifier.fillMaxWidth(),
                    hint = com.rrajath.grove.ui.vault.rememberIgnoredTargetHint(targetFile.trim()),
                )

                FieldLabel(stringResource(R.string.template_field_insert_at))
                val fileName = targetFile.trim()
                val idTag = stringResource(R.string.heading_id_tag)
                // Shown in place of a heading picker's helper text when the file isn't in the vault.
                val headingGoneHint = stringResource(R.string.template_heading_gone, fileName)
                val noFileHint = if (targetDocLoaded && targetDoc == null && fileName.isNotEmpty()) {
                    stringResource(R.string.template_file_not_in_vault, fileName)
                } else null
                fun openPicker(forWhat: HeadingPickerFor) {
                    val doc = targetDoc ?: return
                    // Always opens at the file's top level, whatever was picked before.
                    pickerState = RefileUiState(
                        sourceLine = -1,
                        sourceLines = emptyList(),
                        pickedFile = fileName,
                        pickedDoc = doc,
                        path = persistentListOf(),
                        searchIndex = fileHeadingSearchIndex(fileName, doc),
                    )
                    pickerFor = forWhat
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    LOCATION_OPTIONS.forEachIndexed { i, labelRes ->
                        InsertAtRow(stringResource(labelRes), selected = i == locationIdx) { locationIdx = i }
                    }
                    if (locationIdx == 2) {
                        val resolved = targetDoc?.let { doc -> underHeading?.let { CaptureInserter.findTarget(doc, it) } }
                        SubOptionPanel(gap = 8.dp) {
                            SubOptionLabel(stringResource(R.string.template_heading_label))
                            HeadingPickerField(
                                text = resolved?.title?.let(StatisticsCookies::strip) ?: underHeading?.headingLabel,
                                placeholder = stringResource(R.string.template_choose_heading),
                                tag = idTag.takeIf {
                                    resolved?.let { it.id != null || it.customId != null }
                                        ?: (underHeading?.headingKey != null)
                                },
                                onClick = { openPicker(HeadingPickerFor.UNDER_HEADING) },
                                modifier = Modifier.testTag("template_heading_field"),
                            )
                            when {
                                noFileHint != null -> SubOptionHelp(noFileHint)
                                targetDocLoaded && underHeading != null && resolved == null ->
                                    SubOptionHelp(headingGoneHint, error = true)
                            }
                        }
                    }
                    if (locationIdx == 3) {
                        val resolved = targetDoc?.let { doc ->
                            datetree.takeIf { it.hasHeading }?.let { CaptureInserter.findTarget(doc, it) }
                        }
                        SubOptionPanel(gap = 14.dp) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SubOptionLabel(stringResource(R.string.template_inside_heading))
                                HeadingPickerField(
                                    text = if (datetree.hasHeading) {
                                        (resolved?.title ?: datetree.path.lastOrNull())?.let(StatisticsCookies::strip)
                                            ?: datetree.id?.let { "#$it" }
                                    } else null,
                                    placeholder = stringResource(R.string.template_none_top_level),
                                    tag = idTag.takeIf {
                                        resolved?.let { it.id != null || it.customId != null } ?: (datetree.id != null)
                                    },
                                    onClick = { openPicker(HeadingPickerFor.DATETREE) },
                                    modifier = Modifier.testTag("template_datetree_heading_field"),
                                )
                                when {
                                    noFileHint != null -> SubOptionHelp(noFileHint)
                                    targetDocLoaded && datetree.hasHeading && resolved == null ->
                                        SubOptionHelp(headingGoneHint, error = true)
                                    else -> SubOptionHelp(stringResource(R.string.template_datetree_top_level_help))
                                }
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SubOptionLabel(stringResource(R.string.template_group_by))
                                GroupBySegments(
                                    options = listOf(
                                        stringResource(R.string.template_group_day),
                                        stringResource(R.string.template_group_week),
                                        stringResource(R.string.template_group_month),
                                    ),
                                    selectedIndex = datetree.treeType.ordinal,
                                    onSelect = { datetree = datetree.copy(treeType = DatetreeType.entries[it]) },
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SubOptionLabel(stringResource(R.string.template_preview))
                                DatetreeOutlinePreview(
                                    path = if (datetree.hasHeading) {
                                        resolved?.let { h -> targetDoc?.let { CaptureInserter.outlinePath(it, h) } }
                                            ?: datetree.path
                                    } else emptyList(),
                                    type = datetree.treeType,
                                    today = previewDate,
                                )
                            }
                        }
                    }
                    Text(
                        orgCaptureTarget(fileName, buildLocation(), emptyLinesBefore, emptyLinesAfter),
                        fontFamily = PlexMono, fontSize = 12.sp, color = c.ink3,
                        modifier = Modifier.padding(top = 2.dp).testTag("template_org_target"),
                    )
                }

                FieldLabel(stringResource(R.string.template_field_spacing))
                EmptyLinesSection(
                    before = emptyLinesBefore,
                    after = emptyLinesAfter,
                    onBeforeChange = { emptyLinesBefore = it },
                    onAfterChange = { emptyLinesAfter = it },
                )

                FieldLabel(stringResource(R.string.template_field_template))
                OutlinedTextField(
                    value = templateText, onValueChange = { templateText = it },
                    modifier = Modifier.fillMaxWidth().height(140.dp),
                    isError = invalidPlaceholders.isNotEmpty(),
                    textStyle = TextStyle(fontFamily = PlexMono, fontSize = 13.5.sp),
                )
                if (invalidPlaceholders.isNotEmpty()) {
                    Text(
                        pluralStringResource(
                            R.plurals.template_unsupported_placeholders,
                            invalidPlaceholders.size,
                            invalidPlaceholders.joinToString(", "),
                        ),
                        fontFamily = PlexSans, fontSize = 12.sp, color = c.red,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Text(
                    stringResource(R.string.template_placeholder_help_link),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                    fontSize = 12.5.sp, color = c.accent,
                    textDecoration = TextDecoration.Underline,
                    modifier = Modifier
                        .clickable { showPlaceholderHelp = true }
                        .padding(vertical = 10.dp),
                )
            } else {
                FieldLabel(stringResource(R.string.template_field_directory))
                if (kind == TemplateKind.DAILY) {
                    DailiesFolderField(dailiesDirectory)
                    EditorNote(stringResource(R.string.template_dailies_folder_note), Modifier.padding(top = 6.dp))
                } else {
                    DirectoryField(
                        value = roamDirectory,
                        onValueChange = { roamDirectory = it },
                        directories = directories,
                        root = linkedNotesFolder,
                        // Blank is the linked notes folder itself, so say which one.
                        rootLabel = linkedNotesFolder.trim('/').takeIf { it.isNotEmpty() }
                            ?.let { stringResource(R.string.directory_folder_root, it) }
                            ?: stringResource(R.string.directory_vault_root),
                        modifier = Modifier.fillMaxWidth().testTag("template_roam_directory"),
                    )
                }

                FieldLabel(stringResource(R.string.template_field_filename_pattern))
                OutlinedTextField(
                    value = filenamePatternField, onValueChange = { filenamePatternField = it },
                    singleLine = true,
                    isError = filenamePatternError != null,
                    supportingText = {
                        if (filenamePatternError != null) {
                            Text(filenamePatternError.asString(), color = c.red, fontFamily = PlexSans, fontSize = 12.sp)
                        }
                    },
                    textStyle = TextStyle(fontFamily = PlexMono),
                    suffix = { Text(".org", fontFamily = PlexMono, color = c.ink3) },
                    modifier = Modifier.fillMaxWidth().testTag("template_filename_pattern"),
                )
                if (kind == TemplateKind.DAILY) {
                    if (dailiesMismatch) {
                        Text(
                            stringResource(R.string.template_dailies_pattern_mismatch),
                            fontFamily = PlexSans, fontSize = 12.sp, color = c.amber,
                            modifier = Modifier.padding(bottom = 6.dp).testTag("template_dailies_mismatch"),
                        )
                    }
                    EditorNote(stringResource(R.string.template_dailies_first_drives), Modifier.padding(bottom = 6.dp))
                }
                InsertChipsRow(if (kind == TemplateKind.DAILY) DAILY_PATTERN_CHIPS else FILENAME_PATTERN_CHIPS) { insertText ->
                    filenamePatternField = filenamePatternField.insertAtCursor(insertText)
                }

                if (kind == TemplateKind.DAILY) {
                    FieldLabel(stringResource(R.string.template_field_insert_at))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        DAILY_LOCATION_OPTIONS.forEachIndexed { i, labelRes ->
                            InsertAtRow(stringResource(labelRes), selected = i == locationIdx) { locationIdx = i }
                        }
                    }
                    EditorNote(stringResource(R.string.template_dailies_insert_at_note), Modifier.padding(top = 6.dp))

                    FieldLabel(stringResource(R.string.template_field_spacing))
                    EmptyLinesSection(
                        before = emptyLinesBefore,
                        after = emptyLinesAfter,
                        onBeforeChange = { emptyLinesBefore = it },
                        onAfterChange = { emptyLinesAfter = it },
                    )
                }

                FieldLabel(stringResource(R.string.template_field_new_file_template))
                Text(
                    stringResource(R.string.template_roam_id_auto),
                    fontFamily = PlexSans, fontSize = 12.sp, color = c.ink3,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
                OutlinedTextField(
                    value = newFileTemplate, onValueChange = { newFileTemplate = it },
                    modifier = Modifier.fillMaxWidth().height(140.dp),
                    isError = roamInvalidPlaceholders.isNotEmpty(),
                    textStyle = TextStyle(fontFamily = PlexMono, fontSize = 13.5.sp),
                )
                if (roamInvalidPlaceholders.isNotEmpty()) {
                    Text(
                        pluralStringResource(
                            R.plurals.template_unsupported_placeholders,
                            roamInvalidPlaceholders.size,
                            roamInvalidPlaceholders.joinToString(", "),
                        ),
                        fontFamily = PlexSans, fontSize = 12.sp, color = c.red,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                if (roamTemplateDefinesId) {
                    Text(
                        stringResource(R.string.template_roam_id_ignored),
                        fontFamily = PlexSans, fontSize = 12.sp, color = c.amber,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                InsertChipsRow(NEW_FILE_TEMPLATE_CHIPS) { insertText ->
                    newFileTemplate = newFileTemplate.insertAtCursor(insertText)
                }
                Text(
                    stringResource(R.string.template_placeholder_help_link),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                    fontSize = 12.5.sp, color = c.accent,
                    textDecoration = TextDecoration.Underline,
                    modifier = Modifier
                        .clickable { showPlaceholderHelp = true }
                        .padding(vertical = 10.dp),
                )
            }

            // Leaving this screen retires this feature's NEW dot from its whole
            // trail (menu glyph, drawer, Settings hub row, this label).
            MarkNewFeatureSeen(NewAnchors.SETTINGS_CAPTURE_TEMPLATES_LINK)
            FieldLabel(stringResource(R.string.template_field_capture_link), badge = { NewDot(NewAnchors.SETTINGS_CAPTURE_TEMPLATES_LINK) })
            Text(
                stringResource(R.string.template_capture_link_help),
                fontFamily = PlexSans, fontSize = 12.sp, color = c.ink3,
                modifier = Modifier.padding(bottom = 6.dp),
            )
            val slug = remember(name) { templateSlug(name) }
            if (slug.isBlank()) {
                Text(
                    stringResource(R.string.template_capture_link_needs_name),
                    fontFamily = PlexSans, fontSize = 13.sp, color = c.ink3,
                )
            } else {
                val clipboard = LocalClipboard.current
                val scope = rememberCoroutineScope()
                val deepLink = DeepLinks.captureTemplate(slug)
                val clipLabel = stringResource(R.string.template_capture_link_clip_label)
                Text(
                    deepLink,
                    fontFamily = PlexMono, fontSize = 13.sp, color = c.accent,
                    textDecoration = TextDecoration.Underline,
                    modifier = Modifier
                        .clickable {
                            scope.launch {
                                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(clipLabel, deepLink)))
                            }
                        }
                        .padding(vertical = 4.dp),
                )

                Spacer(Modifier.height(10.dp))
                val context = LocalContext.current
                val resources = LocalResources.current
                val configuration = LocalConfiguration.current
                val pinScope = rememberCoroutineScope()
                Box(
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (canSave) c.accentSoft else c.surface)
                        .clickable(enabled = canSave) {
                            // The shortcut's bloom://capture/{id} target only resolves once the
                            // template is actually persisted, so save whatever's on screen first --
                            // including a brand-new, not-yet-saved template.
                            val template = currentTemplate()
                            viewModel.upsert(template)
                            pinScope.launch {
                                val app = context.applicationContext as com.rrajath.grove.GroveApplication
                                val settings = app.settingsRepository.settings.first()
                                val pinned = ShortcutSyncer.requestPin(
                                    context, template, settings.themeSelection.resolveFor(configuration), settings.syncAppIconWithTheme,
                                )
                                if (!pinned) {
                                    android.widget.Toast.makeText(
                                        context,
                                        resources.getString(R.string.template_pin_unsupported),
                                        android.widget.Toast.LENGTH_LONG,
                                    ).show()
                                }
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Text(
                        stringResource(R.string.template_add_to_homescreen),
                        fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp, color = if (canSave) c.accent else c.ink3,
                    )
                }
            }
            Spacer(Modifier.height(30.dp))
        }
    }

    if (showPlaceholderHelp) {
        PlaceholderInfoDialog(onDismiss = { showPlaceholderHelp = false })
    }

    val sheetState = pickerState
    val sheetFor = pickerFor
    if (sheetState != null && sheetFor != null) {
        val close = { pickerState = null; pickerFor = null }
        val idTag = stringResource(R.string.heading_id_tag)
        RefileSheet(
            state = sheetState,
            currentFileName = null,
            currentDoc = null,
            onPickNotebook = {},
            onDrillInto = { line -> pickerState = sheetState.copy(path = (sheetState.path + line).toImmutableList()) },
            onBack = { pickerState = sheetState.copy(path = sheetState.path.dropLast(1).toImmutableList()) },
            onCancel = close,
            onConfirm = {
                val doc = sheetState.pickedDoc
                val picked = sheetState.path.lastOrNull()?.let { doc?.headlineAtLine(it) }
                val id = picked?.let { it.id ?: it.customId }
                val path = if (doc != null && picked != null) CaptureInserter.outlinePath(doc, picked) else emptyList()
                when (sheetFor) {
                    HeadingPickerFor.UNDER_HEADING -> if (picked != null) {
                        underHeading = TargetLocation.UnderHeading(
                            id = id, path = path, appendLast = underHeading?.appendLast ?: true,
                        )
                    }
                    HeadingPickerFor.DATETREE -> datetree = datetree.copy(id = id, path = path)
                }
                close()
            },
            onArchive = {},
            onPickLastUsed = {},
            onSelectSearchResult = { item ->
                val next = sheetState.pickedDoc?.let { sheetState.withSearchHit(item, it, emptyList()) }
                if (next != null) pickerState = next
                next != null
            },
            headerTitle = stringResource(
                if (sheetFor == HeadingPickerFor.UNDER_HEADING) R.string.template_choose_heading else R.string.template_inside_heading,
            ),
            confirmLabel = stringResource(R.string.template_use_this_heading),
            topLevelConfirmLabel = if (sheetFor == HeadingPickerFor.DATETREE) stringResource(R.string.template_use_top_level) else null,
            topLevelConfirmEnabled = sheetFor == HeadingPickerFor.DATETREE,
            topLevelCrumbHint = stringResource(
                if (sheetFor == HeadingPickerFor.DATETREE) R.string.refile_crumb_top_level_or_pick else R.string.template_crumb_pick_heading,
            ),
            showBackAtTopLevel = false,
            searchPlaceholder = stringResource(R.string.picker_search_headings_placeholder),
            searchHeader = stringResource(R.string.picker_search_headings_header),
            headingTag = { h -> idTag.takeIf { h.id != null || h.customId != null } },
        )
    }

    if (showColorDialog) {
        ChangeIconColorDialog(
            name = name.ifBlank { stringResource(R.string.template_new_title) },
            hint = stringResource(R.string.template_icon_hint),
            letter = monogramLetter(name),
            currentColorKey = colorKey ?: nameHashPaletteKey(editingId),
            onPickColor = { colorKey = it },
            onDismiss = { showColorDialog = false },
            templateIcon = true,
        )
    }
}

/** One "Insert at" option row: `accentSoft` + `accent` SemiBold when selected, `surface` + `ink` otherwise. */
@Composable
private fun InsertAtRow(label: String, selected: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.grove
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) c.accentSoft else c.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
    ) {
        Text(
            label,
            fontFamily = PlexSans,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            fontSize = 15.sp,
            color = if (selected) c.accent else c.ink,
        )
    }
}

/** Most empty lines a template can ask for on either side of its entry. */
private const val MAX_EMPTY_LINES = 9

/**
 * The "Blank lines" section: empty lines before / after the entry (Emacs's
 * `:empty-lines-before` / `:empty-lines-after`), two equal-width labeled
 * `− N +` steppers side by side over 0..[MAX_EMPTY_LINES], then a helper line.
 */
@Composable
internal fun EmptyLinesSection(
    before: Int,
    after: Int,
    onBeforeChange: (Int) -> Unit,
    onAfterChange: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            EmptyLinesStepper(
                label = stringResource(R.string.template_empty_lines_before),
                value = before,
                fewerLabel = stringResource(R.string.template_empty_lines_before_fewer),
                moreLabel = stringResource(R.string.template_empty_lines_before_more),
                tagPrefix = "template_empty_before",
                onChange = onBeforeChange,
                modifier = Modifier.weight(1f),
            )
            EmptyLinesStepper(
                label = stringResource(R.string.template_empty_lines_after),
                value = after,
                fewerLabel = stringResource(R.string.template_empty_lines_after_fewer),
                moreLabel = stringResource(R.string.template_empty_lines_after_more),
                tagPrefix = "template_empty_after",
                onChange = onAfterChange,
                modifier = Modifier.weight(1f),
            )
        }
        SubOptionHelp(stringResource(R.string.template_empty_lines_help))
    }
}

/**
 * One labeled stepper: the label above a full-width `− N +` box
 * (48dp, 12dp radius, 1dp `line2`, like the heading picker field).
 */
@Composable
private fun EmptyLinesStepper(
    label: String,
    value: Int,
    fewerLabel: String,
    moreLabel: String,
    tagPrefix: String,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = MaterialTheme.grove
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SubOptionLabel(label)
        Row(
            Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(12.dp))
                .border(1.dp, c.line2, RoundedCornerShape(12.dp))
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EmptyLinesStep("−", fewerLabel, enabled = value > 0, tag = "${tagPrefix}_minus") { onChange(value - 1) } // i18n: math glyph
            Text(
                value.toString(),
                fontFamily = PlexMono, fontSize = 16.sp, color = c.ink,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f).testTag("${tagPrefix}_value"),
            )
            EmptyLinesStep("+", moreLabel, enabled = value < MAX_EMPTY_LINES, tag = "${tagPrefix}_plus") { onChange(value + 1) } // i18n: math glyph
        }
    }
}

@Composable
private fun EmptyLinesStep(glyph: String, label: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    val c = MaterialTheme.grove
    Box(
        Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = label }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, fontFamily = PlexSans, fontSize = 18.sp, color = if (enabled) c.ink2 else c.ink3)
    }
}

/** The selected "Insert at" option's own settings, set off by a 2dp `accentSoft` bar on the left. */
@Composable
private fun SubOptionPanel(gap: Dp, content: @Composable ColumnScope.() -> Unit) {
    val bar = MaterialTheme.grove.accentSoft
    Column(
        Modifier
            .fillMaxWidth()
            .drawBehind { drawRect(bar, size = Size(2.dp.toPx(), size.height)) }
            .padding(start = 14.dp, top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(gap),
        content = content,
    )
}

@Composable
private fun SubOptionLabel(text: String) {
    Text(text, fontFamily = PlexSans, fontSize = 13.sp, color = MaterialTheme.grove.ink2)
}

@Composable
private fun SubOptionHelp(text: String, error: Boolean = false) {
    val c = MaterialTheme.grove
    Text(
        text,
        fontFamily = PlexSans, fontSize = 12.sp, lineHeight = 18.sp,
        color = if (error) c.red else c.ink3,
    )
}

/**
 * A tap-to-pick field for a heading in the target file: 52dp, 1dp `line2` border,
 * 12dp radius. Shows [text] (or [placeholder] in `ink3`), a muted [tag] after it
 * (the "ID" mark), and a trailing `▾`.
 */
@Composable
private fun HeadingPickerField(
    text: String?,
    placeholder: String,
    tag: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = MaterialTheme.grove
    Row(
        modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, c.line2, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text ?: placeholder,
                fontFamily = PlexSans, fontSize = 14.5.sp,
                color = if (text != null) c.ink else c.ink3,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).alignByBaseline(),
            )
            if (text != null && tag != null) HeadingTag(tag, Modifier.padding(start = 8.dp).alignByBaseline())
        }
        Spacer(Modifier.width(8.dp))
        Text("▾", fontFamily = PlexSans, fontSize = 14.5.sp, color = c.ink3)
    }
}

/** Day / Week / Month switch for a date tree: `surface` track, `accent` selected segment. */
@Composable
private fun GroupBySegments(options: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit) {
    val c = MaterialTheme.grove
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(c.surface)
            .padding(4.dp),
    ) {
        options.forEachIndexed { i, label ->
            val on = i == selectedIndex
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (on) c.accent else Color.Transparent)
                    .clickable { onSelect(i) }
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp, color = if (on) c.accentInk else c.ink2,
                )
            }
        }
    }
}

/**
 * Where a date-tree capture lands, as org outline lines: the "Inside heading"
 * [path], [today]'s branch of a [type] tree, then the entry itself, highlighted.
 */
@Composable
private fun DatetreeOutlinePreview(path: List<String>, type: DatetreeType, today: LocalDate) {
    val c = MaterialTheme.grove
    val nodes = path.map(StatisticsCookies::strip) + CaptureInserter.datetreeTitles(today, type)
    val entry = stringResource(R.string.template_datetree_preview_entry)
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(c.surface2)
            .border(1.dp, c.line, shape)
            .padding(vertical = 10.dp),
    ) {
        nodes.forEachIndexed { i, title -> OutlinePreviewLine("*".repeat(i + 1) + " " + title, highlighted = false) }
        OutlinePreviewLine("*".repeat(nodes.size + 1) + " " + entry, highlighted = true)
    }
}

@Composable
private fun OutlinePreviewLine(text: String, highlighted: Boolean) {
    val c = MaterialTheme.grove
    val bar = c.accent
    Text(
        text,
        fontFamily = PlexMono, fontSize = 12.5.sp, lineHeight = 22.sp,
        color = if (highlighted) c.ink else c.ink2,
        maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (highlighted) {
                    Modifier
                        .background(c.accentSoft)
                        .drawBehind { drawRect(bar, size = Size(3.dp.toPx(), size.height)) }
                } else Modifier
            )
            .padding(horizontal = 12.dp),
    )
}

/** Replaces the selection (or inserts at the cursor) with [insert] and puts the cursor after it. */
private fun TextFieldValue.insertAtCursor(insert: String): TextFieldValue {
    val sel = selection
    return TextFieldValue(text.replaceRange(sel.min, sel.max, insert), TextRange(sel.min + insert.length))
}

/** A row of tappable chips that insert their text at a field's cursor, mirroring the
 * shorthand-hint chips in PlanningDatesScreen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InsertChipsRow(chips: List<Pair<String, String>>, onInsert: (String) -> Unit) {
    val c = MaterialTheme.grove
    FlowRow(
        Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        chips.forEach { (label, insertText) ->
            Text(
                label,
                fontFamily = PlexMono, fontSize = 11.5.sp, color = c.ink3,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(c.surface2)
                    .clickable { onInsert(insertText) }
                    .padding(horizontal = 9.dp, vertical = 5.dp),
            )
        }
    }
}

@Composable
private fun FieldLabel(text: String, badge: (@Composable () -> Unit)? = null) {
    // The badge sits in the same Row as the label with no padding of its own,
    // so Alignment.CenterVertically centers it against the label's actual
    // glyph height -- putting the padding on the label Text itself (as a
    // plain Row-less label does) would bias a co-centered sibling upward,
    // since the top/bottom padding here isn't symmetric.
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(top = 18.dp, bottom = 8.dp),
    ) {
        Text(
            text,
            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
            fontSize = 12.sp, letterSpacing = 1.sp,
            color = MaterialTheme.grove.accent,
        )
        if (badge != null) {
            Spacer(Modifier.width(6.dp))
            badge()
        }
    }
}

/** Small `ink3` explanatory text under a field, as the "ID added automatically" note. */
@Composable
private fun EditorNote(text: String, modifier: Modifier = Modifier) {
    Text(text, fontFamily = PlexSans, fontSize = 12.sp, color = MaterialTheme.grove.ink3, modifier = modifier)
}

/**
 * A Dailies template's folder: Settings' Dailies location, shown in a disabled field
 * (the same outline as the Roam node folder field) since it can't be edited here.
 */
@Composable
private fun DailiesFolderField(dailiesDirectory: String?) {
    val c = MaterialTheme.grove
    val dir = dailiesDirectory?.trim('/').orEmpty()
    OutlinedTextField(
        value = when {
            dailiesDirectory == null -> stringResource(R.string.template_dailies_folder_not_set)
            dir.isEmpty() -> stringResource(R.string.template_dailies_folder_root)
            else -> dir
        },
        onValueChange = {},
        readOnly = true,
        enabled = false,
        singleLine = true,
        textStyle = TextStyle(fontFamily = if (dir.isEmpty()) PlexSans else PlexMono, color = c.ink2),
        modifier = Modifier.fillMaxWidth().testTag("template_dailies_folder"),
    )
}
