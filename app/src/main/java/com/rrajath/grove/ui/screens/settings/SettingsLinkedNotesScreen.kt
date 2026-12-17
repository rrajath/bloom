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
 * holds only the Dailies location (relative to the folder). The toggles and
 * Dailies appear only once a folder is picked ([GroveSettings.linkedNotesEnabled]),
 * and every toggle is also gated on that at its call sites in `GroveApp`. The day
 * file name pattern and header come from the first Dailies capture template (see
 * `dailies/DailiesConfig`).
 */
@Composable
fun SettingsLinkedNotesScreen(
    settings: GroveSettings,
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
    // Same buffering for the folder. Blank means no folder picked yet, so it never clears one.
    var folderText by remember(settings.orgRoamFolder) { mutableStateOf(settings.orgRoamFolder.orEmpty()) }

    DisposableEffect(Unit) {
        onDispose {
            if (dailiesDirectoryText != settings.orgRoamDailiesDirectory) onSetDailiesDirectory(dailiesDirectoryText)
            val folder = folderText.trim('/').ifEmpty { null }
            if (folder != null && folder != settings.orgRoamFolder) onSetFolder(folder)
        }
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
                Box(Modifier.fillMaxWidth().padding(start = 15.dp, end = 15.dp, bottom = 14.dp)) {
                    DirectoryField(
                        value = folderText,
                        onValueChange = { folderText = it },
                        directories = directories,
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
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { dailiesFieldFocused = it.isFocused },
                    )
                }
            }
        }
    }
}
