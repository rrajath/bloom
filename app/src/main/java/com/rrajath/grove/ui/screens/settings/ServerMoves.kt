package com.rrajath.grove.ui.screens.settings

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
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
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rrajath.grove.R
import com.rrajath.grove.sync.remote.CopyProgress
import com.rrajath.grove.sync.remote.CopyQuestions
import com.rrajath.grove.sync.remote.MoveOnSummary
import com.rrajath.grove.ui.screens.BannerActionRow
import com.rrajath.grove.ui.screens.BannerTone
import com.rrajath.grove.ui.screens.ConflictWarningBanner
import com.rrajath.grove.ui.screens.FileList
import com.rrajath.grove.ui.screens.FileRow
import com.rrajath.grove.ui.screens.ProgressCard
import com.rrajath.grove.ui.screens.isolated
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.vault.SyncProgress

private const val DIFFERING_SHOWN = 50

/** "inbox.org could not be copied. [consequence]", or only [consequence] when it wasn't one file. */
@Composable
internal fun copyFailedText(path: String?, consequence: String): String =
    if (path == null) consequence else stringResource(R.string.remote_copy_failed_file, isolated(path), consequence)

@Composable
private fun HelpText(text: String) = Text(
    text,
    fontFamily = PlexSans, fontSize = 12.sp, lineHeight = 1.5.em, color = MaterialTheme.grove.ink2,
    modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 12.dp),
)

@Composable
private fun CopyingCard(progress: CopyProgress) = ProgressCard(
    stringResource(R.string.server_first_sync), SyncProgress(progress.done, progress.total, progress.path),
    Modifier.padding(bottom = 12.dp),
)

/** Says what putting the vault on a server will do, then shows the copying. */
@Composable
internal fun MoveOnSummaryContent(
    summary: MoveOnSummary,
    copying: CopyProgress?,
    onStart: () -> Unit,
    onCancel: () -> Unit,
) = SettingsPageScaffold(title = stringResource(R.string.remote_summary_title), onBack = onCancel) {
    HelpText(stringResource(R.string.remote_summary_intro))
    Box(Modifier.padding(bottom = 12.dp)) {
        SettingsGroup {
            CountRow(R.string.remote_summary_upload, R.string.remote_summary_upload_hint, summary.onlyHere)
            RowDivider()
            CountRow(R.string.remote_summary_download, R.string.remote_summary_download_hint, summary.onlyOnServer)
            RowDivider()
            CountRow(R.string.remote_summary_both, R.string.remote_summary_both_hint, summary.onBoth)
        }
    }
    if (copying != null) {
        CopyingCard(copying)
    } else {
        SetupButton(
            label = stringResource(R.string.remote_summary_start),
            enabled = true, primary = true, tag = "move_on_start", onClick = onStart,
        )
    }
    SetupButton(
        label = stringResource(R.string.action_cancel),
        enabled = true, primary = false, tag = "move_on_cancel", onClick = onCancel,
    )
}

@Composable
private fun CountRow(label: Int, hint: Int, count: Int) =
    SettingsRow(label = stringResource(label), description = stringResource(hint)) {
        Text("$count", fontFamily = PlexMono, fontSize = 12.sp, color = MaterialTheme.grove.accent) // i18n: a number
    }

