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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.ui.components.subfoldersOf
import com.rrajath.grove.ui.components.FolderPickerField
import com.rrajath.grove.linkednotes.LinkedNotesState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.font.FontWeight
import com.rrajath.grove.ui.components.Pill
import com.rrajath.grove.ui.newbadge.MarkNewFeatureSeen
import com.rrajath.grove.ui.newbadge.NewAnchors
import com.rrajath.grove.ui.newbadge.NewDot
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.vault.rememberIgnoredTargetHint
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.layout.onSizeChanged

/**
 * Settings § Linked Notes (preview): a note that org-roam is the only supported
 * system, the linked notes folder (always shown; picking it is the only on switch,
 * and once picked it can be changed but never cleared), three toggles for the Backlinks bar, inline auto-link
 * suggestions and opening small files as one note, and a Dailies section that
 * holds only the Dailies location (relative to the folder). The folder is picked
 * from a list ("Whole vault", a vault folder, or a typed name), saved at once the
 * first time and after a confirmation when it replaces another. Picking never
 * creates a folder: one that isn't on disk gets a neutral does-not-exist-yet hint,
 * and the first note written there creates it (design §6). The toggles and Dailies
 * appear only once a folder is picked ([GroveSettings.linkedNotesEnabled]), and
 * every toggle is also gated on that at its call sites in `GroveApp`.
 *
 * The Dailies location starts not set (a neutral prompt) and is picked from the
 * folder's subfolders, with the folder as a fixed prefix. Confirming a folder change
 * stores the new folder and clears the Dailies location in one edit, then marks the
 * Dailies field as an error, scrolls it into view and opens its list (design §6a).
 * The day file name pattern and header come from the first Dailies capture template
 * (see `dailies/DailiesConfig`).
 */
