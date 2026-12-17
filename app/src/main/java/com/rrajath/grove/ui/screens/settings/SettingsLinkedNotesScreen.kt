package com.rrajath.grove.ui.screens.settings

import com.rrajath.grove.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.LinkedNotesSystem
import com.rrajath.grove.ui.components.DirectoryField
import com.rrajath.grove.ui.components.FolderPickerField
import com.rrajath.grove.ui.components.StorageNoticeBanner
import com.rrajath.grove.linkednotes.LinkedNotesState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.font.FontWeight
import com.rrajath.grove.ui.components.SegmentedControl
import com.rrajath.grove.ui.components.Pill
import com.rrajath.grove.ui.newbadge.MarkNewFeatureSeen
import com.rrajath.grove.ui.newbadge.NewAnchors
import com.rrajath.grove.ui.newbadge.NewDot
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import kotlinx.coroutines.delay

/**
 * Settings § Linked Notes (preview): the system choice (Off / Org-roam), the
 * linked notes folder, three toggles for the Backlinks bar, inline auto-link
 * suggestions and opening small files as one note, and a Dailies section that
 * holds only the Dailies location (relative to the folder). The folder is picked
 * from a list ("Whole vault" or a vault folder), saved at once the first time and
 * after a confirmation when it replaces another; a folder gone from the vault gets
 * a missing-folder card. The toggles and
 * Dailies appear only once a folder is picked ([GroveSettings.linkedNotesEnabled]),
 * and every toggle is also gated on that at its call sites in `GroveApp`. The day
 * file name pattern and header come from the first Dailies capture template (see
 * `dailies/DailiesConfig`).
 */
