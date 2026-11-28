package com.rrajath.grove.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrajath.grove.R
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.settings.ClockCardPlacement
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.ui.components.DropdownPicker
import com.rrajath.grove.ui.newbadge.MarkNewFeatureSeen
import com.rrajath.grove.ui.newbadge.NewAnchors
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove

/** Settings § Clocking: how clocking in and out behaves, and where the running clock shows. */
@Composable
fun SettingsClockingScreen(
    settings: GroveSettings,
    onBack: () -> Unit,
    onSetClockInState: (String?) -> Unit,
    onSetClockOutState: (String?) -> Unit,
    onSetClockOutWhenDone: (Boolean) -> Unit,
    onSetDiscardZeroClocks: (Boolean) -> Unit,
    onSetClockNotification: (Boolean) -> Unit,
    onSetClockCardPlacement: (ClockCardPlacement) -> Unit,
) {
    // Leaving the page retires the Clocking NEW dot from its whole trail
    // (menu glyph, drawer, Settings hub row).
    MarkNewFeatureSeen(NewAnchors.SETTINGS_CLOCKING_PAGE)
    val keywords = remember(settings.todoKeywords) { OrgKeywords.parse(settings.todoKeywords) }
    SettingsPageScaffold(title = stringResource(R.string.settings_page_clocking_title), onBack = onBack) {
        SectionLabel(stringResource(R.string.settings_clocking_section_states))
        SettingsGroup {
            // A clock-in state is a working state, so only todo-type keywords;
            // clocking out may close the task, so any keyword.
            ClockStatePicker(
                spec = SettingSpecs.ClockingInState,
                options = keywords.active,
                selected = settings.clockInState,
                onSelect = onSetClockInState,
            )
            RowDivider()
            ClockStatePicker(
                spec = SettingSpecs.ClockingOutState,
                options = keywords.all,
                selected = settings.clockOutState,
                onSelect = onSetClockOutState,
            )
            RowDivider()
            ToggleRow(
                spec = SettingSpecs.ClockingOutWhenDone,
                checked = settings.clockOutWhenDone,
                onToggle = onSetClockOutWhenDone,
            )
            RowDivider()
            ToggleRow(
                spec = SettingSpecs.ClockingDiscardZero,
                checked = settings.discardZeroClocks,
                onToggle = onSetDiscardZeroClocks,
            )
        }
        Spacer(Modifier.height(20.dp))

        SectionLabel(stringResource(R.string.settings_clocking_section_running))
        SettingsGroup {
            ToggleRow(
                spec = SettingSpecs.ClockingNotification,
                checked = settings.clockNotification,
                onToggle = onSetClockNotification,
            )
            RowDivider()
            ClockCardPlacementPicker(settings.clockCardPlacement, onSetClockCardPlacement)
        }
    }
}

/** Where the running clock's card shows: Notebooks, the sidebar, both or neither. */
@Composable
private fun ClockCardPlacementPicker(selected: ClockCardPlacement, onSelect: (ClockCardPlacement) -> Unit) {
    val c = MaterialTheme.grove
    val spec = SettingSpecs.ClockingCardPlacement
    Column(Modifier.settingAnchor(spec).padding(horizontal = 15.dp, vertical = 10.dp)) {
        Text(
            spec.labelText(),
            fontFamily = PlexSans, fontWeight = FontWeight.Medium,
            fontSize = 14.5.sp, color = c.ink,
            modifier = Modifier.padding(bottom = 2.dp),
        )
        Text(
            spec.descriptionText().orEmpty(),
            fontFamily = PlexSans, fontSize = 12.sp, color = c.ink2,
            modifier = Modifier.padding(bottom = 10.dp),
        )
        DropdownPicker(
            options = ClockCardPlacement.entries.map { stringResource(it.labelRes) },
            selectedIndex = ClockCardPlacement.entries.indexOf(selected),
            onSelect = { onSelect(ClockCardPlacement.entries[it]) },
            modifier = Modifier.fillMaxWidth().testTag("settings_clock_card_placement"),
        )
    }
}

/**
 * A keyword dropdown with an "Unchanged" first choice (null). The keywords come from
 * Settings › Notes and are org syntax, so they show as typed.
 */
@Composable
private fun ClockStatePicker(
    spec: SettingSpec,
    options: List<String>,
    selected: String?,
    onSelect: (String?) -> Unit,
) {
    val c = MaterialTheme.grove
    Column(Modifier.settingAnchor(spec).padding(horizontal = 15.dp, vertical = 10.dp)) {
        Text(
            spec.labelText(),
            fontFamily = PlexSans, fontWeight = FontWeight.Medium,
            fontSize = 14.5.sp, color = c.ink,
            modifier = Modifier.padding(bottom = 2.dp),
        )
        Text(
            spec.descriptionText().orEmpty(),
            fontFamily = PlexSans, fontSize = 12.sp, color = c.ink2,
            modifier = Modifier.padding(bottom = 10.dp),
        )
        val choices = listOf<String?>(null) + options
        val unchanged = stringResource(R.string.settings_clock_state_unchanged)
        DropdownPicker(
            options = choices.map { it ?: unchanged },
            selectedIndex = choices.indexOf(selected).coerceAtLeast(0),
            onSelect = { onSelect(choices[it]) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