/** Settings › Sync › Local folder, while the vault is on a server. Closes itself once the vault has moved. */
@Composable
internal fun MoveOffScreen(
    onBack: () -> Unit,
    onResolve: (note: String) -> Unit,
    viewModel: MoveOffViewModel = viewModel(factory = MoveOffViewModel.Factory),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.isDone) { if (state.isDone) onBack() }
    LifecycleResumeEffect(viewModel) {
        viewModel.refresh()
        onPauseOrDispose {}
    }
    val pick = rememberFolderPicker(persist = true, viewModel::pick)
    val questions = state.questions
    if (questions != null) {
        BackHandler(enabled = state.progress == null, onBack = viewModel::back)
        MoveOffQuestions(
            state, questions,
            onBack = if (state.progress == null) viewModel::back else onBack,
            onOverwrite = viewModel::setOverwrite, onKeepsName = viewModel::setKeepsName, onMove = viewModel::move,
        )
    } else {
        MoveOffStart(
            state, onBack = onBack, onPick = pick, onSyncNow = viewModel::syncNow,
            onResolve = { state.conflicts.firstOrNull()?.let(onResolve) },
        )
    }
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
internal fun MoveOffStart(
    state: MoveOffState,
    onBack: () -> Unit,
    onPick: () -> Unit,
    onSyncNow: () -> Unit,
    onResolve: () -> Unit,
) = SettingsPageScaffold(title = stringResource(R.string.remote_move_off_title), onBack = onBack) {
    val pending = state.pending ?: 0
    val included = if (pending > 0) pluralStringResource(R.plurals.remote_move_off_pending, pending, pending) else null
    HelpText(
        listOfNotNull(
            stringResource(R.string.remote_move_off_body, stringResource(R.string.app_name)), included,
        ).joinToString(" "),
    )
    if (state.conflicts.isNotEmpty()) {
        val count = state.conflicts.size
        ConflictWarningBanner(
            title = stringResource(R.string.remote_move_off_blocked_title),
            text = pluralStringResource(R.plurals.remote_move_off_blocked, count, count),
            modifier = Modifier.padding(bottom = 12.dp).testTag("move_off_blocked"),
            tone = BannerTone.BAD,
        ) { BannerActionRow(stringResource(R.string.remote_move_off_resolve), "move_off_resolve", onResolve) }
    }
    MoveOffFailureBanner(state.failure)
    if (state.progress != null) {
        CopyingCard(state.progress)
        HelpText(stringResource(R.string.remote_move_off_leave_note))
    } else {
        SetupButton(
            label = stringResource(
                if (state.isComparing) R.string.remote_move_off_comparing else R.string.remote_move_off_choose,
            ),
            enabled = state.canPick, primary = true, tag = "move_off_choose", onClick = onPick,
        )
        if (state.canSync && pending > 0 && state.conflicts.isEmpty()) {
            SetupButton(
                label = stringResource(if (state.isSyncing) R.string.server_syncing else R.string.server_sync_now),
                enabled = !state.isBusy, primary = false, tag = "move_off_sync", onClick = onSyncNow,
            )
        }
    }
}

@Composable
private fun MoveOffFailureBanner(failure: MoveOffFailure?) {
    if (failure == null) return
    ConflictWarningBanner(
        title = stringResource(R.string.remote_copy_failed_title),
        text = copyFailedText(
            failure.path, stringResource(R.string.remote_copy_failed_body_off, stringResource(R.string.app_name)),
        ),
        modifier = Modifier.padding(bottom = 12.dp),
        tone = BannerTone.BAD,
    )
}

/** What the folder has that differs, and names it may not tell apart. Nothing is written before [onMove]. */
@Composable
internal fun MoveOffQuestions(
    state: MoveOffState,
    questions: CopyQuestions,
    onBack: () -> Unit,
    onOverwrite: (Boolean) -> Unit,
    onKeepsName: (String) -> Unit,
    onMove: () -> Unit,
) = SettingsPageScaffold(title = stringResource(R.string.remote_differing_title), onBack = onBack) {
    MoveOffFailureBanner(state.failure)
    if (state.progress != null) {
        CopyingCard(state.progress)
        HelpText(stringResource(R.string.remote_move_off_leave_note))
        return@SettingsPageScaffold
    }
    if (questions.differing.isNotEmpty()) {
        HelpText(stringResource(R.string.remote_differing_body))
        FileList(questions.differing.size, DIFFERING_SHOWN) {
            FileRow(questions.differing[it], stringResource(R.string.remote_differing_row))
        }
        Row(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                SetupButton(
                    stringResource(R.string.remote_differing_overwrite), enabled = true, primary = state.overwrite,
                    tag = "move_off_overwrite", selected = state.overwrite, onClick = { onOverwrite(true) },
                )
            }
            Box(Modifier.weight(1f)) {
                SetupButton(
                    stringResource(R.string.remote_differing_keep_both), enabled = true, primary = !state.overwrite,
                    tag = "move_off_keep_both", selected = !state.overwrite, onClick = { onOverwrite(false) },
                )
            }
        }
    }
    if (questions.casePairs.isNotEmpty()) {
        HelpText(stringResource(R.string.remote_case_pair_body))
        for (pair in questions.casePairs) {
            Box(Modifier.padding(bottom = 12.dp)) {
                SettingsGroup {
                    pair.forEachIndexed { i, path ->
                        if (i > 0) RowDivider()
                        val keeps = path in state.keepsName
                        StorageChoiceRow(
                            label = isolated(path),
                            hint = stringResource(
                                if (keeps) R.string.remote_case_pair_keeps else R.string.remote_case_pair_renamed,
                            ),
                            selected = keeps,
                            onClick = { onKeepsName(path) },
                        )
                    }
                }
            }
        }
    }
    SetupButton(
        label = stringResource(R.string.remote_move_off_start),
        enabled = true, primary = true, tag = "move_off_start", onClick = onMove,
    )
}

