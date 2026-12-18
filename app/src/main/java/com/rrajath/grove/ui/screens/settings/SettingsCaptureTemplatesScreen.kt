package com.rrajath.grove.ui.screens.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rrajath.grove.R
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.TemplateKind
import com.rrajath.grove.capture.dailiesPatternMismatch
import com.rrajath.grove.capture.sectionLabel
import com.rrajath.grove.capture.isShown
import com.rrajath.grove.capture.withLinkedNotesFolders
import com.rrajath.grove.linkednotes.LinkedNotesFeatures
import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.ui.capture.TemplatesViewModel

/**
 * Settings § Capture Templates: one section per [TemplateKind] (Org capture, Roam nodes,
 * Dailies), each with its own "+ Add", then the "Capture from notification" group. A
 * section shows only while its kind [TemplateKind.isShown] for [linkedNotes]: Roam nodes
 * once the linked notes folder is picked, Dailies once the Dailies location is set too.
 * Hidden sections' templates are kept, not deleted.
 */
@Composable
fun SettingsCaptureTemplatesScreen(
    settings: GroveSettings,
    /** The linked-notes gates the Roam nodes and Dailies sections follow. */
    linkedNotes: LinkedNotesFeatures,
    /** Resolves the template folders shown on each row (relative to the linked notes folder). */
    linkedNotesScope: LinkedNotesScope,
    onBack: () -> Unit,
    onEditTemplate: (String) -> Unit,
    onAddTemplate: (TemplateKind) -> Unit,
    onSetCaptureNotification: (Boolean) -> Unit,
    templatesViewModel: TemplatesViewModel = viewModel(factory = TemplatesViewModel.Factory),
) {
    val templates by templatesViewModel.templates.collectAsStateWithLifecycle()
    SettingsPageScaffold(title = stringResource(R.string.settings_page_capture_templates_title), onBack = onBack) {
        CaptureTemplatesContent(
            settings = settings,
            linkedNotes = linkedNotes,
            linkedNotesScope = linkedNotesScope,
            templates = templates,
            onEditTemplate = onEditTemplate,
            onAddTemplate = onAddTemplate,
            onMove = templatesViewModel::move,
            onDelete = templatesViewModel::delete,
            onSetCaptureNotification = onSetCaptureNotification,
        )
    }
}

/** The page's sections, in order: every [TemplateKind] that [TemplateKind.isShown] for [linkedNotes]. */
internal fun shownTemplateKinds(linkedNotes: LinkedNotesFeatures): List<TemplateKind> =
    TemplateKind.entries.filter { it.isShown(linkedNotes) }

/** The page body, split out so tests can render it over a plain list. */
@Composable
internal fun CaptureTemplatesContent(
    settings: GroveSettings,
    linkedNotes: LinkedNotesFeatures,
    templates: List<CaptureTemplate>,
    onEditTemplate: (String) -> Unit,
    onAddTemplate: (TemplateKind) -> Unit,
    onMove: (id: String, delta: Int) -> Unit,
    onDelete: (String) -> Unit,
    onSetCaptureNotification: (Boolean) -> Unit,
    /** The rows show each template's folder as a vault path resolved through this scope. */
    linkedNotesScope: LinkedNotesScope = LinkedNotesScope.Off,
) {
    // Rows show where a capture writes: node folders and the Dailies location resolved
    // inside the linked notes folder, the Dailies location in place of a Dailies
    // template's stored folder.
    val shown = remember(templates, linkedNotesScope, settings.orgRoamDailiesDirectory) {
        templates.withLinkedNotesFolders(linkedNotesScope, settings.orgRoamDailiesDirectory)
    }
    val kinds = shownTemplateKinds(linkedNotes)
    kinds.forEach { kind ->
        TemplateSection(
            kind = kind,
            templates = shown,
            onEditTemplate = onEditTemplate,
            onAdd = { onAddTemplate(kind) },
            onMove = onMove,
            onDelete = onDelete,
        )
        Spacer(Modifier.height(20.dp))
    }
    SettingsGroup {
        val notifPermission = androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
        ) { granted -> if (granted) onSetCaptureNotification(true) }
        ToggleRow(
            spec = SettingSpecs.TemplatesNotification,
            checked = settings.captureNotification,
        ) { enabled ->
            when {
                !enabled -> onSetCaptureNotification(false)
                // No runtime permission below API 33: requesting it is always denied.
                android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU ->
                    onSetCaptureNotification(true)
                else -> notifPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}

@Composable
private fun TemplateSection(
    kind: TemplateKind,
    templates: List<CaptureTemplate>,
    onEditTemplate: (String) -> Unit,
    onAdd: () -> Unit,
    onMove: (id: String, delta: Int) -> Unit,
    onDelete: (String) -> Unit,
) {
    val title = stringResource(kind.sectionLabel)
    SectionLabel(
        text = title,
        action = {
            SectionAddAction(
                label = stringResource(R.string.settings_templates_add),
                description = stringResource(R.string.settings_templates_add_description, title),
                modifier = Modifier.testTag("templates_add_${kind.name}"),
                onClick = onAdd,
            )
        },
    )
    val section = templates.filter { it.kind == kind }
    // An empty section shows only its header: an empty card would read as a broken row.
    if (section.isEmpty()) return
    val mismatch = stringResource(R.string.template_dailies_pattern_mismatch)
    SettingsGroup {
        section.forEachIndexed { i, template ->
            if (i > 0) RowDivider()
            TemplateSettingsRow(
                template = template,
                onEdit = { onEditTemplate(template.id) },
                onMoveUp = if (i > 0) ({ onMove(template.id, -1) }) else null,
                onMoveDown = if (i < section.lastIndex) ({ onMove(template.id, +1) }) else null,
                onDelete = { onDelete(template.id) },
                warning = mismatch.takeIf { dailiesPatternMismatch(template, templates) },
                modifier = Modifier.testTag("template_row_${kind.name}_${template.id}"),
            )
        }
    }
}
