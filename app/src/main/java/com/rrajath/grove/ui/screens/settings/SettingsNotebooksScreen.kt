package com.rrajath.grove.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrajath.grove.R
import com.rrajath.grove.linkednotes.LinkedNotesFeatures
import com.rrajath.grove.settings.DockAction
import com.rrajath.grove.settings.DockUnavailableReason
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.NotebookDisplayNameMode
import com.rrajath.grove.settings.NotebookSortKey
import com.rrajath.grove.settings.dockActionAvailability
import com.rrajath.grove.settings.dockFeatureUnavailableReason
import com.rrajath.grove.ui.components.DropdownPicker
import com.rrajath.grove.ui.components.SegmentedControl
import com.rrajath.grove.ui.newbadge.MarkNewFeatureSeen
import com.rrajath.grove.ui.newbadge.NewAnchors
import com.rrajath.grove.ui.newbadge.NewDot
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import kotlinx.coroutines.delay

/**
 * Settings § Notebooks: everything that shapes the Notebooks list itself. Split
 * out from § Look and Feel — the file-icon toggle, folder flattening and the
 * display-name mode moved here, joined by the sort-order controls.
 */
@Composable
fun SettingsNotebooksScreen(
    settings: GroveSettings,
    onBack: () -> Unit,
    onSetShowNotebookFileIcons: (Boolean) -> Unit,
    onSetFlattenNotebookFolders: (Boolean) -> Unit,
    onSetNotebookDisplayNameMode: (NotebookDisplayNameMode) -> Unit,
    onSetNotebookSortKey: (NotebookSortKey) -> Unit,
    onSetNotebookSortAscending: (Boolean) -> Unit,
    onSetIgnoreList: (String) -> Unit,
    /** Gates the Dailies and Linked Notes Lookup dock options. */
    linkedNotes: LinkedNotesFeatures = LinkedNotesFeatures.None,
    onSetNotebooksDockLeft: (DockAction) -> Unit = {},
    onSetNotebooksDockRight: (DockAction) -> Unit = {},
) {
    val c = MaterialTheme.grove
    var ignoreListText by remember(settings.ignoreList) { mutableStateOf(settings.ignoreList) }
    var ignoreListFieldFocused by remember { mutableStateOf(false) }
    var showIgnoreHelp by rememberSaveable { mutableStateOf(false) }
    if (showIgnoreHelp) IgnoreRulesHelpDialog(onDismiss = { showIgnoreHelp = false })

    // Commit a pending ignore-list edit when the screen leaves composition, however
    // that happens (back gesture included) — same rationale as Settings § Notes'
    // todoKeywords field.
    DisposableEffect(Unit) {
        onDispose {
            if (ignoreListText != settings.ignoreList) onSetIgnoreList(ignoreListText)
        }
    }

    SettingsPageScaffold(title = stringResource(R.string.settings_page_notebooks_title), onBack = onBack) { scrollState ->
        // Leaving this screen retires the "Ignore list" NEW dot from its whole
        // trail (menu glyph, drawer, Settings hub row, the block itself).
        MarkNewFeatureSeen(NewAnchors.SETTINGS_NOTEBOOKS_IGNORE_LIST)
        // Same for Linked Notes Lookup, whose dot leads only to the Dock section here.
        MarkNewFeatureSeen(NewAnchors.SETTINGS_NOTEBOOKS_DOCK)
        // Bring the field into view once the IME has actually reported itself visible, not on
        // focus alone: at focus time the keyboard hasn't resized the scroll viewport yet, so
        // scrolling immediately targets a stale (pre-keyboard) maxValue. Repeat across the
        // animation window so a later call lands after maxValue has grown to its final size.
        @OptIn(ExperimentalLayoutApi::class)
        val imeVisible = WindowInsets.isImeVisible
        LaunchedEffect(imeVisible, ignoreListFieldFocused) {
            if (imeVisible && ignoreListFieldFocused) {
                repeat(10) {
                    scrollState.animateScrollTo(scrollState.maxValue)
                    delay(30)
                }
            }
        }
        SettingsGroup {
            ToggleRow(
                spec = SettingSpecs.NotebooksFileIcons,
                checked = settings.showNotebookFileIcons,
                onToggle = onSetShowNotebookFileIcons,
            )
            RowDivider()
            ToggleRow(
                spec = SettingSpecs.NotebooksFlatten,
                checked = settings.flattenNotebookFolders,
                onToggle = onSetFlattenNotebookFolders,
            )
            RowDivider()
            SettingsRow(
                spec = SettingSpecs.NotebooksDisplayName,
                description = if (settings.notebookDisplayNameMode == NotebookDisplayNameMode.FILENAME) {
                    stringResource(R.string.settings_notebooks_display_name_filename_hint)
                } else {
                    stringResource(R.string.settings_notebooks_display_name_title_hint)
                },
            ) {
                SegmentedControl(
                    options = listOf(
                        stringResource(R.string.settings_notebooks_display_name_filename),
                        stringResource(R.string.settings_notebooks_display_name_title),
                    ),
                    selectedIndex = settings.notebookDisplayNameMode.ordinal,
                    onSelect = { onSetNotebookDisplayNameMode(NotebookDisplayNameMode.entries[it]) },
                    modifier = Modifier.width(200.dp),
                )
            }
            RowDivider()
            SettingsRow(spec = SettingSpecs.NotebooksSort) {
                SegmentedControl(
                    options = NotebookSortKey.entries.map { stringResource(it.labelRes) },
                    selectedIndex = settings.notebookSortKey.ordinal,
                    onSelect = { onSetNotebookSortKey(NotebookSortKey.entries[it]) },
                    modifier = Modifier.width(220.dp),
                )
            }
            RowDivider()
            SettingsRow(
                spec = SettingSpecs.NotebooksOrder,
                description = stringResource(
                    when (settings.notebookSortKey) {
                        NotebookSortKey.ALPHABETICAL ->
                            if (settings.notebookSortAscending) R.string.settings_notebooks_order_a_to_z else R.string.settings_notebooks_order_z_to_a
                        NotebookSortKey.LAST_MODIFIED ->
                            if (settings.notebookSortAscending) R.string.settings_notebooks_order_oldest_first else R.string.settings_notebooks_order_newest_first
                    },
                ),
            ) {
                SegmentedControl(
                    options = listOf(
                        stringResource(R.string.settings_notebooks_order_ascending),
                        stringResource(R.string.settings_notebooks_order_descending),
                    ),
                    selectedIndex = if (settings.notebookSortAscending) 0 else 1,
                    onSelect = { onSetNotebookSortAscending(it == 0) },
                    modifier = Modifier.width(200.dp),
                )
            }
            RowDivider()
            IgnoreListSection(
                settings = settings,
                text = ignoreListText,
                onTextChange = { ignoreListText = it },
                onFieldFocusChanged = { ignoreListFieldFocused = it },
                onShowHelp = { showIgnoreHelp = true },
            )
        }
        Spacer(Modifier.height(20.dp))
        SectionLabel(
            stringResource(R.string.settings_notebooks_section_dock),
            trailing = { NewDot(NewAnchors.SETTINGS_NOTEBOOKS_DOCK) },
        )
        SettingsGroup {
            DockSlotPicker(
                spec = SettingSpecs.NotebooksDockLeft,
                saved = settings.notebooksDockLeft,
                otherSlot = settings.notebooksDockRight,
                linkedNotes = linkedNotes,
                onSet = onSetNotebooksDockLeft,
            )
            RowDivider()
            DockSlotPicker(
                spec = SettingSpecs.NotebooksDockRight,
                saved = settings.notebooksDockRight,
                otherSlot = settings.notebooksDockLeft,
                linkedNotes = linkedNotes,
                onSet = onSetNotebooksDockRight,
            )
        }
    }
}