@Composable
fun SettingsLinkedNotesScreen(
    settings: GroveSettings,
    /** The live scope state ([com.rrajath.grove.linkednotes.LinkedNotesScopeSource]); drives the missing-folder card. */
    state: LinkedNotesState,
    directories: List<String>,
    onBack: () -> Unit,
    onSetSystem: (LinkedNotesSystem) -> Unit,
    onSetFolder: (String?) -> Unit,
    onSetShowBacklinks: (Boolean) -> Unit,
    onSetShowSuggestions: (Boolean) -> Unit,
    onSetOpenWholeFile: (Boolean) -> Unit,
    onSetDailiesDirectory: (String) -> Unit,
) {
    val c = MaterialTheme.grove

    // Buffered locally and committed when this screen leaves composition, rather than
    // bound straight to `settings.dailies*` (a DataStore-backed flow): pushing every
    // keystroke through the async write races the round trip, so a recomposition that
    // still sees the pre-write value can undo what was just typed. Same rationale as
    // Settings § Notebooks' ignore-list field and § Notes' todoKeywords field.
    var dailiesDirectoryText by remember(settings.orgRoamDailiesDirectory) { mutableStateOf(settings.orgRoamDailiesDirectory) }
    var dailiesFieldFocused by remember { mutableStateOf(false) }
    // The folder isn't buffered: the picker only fires on a deliberate pick, which is saved at
    // once (so the toggles appear) or, when it replaces an earlier folder, after the user confirms.
    var pendingFolder by rememberSaveable { mutableStateOf<String?>(null) }
    val folderFocus = remember { FocusRequester() }
    val missingFolder = (state as? LinkedNotesState.FolderMissing)?.folder

    DisposableEffect(Unit) {
        onDispose {
            if (dailiesDirectoryText != settings.orgRoamDailiesDirectory) onSetDailiesDirectory(dailiesDirectoryText)
        }
    }

    pendingFolder?.let { newFolder ->
        ChangeFolderDialog(
            newFolder = newFolder,
            dailiesDirectory = dailiesDirectoryText,
            onConfirm = { pendingFolder = null; onSetFolder(newFolder) },
            onDismiss = { pendingFolder = null },
        )
    }

    SettingsPageScaffold(
        title = stringResource(R.string.settings_page_linked_notes_title),
        onBack = onBack,
        titleBadge = { Pill(text = stringResource(R.string.settings_badge_preview), fg = c.amber, bg = c.amberSoft) },
    ) { scrollState ->
        // Leaving this screen retires the "Open roam files directly in read mode"
        // dot from its whole trail (menu glyph, drawer, Settings hub row, the row itself).
        MarkNewFeatureSeen(NewAnchors.SETTINGS_LINKED_NOTES_WHOLE_FILE)

        // Bring a focused Dailies field into view once the IME has actually reported itself
        // visible, not on focus alone: at focus time the keyboard hasn't resized the scroll
        // viewport yet, so scrolling immediately targets a stale (pre-keyboard) maxValue.
        // Repeat across the animation window so a later call lands after maxValue has grown
        // to its final size. Same pattern as Settings § Notebooks' ignore-list field.
        @OptIn(ExperimentalLayoutApi::class)
        val imeVisible = WindowInsets.isImeVisible
        LaunchedEffect(imeVisible, dailiesFieldFocused) {
            if (imeVisible && dailiesFieldFocused) {
                repeat(10) {
                    scrollState.animateScrollTo(scrollState.maxValue)
                    delay(30)
                }
            }
        }

        Column(Modifier.padding(bottom = 10.dp)) {
            Text(
                stringResource(R.string.settings_linked_notes_preview_note),
                fontFamily = PlexSans, fontSize = 12.5.sp, color = c.ink2,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
            )
        }
        SettingsGroup {
            SettingsRow(spec = SettingSpecs.LinkedNotesSystem) {}
            Box(Modifier.fillMaxWidth().padding(start = 15.dp, end = 15.dp, bottom = 14.dp)) {
                SegmentedControl(
                    options = LinkedNotesSystem.entries.map { stringResource(it.labelRes) },
                    selectedIndex = settings.linkedNotesSystem.ordinal,
                    onSelect = { onSetSystem(LinkedNotesSystem.entries[it]) },
                    modifier = Modifier.fillMaxWidth().testTag("linked_notes_system"),
                )
            }
            if (settings.linkedNotesSystem != LinkedNotesSystem.OFF) {
                RowDivider()
                SettingsRow(spec = SettingSpecs.LinkedNotesFolder) {}
                if (missingFolder != null) {
                    StorageNoticeBanner(
                        message = stringResource(R.string.settings_linked_notes_folder_missing, missingFolder),
                        actionLabel = stringResource(R.string.settings_linked_notes_folder_missing_action),
                        onAction = { folderFocus.requestFocus() },
                        outerPadding = PaddingValues(start = 15.dp, end = 15.dp, bottom = 10.dp),
                        modifier = Modifier.testTag("linked_notes_folder_missing"),
                    )
                }
                Box(Modifier.fillMaxWidth().padding(start = 15.dp, end = 15.dp, bottom = 14.dp)) {
                    FolderPickerField(
                        selected = settings.orgRoamFolder,
                        onPick = { folder ->
                            when (settings.orgRoamFolder) {
                                folder -> Unit
                                null -> onSetFolder(folder)
                                else -> pendingFolder = folder
                            }
                        },
                        directories = directories,
                        rootLabel = stringResource(R.string.settings_linked_notes_whole_vault),
                        placeholder = stringResource(R.string.settings_linked_notes_folder_placeholder),
                        isError = missingFolder != null,
                        supportingText = if (settings.orgRoamFolder == null) stringResource(R.string.settings_linked_notes_folder_prompt) else null,
                        focusRequester = folderFocus,
                        modifier = Modifier.fillMaxWidth().testTag("linked_notes_folder"),
                    )
                }
            }
            if (settings.linkedNotesEnabled) {
                RowDivider()
                ToggleRow(
                    spec = SettingSpecs.LinkedNotesBacklinks,
                    checked = settings.linkedNotesShowBacklinks,
                    onToggle = onSetShowBacklinks,
                )
                RowDivider()
                ToggleRow(
                    spec = SettingSpecs.LinkedNotesSuggestions,
                    checked = settings.linkedNotesShowSuggestions,
                    onToggle = onSetShowSuggestions,
                )
                RowDivider()
                ToggleRow(
                    spec = SettingSpecs.LinkedNotesWholeFile,
                    checked = settings.linkedNotesOpenWholeFile,
                    labelBadge = { NewDot(NewAnchors.SETTINGS_LINKED_NOTES_WHOLE_FILE, Modifier.padding(start = 6.dp)) },
                    onToggle = onSetOpenWholeFile,
                )
            }
        }

        if (settings.linkedNotesEnabled) {
            Spacer(Modifier.height(20.dp))
            SectionLabel(stringResource(R.string.settings_linked_notes_section_dailies))
            SettingsGroup {
                SettingsRow(spec = SettingSpecs.LinkedNotesDailiesLocation) {}
                Box(Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 0.dp)) {
                    DirectoryField(
                        value = dailiesDirectoryText,
                        onValueChange = { dailiesDirectoryText = it },
                        directories = directories,
                        // Relative to the linked notes folder: only its subfolders are offered.
                        root = settings.orgRoamFolder.orEmpty(),
                        // Blank is the linked notes folder itself, so say which one.
                        rootLabel = settings.orgRoamFolder.takeUnless { it.isNullOrEmpty() }
                            ?.let { stringResource(R.string.directory_folder_root, it) }
                            ?: stringResource(R.string.directory_vault_root),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("linked_notes_dailies_location")
                            .onFocusChanged { dailiesFieldFocused = it.isFocused },
                    )
                }
            }
        }
    }
}

/**
 * Confirms switching to another linked notes folder: the Dailies location and node
 * templates now resolve inside [newFolder], and nothing on disk moves. Cancelling
 * leaves the stored folder as it was.
 */
@Composable
private fun ChangeFolderDialog(
    newFolder: String,
    dailiesDirectory: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = MaterialTheme.grove
    val root = stringResource(R.string.settings_linked_notes_change_folder_vault_root)
    val dailiesPath = listOf(newFolder, dailiesDirectory.trim('/')).filter { it.isNotEmpty() }.joinToString("/").ifEmpty { root }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        modifier = Modifier.testTag("linked_notes_change_folder_dialog"),
        title = {
            Text(
                stringResource(R.string.settings_linked_notes_change_folder_title),
                fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = c.ink,
            )
        },
        text = {
            Text(
                stringResource(R.string.settings_linked_notes_change_folder_body, dailiesPath, newFolder.ifEmpty { root }),
                fontFamily = PlexSans, fontSize = 14.sp, color = c.ink2,
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    stringResource(R.string.settings_linked_notes_change_folder_confirm),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, color = c.accent,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel), fontFamily = PlexSans, color = c.ink2)
            }
        },
    )
}