@Composable
fun SettingsLinkedNotesScreen(
    settings: GroveSettings,
    /** The live scope state ([com.rrajath.grove.linkednotes.LinkedNotesScopeSource]); drives the does-not-exist-yet hint. */
    state: LinkedNotesState,
    directories: List<String>,
    onBack: () -> Unit,
    /** The first folder pick (no folder stored yet). */
    onSetFolder: (String?) -> Unit,
    /** A confirmed change to another folder: stores it and clears the Dailies location in one edit. */
    onChangeFolder: (String) -> Unit,
    onSetShowBacklinks: (Boolean) -> Unit,
    onSetShowSuggestions: (Boolean) -> Unit,
    onSetOpenWholeFile: (Boolean) -> Unit,
    onSetDailiesDirectory: (String?) -> Unit,
) {
    val c = MaterialTheme.grove

    var dailiesFieldFocused by remember { mutableStateOf(false) }
    // Neither field is buffered: both are pick-only, so each pick is one deliberate write.
    // A folder pick is saved at once (so the toggles appear) or, when it replaces an
    // earlier folder, after the user confirms.
    var pendingFolder by rememberSaveable { mutableStateOf<String?>(null) }
    // Set by a confirmed folder change, which cleared the Dailies location: the field
    // shows an error until a location is picked.
    var dailiesCleared by rememberSaveable { mutableStateOf(false) }
    val dailiesFocus = remember { FocusRequester() }
    val dailiesInView = remember { BringIntoViewRequester() }
    val coroutineScope = rememberCoroutineScope()
    val folder = settings.orgRoamFolder
    val notCreated = (state as? LinkedNotesState.Active)?.takeIf { !it.exists && it.folder.isNotEmpty() }?.folder

    pendingFolder?.let { newFolder ->
        ChangeFolderDialog(
            newFolder = newFolder,
            onConfirm = {
                pendingFolder = null
                dailiesCleared = true
                onChangeFolder(newFolder)
            },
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
        // Leaving it also retires the Linked Notes dot (drawer Settings, Settings hub row).
        MarkNewFeatureSeen(NewAnchors.SETTINGS_LINKED_NOTES_PAGE)

        // Keep a focused Dailies field above the keyboard. The page's imePadding sits inside
        // the scrolled content, so the viewport still reaches under the keyboard and
        // bringIntoView alone thinks the field is visible. Instead, follow maxValue (which
        // grows with the keyboard animation and as the field's list opens) to the bottom,
        // where the Dailies section, the page's last, sits. Any other scroll (the list's
        // own bringIntoView, the confirm effect below) cancels an animation in flight, so a
        // cancelled step is retried rather than ending the follow; a few tries per change
        // keep it from fighting a user who scrolls away.
        @OptIn(ExperimentalLayoutApi::class)
        val imeVisible = WindowInsets.isImeVisible
        LaunchedEffect(imeVisible, dailiesFieldFocused) {
            if (!(imeVisible && dailiesFieldFocused)) return@LaunchedEffect
            snapshotFlow { scrollState.maxValue }.collectLatest { max ->
                repeat(3) {
                    try {
                        scrollState.animateScrollTo(max)
                        return@collectLatest
                    } catch (e: CancellationException) {
                        currentCoroutineContext().ensureActive()
                        delay(16)
                    }
                }
            }
        }
        // After a confirmed folder change: open the cleared Dailies field's list and bring
        // the field into view. Re-runs when the new folder lands in settings; the box's
        // onSizeChanged below keeps it in view while the list expands.
        val windowInfo = LocalWindowInfo.current
        LaunchedEffect(dailiesCleared, folder) {
            if (!dailiesCleared) return@LaunchedEffect
            // The closing dialog still holds window focus here, and old Android drops the
            // keyboard request of a field focused in an unfocused window.
            snapshotFlow { windowInfo.isWindowFocused }.first { it }
            runCatching { dailiesFocus.requestFocus() }
            dailiesInView.bringIntoView()
        }

        Column(Modifier.padding(bottom = 10.dp)) {
            Text(
                stringResource(R.string.settings_linked_notes_preview_note),
                fontFamily = PlexSans, fontSize = 12.5.sp, color = c.ink2,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
            )
            Text(
                stringResource(R.string.settings_linked_notes_org_roam_only),
                fontFamily = PlexSans, fontSize = 12.5.sp, color = c.ink2,
                modifier = Modifier.padding(horizontal = 4.dp).padding(bottom = 10.dp).testTag("linked_notes_org_roam_only"),
            )
        }
        SettingsGroup {
            SettingsRow(spec = SettingSpecs.LinkedNotesFolder) {}
            Box(Modifier.fillMaxWidth().padding(start = 15.dp, end = 15.dp, bottom = 14.dp)) {
                FolderPickerField(
                    selected = folder,
                    onPick = { picked ->
                        when (folder) {
                            picked -> Unit
                            null -> onSetFolder(picked)
                            else -> pendingFolder = picked
                        }
                    },
                    directories = directories,
                    rootLabel = stringResource(R.string.settings_linked_notes_whole_vault),
                    placeholder = stringResource(R.string.settings_linked_notes_folder_placeholder),
                    supportingText = when {
                        folder == null -> stringResource(R.string.settings_linked_notes_folder_prompt)
                        notCreated != null -> stringResource(R.string.settings_linked_notes_folder_not_created, notCreated)
                        else -> null
                    },
                    modifier = Modifier.fillMaxWidth().testTag("linked_notes_folder"),
                )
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
            val root = folder.orEmpty()
            val rootName = root.ifEmpty { stringResource(R.string.settings_linked_notes_change_folder_vault_root) }
            Spacer(Modifier.height(20.dp))
            SectionLabel(stringResource(R.string.settings_linked_notes_section_dailies))
            // The Dailies folder as a vault path: the linked notes folder plus the picked subfolder.
            val dailiesIgnoredHint = rememberIgnoredTargetHint(
                listOf(root, settings.orgRoamDailiesDirectory.orEmpty().trim('/')).filter { it.isNotEmpty() }.joinToString("/"),
                isDir = true,
            )
            SettingsGroup {
                SettingsRow(spec = SettingSpecs.LinkedNotesDailiesLocation) {}
                Box(
                    Modifier
                        .fillMaxWidth()
                        .bringIntoViewRequester(dailiesInView)
                        .onSizeChanged { if (dailiesCleared) coroutineScope.launch { dailiesInView.bringIntoView() } }
                        .padding(start = 15.dp, end = 15.dp, bottom = 14.dp),
                ) {
                    FolderPickerField(
                        selected = settings.orgRoamDailiesDirectory,
                        onPick = { dailiesCleared = false; onSetDailiesDirectory(it) },
                        // Relative to the linked notes folder: only its subfolders are offered.
                        directories = remember(directories, root) { subfoldersOf(root, directories) },
                        // "" is the linked notes folder itself, so say which one.
                        rootLabel = if (root.isEmpty()) stringResource(R.string.directory_vault_root)
                        else stringResource(R.string.directory_folder_root, root),
                        placeholder = stringResource(R.string.settings_linked_notes_folder_placeholder),
                        isError = dailiesCleared,
                        supportingText = when {
                            dailiesCleared -> stringResource(R.string.settings_linked_notes_dailies_cleared, rootName)
                            settings.orgRoamDailiesDirectory == null -> stringResource(R.string.settings_linked_notes_dailies_prompt)
                            else -> dailiesIgnoredHint
                        },
                        prefix = root.takeIf { it.isNotEmpty() }?.let { "$it/" },
                        focusRequester = dailiesFocus,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("linked_notes_dailies_location")
                            .onFocusChanged { dailiesFieldFocused = it.hasFocus },
                    )
                }
            }
        }
    }
}

/**
 * Confirms switching to another linked notes folder (design §6a): existing files stay
 * where they are, the Dailies location will be cleared, and node template folders will
 * be reset to [newFolder]'s root. Cancelling changes nothing.
 */
@Composable
private fun ChangeFolderDialog(
    newFolder: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = MaterialTheme.grove
    val root = stringResource(R.string.settings_linked_notes_change_folder_vault_root)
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
                stringResource(R.string.settings_linked_notes_change_folder_body, newFolder.ifEmpty { root }),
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