@Composable
internal fun DisconnectDialog(viewModel: DisconnectViewModel) {
    val state by viewModel.prompt.state.collectAsStateWithLifecycle()
    state?.let { PendingChangesDialog(it, viewModel.prompt) }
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
    val isDisconnect = state.reason == ServerChange.DISCONNECT
    val losesNothing = state.changes == 0 || state.exported != null
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = c.surface,
        shape = RoundedCornerShape(18.dp),
        title = {
            Text(
                when {
                    state.confirmDiscard ->
                        pluralStringResource(R.plurals.remote_discard_title, state.changes, state.changes)
                    state.reason == ServerChange.ADDRESS -> stringResource(R.string.remote_change_address_title)
                    state.reason == ServerChange.ACCOUNT -> stringResource(R.string.remote_change_account_title)
                    else -> stringResource(R.string.remote_disconnect_title)
                },
                fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = c.ink,
            )
        },
        text = {
            Text(
                promptText(state),
                fontFamily = PlexSans, fontSize = 13.5.sp, lineHeight = 1.5.em, color = c.ink2,
            )
        },
        confirmButton = {
            FlowRow(horizontalArrangement = Arrangement.End) {
                val isIdle = !state.isBusy
                DialogAction(R.string.action_cancel, isIdle, c.accent, "pending_cancel", onCancel)
                val goAhead = when {
                    !isDisconnect -> R.string.remote_pending_keep
                    losesNothing -> R.string.remote_disconnect
                    else -> R.string.remote_pending_discard
                }
                DialogAction(goAhead, isIdle, if (isDisconnect) c.red else c.accent, "pending_go_ahead", onGoAhead)
                if (!state.confirmDiscard && !losesNothing && state.canExport) {
                    DialogAction(R.string.remote_pending_export, isIdle, c.accent, "pending_export", onExport)
                }
                if (!state.confirmDiscard && state.changes > 0 && state.canSync) {
                    DialogAction(
                        if (state.isBusy) R.string.server_syncing else R.string.server_sync_now,
                        isIdle, c.accent, "pending_sync", onSyncNow,
                    )
                }
            }
        },
    )
}

@Composable
private fun promptText(state: PendingPromptState): String {
    if (state.confirmDiscard) return stringResource(R.string.remote_discard_body)
    return listOfNotNull(
        when (state.failure) {
            PendingPromptState.Failure.SYNC -> stringResource(R.string.remote_pending_sync_failed)
            PendingPromptState.Failure.EXPORT -> stringResource(R.string.remote_pending_export_failed)
            PendingPromptState.Failure.CHANGE -> stringResource(R.string.remote_pending_change_failed)
            null -> null
        },
        if (state.changes > 0) {
            pluralStringResource(R.plurals.remote_pending_body, state.changes, state.changes)
        } else {
            null
        },
        state.exported?.let { pluralStringResource(R.plurals.remote_exported, it, it) },
        stringResource(
            if (state.reason == ServerChange.DISCONNECT) R.string.remote_disconnect_body else R.string.remote_pending_kept,
        ),
    ).joinToString(" ")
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
