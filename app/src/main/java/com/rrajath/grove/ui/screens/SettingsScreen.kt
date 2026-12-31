package com.rrajath.grove.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrajath.grove.R
import com.rrajath.grove.ui.screens.settings.rememberSettingsReveal
import com.rrajath.grove.ui.screens.settings.SettingsRevealEffect
import com.rrajath.grove.ui.screens.settings.SettingsPageId
import com.rrajath.grove.ui.screens.settings.ProvideSettingsReveal
import com.rrajath.grove.ui.screens.settings.PrivacyPolicyRow
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.key
import com.rrajath.grove.ui.components.GroveTopBar
import com.rrajath.grove.ui.components.Pill
import com.rrajath.grove.ui.newbadge.NewAnchors
import com.rrajath.grove.ui.newbadge.MarkNewFeatureSeen
import com.rrajath.grove.ui.newbadge.NewDot
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.ui.components.PickerSearchField
import com.rrajath.grove.ui.screens.settings.ConnectGroup
import com.rrajath.grove.ui.screens.settings.WebsiteRow
import com.rrajath.grove.ui.screens.settings.InlineControl
import com.rrajath.grove.ui.screens.settings.RowDivider
import com.rrajath.grove.ui.screens.settings.SettingSpec
import com.rrajath.grove.ui.screens.settings.SettingsSearchResults
import com.rrajath.grove.ui.screens.settings.rememberSettingsSearchResults
import com.rrajath.grove.ui.screens.settings.SectionLabel
import com.rrajath.grove.ui.screens.settings.SettingsGroup
import com.rrajath.grove.ui.screens.settings.SettingsRow
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.util.backArrowGlyph

private data class SettingsPage(
    @StringRes val title: Int,
    @StringRes val description: Int,
    val onClick: () -> Unit,
    val badge: (@Composable () -> Unit)? = null,
)