/**
 * One Notebooks dock side-button picker: the option the other button holds, and
 * options whose feature is off, are disabled with a reason line. A saved choice
 * that is unavailable stays selected and the row says why the dock shows its
 * default instead ([resolveDock]).
 */
@Composable
private fun DockSlotPicker(
    spec: SettingSpec,
    saved: DockAction,
    otherSlot: DockAction,
    linkedNotes: LinkedNotesFeatures,
    onSet: (DockAction) -> Unit,
) {
    val c = MaterialTheme.grove
    val availability = dockActionAvailability(linkedNotes, otherSlot)
    val savedReason = dockFeatureUnavailableReason(saved, linkedNotes)
    Column(Modifier.settingAnchor(spec).padding(horizontal = 15.dp, vertical = 10.dp)) {
        Text(
            spec.labelText(),
            fontFamily = PlexSans, fontWeight = FontWeight.Medium,
            fontSize = 14.5.sp, color = c.ink,
            modifier = Modifier.padding(bottom = 2.dp),
        )
        Text(
            if (savedReason == null) {
                spec.descriptionText().orEmpty()
            } else {
                stringResource(
                    R.string.settings_notebooks_dock_unavailable_value,
                    stringResource(saved.labelRes),
                    stringResource(savedReason.labelRes()),
                )
            },
            fontFamily = PlexSans, fontSize = 12.sp, color = c.ink2,
            modifier = Modifier.padding(bottom = 10.dp),
        )
        DropdownPicker(
            options = DockAction.entries.map { stringResource(it.labelRes) },
            selectedIndex = saved.ordinal,
            onSelect = { onSet(DockAction.entries[it]) },
            // An unavailable saved choice stays checked but disabled, with its reason line.
            disabledReasons = DockAction.entries.map { action ->
                availability[action]?.let { stringResource(it.labelRes()) }
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private fun DockUnavailableReason.labelRes(): Int = when (this) {
    DockUnavailableReason.OTHER_SLOT -> R.string.settings_dock_unavailable_other_slot
    DockUnavailableReason.NEEDS_LINKED_NOTES_FOLDER -> R.string.settings_dock_unavailable_linked_notes
    DockUnavailableReason.NEEDS_DAILIES_LOCATION -> R.string.settings_dock_unavailable_dailies
}

/**
 * Settings › Notebooks › Ignore list: the vault's `.orgzlyignore` lines read-only (as the
 * last sync read them), then this device's own lines in an editable field. The combined
 * rules are the file's lines followed by these, so a line here can re-include what the
 * file hides. Bloom never writes `.orgzlyignore`.
 */
@Composable
private fun IgnoreListSection(
    settings: GroveSettings,
    text: String,
    onTextChange: (String) -> Unit,
    onFieldFocusChanged: (Boolean) -> Unit,
    onShowHelp: () -> Unit,
) {
    val c = MaterialTheme.grove
    // The 28dp info button is 4dp taller than the title line on each side: take that out
    // of the top padding and the description's top gap so the text keeps its spacing.
    Column(
        Modifier
            .settingAnchor(SettingSpecs.NotebooksIgnoreList)
            .padding(start = 15.dp, end = 15.dp, top = 6.dp, bottom = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                SettingSpecs.NotebooksIgnoreList.labelText(),
                fontFamily = PlexSans, fontWeight = FontWeight.Medium,
                fontSize = 14.5.sp, color = c.ink,
            )
            NewDot(NewAnchors.SETTINGS_NOTEBOOKS_IGNORE_LIST)
            // Pulled back by 4dp of its 5dp touch pad: the glyph sits 7dp after the text.
            SettingsInfoButton(
                description = stringResource(R.string.settings_notebooks_ignore_help_button),
                modifier = Modifier.offset(x = (-4).dp).testTag(IGNORE_HELP_BUTTON_TAG),
                onClick = onShowHelp,
            )
        }
        Text(
            SettingSpecs.NotebooksIgnoreList.descriptionText().orEmpty(),
            fontFamily = PlexSans, fontSize = 12.sp, color = c.ink3,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        val fileText = settings.orgzlyIgnoreText
        when {
            fileText != null && fileText.isNotBlank() -> {
                SubLabel(stringResource(R.string.settings_notebooks_ignore_file_label))
                Text(
                    fileText.trimEnd('\n'),
                    style = TextStyle(textDirection = TextDirection.Ltr),
                    fontFamily = PlexMono, fontSize = 13.sp, lineHeight = 20.sp, color = c.ink3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(c.surface2)
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .testTag(IGNORE_FILE_LINES_TAG),
                )
                Caption(stringResource(R.string.settings_notebooks_ignore_file_caption))
            }
            else -> Text(
                stringResource(
                    when {
                        fileText != null -> R.string.settings_notebooks_ignore_file_empty
                        settings.orgzlyIgnoreReadAt != null -> R.string.settings_notebooks_ignore_file_absent
                        else -> R.string.settings_notebooks_ignore_file_not_read
                    },
                ),
                fontFamily = PlexSans, fontSize = 12.sp, color = c.ink3,
            )
        }
        SubLabel(stringResource(R.string.settings_notebooks_ignore_device_label))
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            singleLine = false,
            textStyle = TextStyle(fontFamily = PlexMono, fontSize = 13.sp, color = c.ink, textDirection = TextDirection.Ltr),
            modifier = Modifier
                .fillMaxWidth()
                .height(160.dp)
                .testTag(IGNORE_LIST_FIELD_TAG)
                .onFocusChanged { onFieldFocusChanged(it.isFocused) },
        )
        Caption(stringResource(R.string.settings_notebooks_ignore_saves_note, stringResource(R.string.app_name)))
        Caption(stringResource(R.string.settings_notebooks_ignore_dot_folders))
    }
}

/** A label over one of the Ignore list's two blocks: PlexSans Medium 12sp `ink2`. */
@Composable
private fun SubLabel(text: String) {
    Text(
        text,
        fontFamily = PlexSans, fontWeight = FontWeight.Medium, fontSize = 12.sp, color = MaterialTheme.grove.ink2,
        modifier = Modifier.padding(top = 10.dp, bottom = 6.dp),
    )
}

/** A note under one of the Ignore list's blocks: PlexSans 11sp `ink3`, 6dp above. */
@Composable
private fun Caption(text: String) {
    Text(
        text,
        fontFamily = PlexSans, fontSize = 11.sp, lineHeight = 15.sp, color = MaterialTheme.grove.ink3,
        modifier = Modifier.padding(top = 6.dp),
    )
}

internal const val IGNORE_HELP_BUTTON_TAG = "settings_ignore_help_button"
internal const val IGNORE_FILE_LINES_TAG = "settings_ignore_file_lines"
internal const val IGNORE_LIST_FIELD_TAG = "settings_ignore_list_field"
