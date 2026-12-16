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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.ui.components.Pill
import com.rrajath.grove.ui.newbadge.MarkNewFeatureSeen
import com.rrajath.grove.ui.newbadge.NewAnchors
import com.rrajath.grove.ui.newbadge.NewDot
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import kotlinx.coroutines.delay

/**
 * Settings § Linked Notes (preview): a master toggle plus three sub-toggles
 * for the Backlinks bar, inline auto-link suggestions, and
 * opening small files as one note. Every sub-toggle is gated on
 * [GroveSettings.roamFeaturesEnabled] as well as its own stored value — see call
 * sites in `GroveApp` (all `settings.roamFeaturesEnabled && settings.roamX`).
 * A separate "Dailies" section below it holds only the Dailies location, gated
 * on the same master toggle. The day file name pattern and header come from the
 * first Dailies capture template (see `dailies/DailiesConfig`).
 */
@Composable
fun SettingsLinkedNotesScreen(
    settings: GroveSettings,
    directories: List<String>,
    onBack: () -> Unit,
    onSetRoamFeaturesEnabled: (Boolean) -> Unit,
    onSetRoamShowBacklinks: (Boolean) -> Unit,
    onSetRoamShowSuggestions: (Boolean) -> Unit,
    onSetRoamOpenWholeFile: (Boolean) -> Unit,
    onSetDailiesDirectory: (String) -> Unit,
) {
    val c = MaterialTheme.grove

    // Buffered locally and committed when this screen leaves composition, rather than
    // bound straight to `settings.dailies*` (a DataStore-backed flow): pushing every
    // keystroke through the async write races the round trip, so a recomposition that
    // still sees the pre-write value can undo what was just typed. Same rationale as
    // Settings § Notebooks' ignore-list field and § Notes' todoKeywords field.
    var dailiesDirectoryText by remember(settings.dailiesDirectory) { mutableStateOf(settings.dailiesDirectory) }
    var dailiesFieldFocused by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            if (dailiesDirectoryText != settings.dailiesDirectory) onSetDailiesDirectory(dailiesDirectoryText)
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
            ToggleRow(
                spec = SettingSpecs.LinkedNotesEnable,
                checked = settings.roamFeaturesEnabled,
                onToggle = onSetRoamFeaturesEnabled,
            )
            if (settings.roamFeaturesEnabled) {
                RowDivider()
                ToggleRow(
                    spec = SettingSpecs.LinkedNotesBacklinks,
                    checked = settings.roamShowBacklinks,
                    onToggle = onSetRoamShowBacklinks,
                )
                RowDivider()
                ToggleRow(
                    spec = SettingSpecs.LinkedNotesSuggestions,
                    checked = settings.roamShowSuggestions,
                    onToggle = onSetRoamShowSuggestions,
                )
                RowDivider()
                ToggleRow(
                    spec = SettingSpecs.LinkedNotesWholeFile,
                    checked = settings.roamOpenWholeFile,
                    labelBadge = { NewDot(NewAnchors.SETTINGS_LINKED_NOTES_WHOLE_FILE, Modifier.padding(start = 6.dp)) },
                    onToggle = onSetRoamOpenWholeFile,
                )
            }
        }

        if (settings.roamFeaturesEnabled) {
            Spacer(Modifier.height(20.dp))
            SectionLabel(stringResource(R.string.settings_linked_notes_section_dailies))
            SettingsGroup {
                SettingsRow(spec = SettingSpecs.LinkedNotesDailiesLocation) {}
                Box(Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 0.dp)) {
                    com.rrajath.grove.ui.components.DirectoryField(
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