/**
 * Settings hub (design spec §11, split into one page per section): a plain
 * list of pages rather than one long scroll, so each destination (Look and
 * Feel, Capture Templates, etc.) is its own back-stack entry.
 */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenNotebooks: () -> Unit,
    onOpenCaptureTemplates: () -> Unit,
    onOpenSync: () -> Unit,
    onOpenNotes: () -> Unit,
    onOpenAgenda: () -> Unit,
    onOpenClocking: () -> Unit,
    onOpenWidget: () -> Unit,
    onOpenReminders: () -> Unit,
    onOpenLinkedNotes: () -> Unit,
    onOpenAttachments: () -> Unit,
    onOpenSharing: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenBugReport: () -> Unit,
    onOpenTips: () -> Unit,
    onOpenWhatsNew: () -> Unit,
    onOpenDeveloper: () -> Unit,
    whatsNewHasUnseen: Boolean = false,
    settings: GroveSettings = GroveSettings(),
    inlineControls: Map<String, InlineControl> = emptyMap(),
    onOpenSetting: (SettingSpec) -> Unit = {},
) {
    val c = MaterialTheme.grove
    // Saved with the hub's back-stack entry, so coming back from a result keeps the
    // results up for changing several settings in a row.
    var query by rememberSaveable { mutableStateOf("") }
    val results = rememberSettingsSearchResults(query)
    val focusManager = LocalFocusManager.current
    // Leaving the hub retires the search field's NEW dot from its trail (menu glyph, drawer).
    MarkNewFeatureSeen(NewAnchors.SETTINGS_SEARCH)
    val pages = listOfNotNull(
        SettingsPage(
            R.string.settings_page_appearance_title,
            R.string.settings_page_appearance_summary,
            onClick = onOpenAppearance,
            badge = { NewDot(NewAnchors.SETTINGS_APPEARANCE) },
        ),
        SettingsPage(
            R.string.settings_page_notebooks_title,
            R.string.settings_page_notebooks_summary,
            onClick = onOpenNotebooks,
            badge = { NewDot(NewAnchors.SETTINGS_NOTEBOOKS) },
        ),
        SettingsPage(
            R.string.settings_page_capture_templates_title,
            R.string.settings_page_capture_templates_summary,
            onClick = onOpenCaptureTemplates,
            badge = { NewDot(NewAnchors.SETTINGS_CAPTURE_TEMPLATES) },
        ),
        SettingsPage(
            R.string.settings_page_sync_title,
            R.string.settings_page_sync_summary,
            onClick = onOpenSync,
            badge = { NewDot(NewAnchors.SETTINGS_SYNC) },
        ),
        SettingsPage(
            R.string.settings_page_notes_title,
            R.string.settings_page_notes_summary,
            onClick = onOpenNotes,
            badge = { NewDot(NewAnchors.SETTINGS_NOTES) },
        ),
        SettingsPage(
            R.string.settings_page_agenda_title,
            R.string.settings_page_agenda_summary,
            onOpenAgenda,
            badge = { NewDot(NewAnchors.SETTINGS_AGENDA) },
        ),
        SettingsPage(
            R.string.settings_page_clocking_title,
            R.string.settings_page_clocking_summary,
            onClick = onOpenClocking,
            badge = { NewDot(NewAnchors.SETTINGS_CLOCKING) },
        ),
        SettingsPage(
            R.string.settings_page_widget_title,
            R.string.settings_page_widget_summary,
            onClick = onOpenWidget,
            badge = { NewDot(NewAnchors.SETTINGS_WIDGET) },
        ),
        SettingsPage(
            R.string.settings_page_reminders_title,
            R.string.settings_page_reminders_summary,
            onClick = onOpenReminders,
            badge = { NewDot(NewAnchors.SETTINGS_REMINDERS) },
        ),
        SettingsPage(
            R.string.settings_page_linked_notes_title,
            R.string.settings_page_linked_notes_summary,
            onClick = onOpenLinkedNotes,
            badge = {
                Pill(text = stringResource(R.string.settings_badge_preview), fg = c.amber, bg = c.amberSoft)
                NewDot(NewAnchors.SETTINGS_LINKED_NOTES, Modifier.padding(start = 6.dp))
            },
        ),
        SettingsPage(
            R.string.settings_page_attachments_title,
            R.string.settings_page_attachments_summary,
            onClick = onOpenAttachments,
            badge = { NewDot(NewAnchors.SETTINGS_ATTACHMENTS) },
        ),
        SettingsPage(
            R.string.settings_page_sharing_title,
            R.string.settings_page_sharing_summary,
            onClick = onOpenSharing,
            badge = { NewDot(NewAnchors.SETTINGS_SHARING) },
        ),
        SettingsPage(
            R.string.settings_page_backup_title,
            R.string.settings_page_backup_summary,
            onOpenBackup,
            badge = { NewDot(NewAnchors.SETTINGS_BACKUP) },
        ),
    )

    // A result for a row of the hub itself clears the query and reveals the row here. Counted,
    // so that opening the same result again replays the reveal.
    var revealId by remember { mutableStateOf<String?>(null) }
    var revealCount by remember { mutableIntStateOf(0) }
    val scrollState = rememberScrollState()
    val reveal = rememberSettingsReveal(revealId)
    key(revealCount) { SettingsRevealEffect(reveal, scrollState) }

    Scaffold(
        containerColor = c.bg,
        topBar = {
            GroveTopBar(
                leading = { IconGlyph(backArrowGlyph(), onClick = onBack) },
                title = {
                    Text(
                        stringResource(R.string.nav_settings),
                        style = MaterialTheme.typography.titleLarge,
                        color = c.ink,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .onSizeChanged { reveal.viewportHeight = it.height }
                .verticalScroll(scrollState)
                .onGloballyPositioned { reveal.content = it }
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            PickerSearchField(
                query = query,
                onQueryChange = { query = it },
                placeholder = stringResource(R.string.settings_search_placeholder),
                modifier = Modifier.testTag("settings_search_field"),
            )
            Spacer(Modifier.height(12.dp))
            if (query.isNotBlank()) {
                SettingsSearchResults(
                    query = query,
                    results = results,
                    settings = settings,
                    inlineControls = inlineControls,
                    onOpen = { spec ->
                        // The field's cursor handle lives in a Popup outside the exit transition.
                        focusManager.clearFocus(force = true)
                        if (spec.page == SettingsPageId.ABOUT) {
                            query = ""
                            revealId = spec.id
                            revealCount++
                        } else {
                            onOpenSetting(spec)
                        }
                    },
                )
            } else {
                SettingsGroup {
                    pages.forEachIndexed { i, page ->
                        if (i > 0) RowDivider()
                        SettingsRow(
                            label = stringResource(page.title),
                            description = stringResource(page.description),
                            labelBadge = page.badge,
                            onClick = page.onClick,
                        ) {
                            Text("›", fontFamily = PlexMono, fontSize = 14.sp, color = c.ink2)
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                SectionLabel(stringResource(R.string.settings_section_help))
                SettingsGroup {
                    SettingsRow(
                        label = stringResource(R.string.settings_page_bug_report_title),
                        description = stringResource(R.string.settings_page_bug_report_summary),
                        onClick = onOpenBugReport,
                    ) {
                        Text("›", fontFamily = PlexMono, fontSize = 14.sp, color = c.ink2)
                    }
                    RowDivider()
                    SettingsRow(
                        label = stringResource(R.string.settings_page_tips_title),
                        description = stringResource(R.string.settings_page_tips_summary),
                        labelBadge = { NewDot(NewAnchors.SETTINGS_TIPS) },
                        onClick = onOpenTips,
                    ) {
                        Text("›", fontFamily = PlexMono, fontSize = 14.sp, color = c.ink2)
                    }
                }

                // Both links leave the app, so seeing them on the hub is as far as the user
                // can "reach" them: leaving the hub with them shown retires their NEW dots.
                MarkNewFeatureSeen(NewAnchors.SETTINGS_CONNECT)
                MarkNewFeatureSeen(NewAnchors.SETTINGS_ABOUT_WEBSITE)

                Spacer(Modifier.height(10.dp))
                SectionLabel(
                    stringResource(R.string.settings_section_connect),
                    trailing = { NewDot(NewAnchors.SETTINGS_CONNECT) },
                )
                ConnectGroup()

                Spacer(Modifier.height(10.dp))
                SectionLabel(stringResource(R.string.settings_section_about))
                ProvideSettingsReveal(reveal) {
                    SettingsGroup {
                        WebsiteRow()
                        RowDivider()
                        PrivacyPolicyRow()
                        RowDivider()
                        SettingsRow(
                            label = stringResource(R.string.settings_page_whats_new_title),
                            description = stringResource(R.string.settings_page_whats_new_summary),
                            labelBadge = if (whatsNewHasUnseen) ({ UnseenDot() }) else null,
                            onClick = onOpenWhatsNew,
                        ) {
                            Text("›", fontFamily = PlexMono, fontSize = 14.sp, color = c.ink2)
                        }
                        RowDivider()
                        SettingsRow(
                            label = stringResource(R.string.app_name),
                            description = stringResource(R.string.settings_about_version, com.rrajath.grove.BuildConfig.VERSION_NAME),
                        ) {
                            Text(
                                com.rrajath.grove.BuildConfig.APPLICATION_ID,
                                fontFamily = PlexMono, fontSize = 11.5.sp, color = c.ink3,
                            )
                        }
                    }
                }

                if (com.rrajath.grove.BuildConfig.DEBUG) {
                    Spacer(Modifier.height(10.dp))
                    SectionLabel(stringResource(R.string.settings_section_developer))
                    SettingsGroup {
                        SettingsRow(
                            label = stringResource(R.string.settings_page_developer_title),
                            description = stringResource(R.string.settings_page_developer_summary),
                            onClick = onOpenDeveloper,
                        ) {
                            Text("›", fontFamily = PlexMono, fontSize = 14.sp, color = c.ink2)
                        }
                    }
                }

            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** The 7dp accent dot marking the What's New row while a release the user hasn't opened
 *  the screen for has shipped. Mirrors `ui/newbadge`'s NewDot, but is driven by the
 *  last-seen-changelog build rather than the NEW-feature registry. */
@Composable
private fun UnseenDot() {
    Box(
        Modifier
            .size(7.dp)
            .clip(CircleShape)
            .background(MaterialTheme.grove.accent),
    )
}
