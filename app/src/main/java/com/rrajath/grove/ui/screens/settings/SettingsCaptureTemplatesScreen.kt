package com.rrajath.grove.ui.screens.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.ui.capture.TemplatesViewModel

/**
 * Settings § Capture Templates: one section per [TemplateKind] (Org capture, Roam nodes,
 * Dailies), each with its own "+ Add", then the "Capture from notification" group. The
 * Roam sections are hidden, not deleted, while Roam features are off.
 */
@Composable
fun SettingsCaptureTemplatesScreen(
    settings: GroveSettings,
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
            templates = templates,
            onEditTemplate = onEditTemplate,
            onAddTemplate = onAddTemplate,
            onMove = templatesViewModel::move,
            onDelete = templatesViewModel::delete,
            onSetCaptureNotification = onSetCaptureNotification,
        )
    }
}

/** The page body, split out so tests can render it over a plain list. */
@Composable
internal fun CaptureTemplatesContent(
    settings: GroveSettings,
    templates: List<CaptureTemplate>,
    onEditTemplate: (String) -> Unit,
    onAddTemplate: (TemplateKind) -> Unit,
    onMove: (id: String, delta: Int) -> Unit,
    onDelete: (String) -> Unit,
    onSetCaptureNotification: (Boolean) -> Unit,
) {
    val kinds = if (settings.roamFeaturesEnabled) TemplateKind.entries else listOf(TemplateKind.PLAIN)
    kinds.forEach { kind ->
        TemplateSection(
            kind = kind,
            templates = templates,
            dailiesDirectory = settings.dailiesDirectory,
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
    dailiesDirectory: String,
    onEditTemplate: (String) -> Unit,
    onAdd: () -> Unit,
    onMove: (id: String, delta: Int) -> Unit,
    onDelete: (String) -> Unit,
) {
    val title = stringResource(
        when (kind) {
            TemplateKind.PLAIN -> R.string.settings_templates_section_org
            TemplateKind.ROAM_NODE -> R.string.settings_templates_section_roam
            TemplateKind.DAILY -> R.string.settings_templates_section_dailies
        },
    )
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
                dailiesDirectory = dailiesDirectory,
                warning = mismatch.takeIf { dailiesPatternMismatch(template, templates) },
                modifier = Modifier.testTag("template_row_${kind.name}_${template.id}"),
            )
        }
    }
}
