package com.rrajath.grove.ui.screens.settings

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rrajath.grove.R
import com.rrajath.grove.ui.screens.SyncProgressBar
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove

/** The questions and the folder picker of [viewModel], over whichever screen starts them. */
@Composable
internal fun LeaveServerDialogs(viewModel: LeaveServerViewModel) {
    val pick = rememberFolderPicker(persist = true, viewModel::pick)
    val isChoosingFolder by viewModel.isChoosingFolder.collectAsStateWithLifecycle()
    LaunchedEffect(isChoosingFolder) {
        if (isChoosingFolder) {
            viewModel.folderPickerOpened()
            pick()
        }
    }
    val state by viewModel.prompt.state.collectAsStateWithLifecycle()
    state?.let { PendingChangesDialog(it, viewModel.prompt) }
}

/** Asks for a folder. [persist] keeps access to it for good, as a vault's folder needs. */
@Composable
private fun rememberFolderPicker(persist: Boolean, onPicked: (treeUri: String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            if (persist) {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            onPicked(uri.toString())
        }
    }
    return { picker.launch(null) }
}

@Composable
internal fun PendingChangesDialog(state: PendingPromptState, prompt: PendingChangesPrompt) {
    val export = rememberFolderPicker(persist = false, prompt::export)
    PendingChangesDialog(
        state, onCancel = prompt::cancel, onGoAhead = prompt::goAhead, onExport = export, onSyncNow = prompt::syncNow,
    )
}

/** Asks before the vault leaves its server or changes to another one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PendingChangesDialog(
    state: PendingPromptState,
    onCancel: () -> Unit,
    onGoAhead: () -> Unit,
    onExport: () -> Unit,
    onSyncNow: () -> Unit,
) {
    val c = MaterialTheme.grove
    AlertDialog(
        onDismissRequest = { if (state.progress == null) onCancel() }, // A stray tap shouldn't stop an export.
        containerColor = c.surface,
        shape = RoundedCornerShape(18.dp),
        title = {
            Text(
                if (state.confirmDiscard) {
                    pluralStringResource(R.plurals.remote_discard_title, state.changes, state.changes)
                } else {
                    stringResource(
                        when (state.reason) {
                            ServerChange.ADDRESS -> R.string.remote_change_address_title
                            ServerChange.ACCOUNT -> R.string.remote_change_account_title
                            ServerChange.LOCAL_FOLDER -> R.string.remote_switch_folder_title
                            ServerChange.DISCONNECT -> R.string.remote_disconnect_title
                        },
                    )
                },
                fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = c.ink,
            )
        },
        text = {
            Column {
                Text(
                    promptText(state),
                    fontFamily = PlexSans, fontSize = 13.5.sp, lineHeight = 1.5.em, color = c.ink2,
                )
                state.progress?.let {
                    SyncProgressBar(it.done, it.total, Modifier.padding(top = 10.dp).fillMaxWidth())
                }
            }
        },
        confirmButton = {
            FlowRow(horizontalArrangement = Arrangement.End) {
                DialogAction(R.string.action_cancel, !state.isBusy || state.progress != null, c.accent, "pending_cancel", onCancel)
                if (state.progress == null) PromptActions(state, onGoAhead, onExport, onSyncNow)
            }
        },
    )
}

@Composable
private fun PromptActions(
    state: PendingPromptState, onGoAhead: () -> Unit, onExport: () -> Unit, onSyncNow: () -> Unit,
) {
    val c = MaterialTheme.grove
    val isIdle = !state.isBusy
    val goAhead = @Composable {
        val label = when {
            state.confirmDiscard -> R.string.remote_pending_discard
            state.reason.replacesNotes -> R.string.remote_change_continue
            state.losesChanges -> R.string.remote_pending_discard
            state.reason == ServerChange.LOCAL_FOLDER -> R.string.remote_switch_folder_choose
            else -> R.string.remote_disconnect
        }
        val isDanger = state.losesChanges || state.reason == ServerChange.DISCONNECT
        DialogAction(label, isIdle, if (isDanger) c.red else c.accent, "pending_go_ahead", onGoAhead)
    }
    val canStillExport = state.canExport && state.exported == null && !state.confirmDiscard
    val export = @Composable {
        if (canStillExport) {
            val label = if (state.reason.replacesNotes) R.string.remote_export_all else R.string.remote_pending_export
            DialogAction(label, isIdle, c.accent, "pending_export", onExport)
        }
    }
    // Going ahead comes last only when nothing is lost by it.
    if (state.losesChanges) {
        goAhead()
        export()
        if (state.canSync && !state.confirmDiscard) {
            val label = if (state.isBusy) R.string.server_syncing else R.string.server_sync_now
            DialogAction(label, isIdle, c.accent, "pending_sync", onSyncNow)
        }
    } else {
        export()
        goAhead()
    }
}

@Composable
private fun promptText(state: PendingPromptState): String {
    state.progress?.let {
        return pluralStringResource(R.plurals.remote_export_progress, it.total, it.done, it.total)
    }
    if (state.confirmDiscard) return stringResource(R.string.remote_discard_body)
    val replaces = state.reason.replacesNotes
    val changes = state.changes
    val first = listOfNotNull(
        when (state.failure) {
            PendingPromptState.Failure.SYNC -> stringResource(R.string.remote_pending_sync_failed)
            PendingPromptState.Failure.EXPORT -> stringResource(
                if (replaces) R.string.remote_export_all_failed else R.string.remote_pending_export_failed,
            )
            PendingPromptState.Failure.CHANGE -> stringResource(R.string.remote_pending_change_failed)
            null -> null
        },
        state.exported?.let {
            pluralStringResource(if (replaces) R.plurals.remote_exported_all else R.plurals.remote_exported, it, it)
        },
        if (state.losesChanges) pluralStringResource(R.plurals.remote_pending_body, changes, changes) else null,
        when {
            !state.losesChanges || !replaces -> null
            state.reason == ServerChange.ADDRESS -> pluralStringResource(R.plurals.remote_change_address_lost, changes)
            else -> pluralStringResource(R.plurals.remote_change_account_lost, changes)
        },
    ).joinToString(" ")
    val outcome = stringResource(
        when (state.reason) {
            ServerChange.ADDRESS -> R.string.remote_change_address_body
            ServerChange.ACCOUNT -> R.string.remote_change_account_body
            ServerChange.LOCAL_FOLDER -> R.string.remote_switch_folder_body
            ServerChange.DISCONNECT -> R.string.remote_disconnect_body
        },
    )
    val gap = if (state.losesChanges && replaces) "\n\n" else " "
    return if (first.isEmpty()) outcome else first + gap + outcome
}

@Composable
private fun DialogAction(label: Int, enabled: Boolean, color: Color, tag: String, onClick: () -> Unit) =
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.testTag(tag)) {
        Text(
            stringResource(label),
            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
            color = if (enabled) color else MaterialTheme.grove.ink3,
        )
    }
