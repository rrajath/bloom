package com.rrajath.grove.ui.screens

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rrajath.grove.R
import com.rrajath.grove.org.LocalDates
import com.rrajath.grove.sync.SyncProblem
import com.rrajath.grove.sync.remote.HeldDeletesAnswer
import com.rrajath.grove.sync.remote.NameCollision
import com.rrajath.grove.sync.remote.PendingChange
import com.rrajath.grove.ui.components.GroveModalBottomSheet
import com.rrajath.grove.ui.components.Pill
import com.rrajath.grove.ui.components.SyncedCheckIcon
import com.rrajath.grove.ui.editor.BannerAction
import com.rrajath.grove.ui.screens.settings.RowDivider
import com.rrajath.grove.ui.screens.settings.SettingsGroup
import com.rrajath.grove.ui.screens.settings.SettingsPageScaffold
import com.rrajath.grove.ui.screens.settings.SetupButton
import com.rrajath.grove.ui.screens.settings.SetupField
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.vault.ServerSyncState
import com.rrajath.grove.ui.vault.ServerSyncViewModel
import com.rrajath.grove.ui.vault.SyncProgress
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// How a vault on a server stands with it: the Notebooks sync icon and banners, the sheets behind
// them, and the password dialog. Nothing here is drawn for a local folder.

/** Files a sheet lists before it says "and N more". */
private const val PENDING_SHOWN = 20
private const val DELETES_SHOWN = 3
private const val CONFLICTS_SHOWN = 5

/** The Notebooks sync icon of a remote vault, with the number of pending files on it. Opens the details. */
@Composable
internal fun ServerSyncIcon(state: ServerSyncState?, onClick: () -> Unit) {
    val c = MaterialTheme.grove
    val pending = state?.pending?.size ?: 0
    val waiting = if (pending > 0) pluralStringResource(R.plurals.server_changes_waiting, pending, pending) else null
    @Composable
    fun describe(status: String) = listOfNotNull(status, waiting).joinToString(" · ")
    Box {
        IconButton(onClick = onClick, enabled = state != null, modifier = Modifier.testTag("server_sync_icon")) {
            when {
                state == null || (state.isBusy && state.problem == null && !state.isPaused) ->
                    Icon(Icons.Default.Sync, describe(stringResource(R.string.notebooks_sync_checking)), tint = c.ink2)
                state.isPaused -> Icon(Icons.Default.Warning, describe(stringResource(R.string.server_paused_title)), tint = c.amber)
                state.problem != null || state.hasFailed || state.heldDeletes.isNotEmpty() || state.collisions.isNotEmpty() ->
                    Icon(Icons.Default.Warning, describe(stringResource(R.string.notebooks_sync_issue)), tint = c.amber)
                state.conflicts.isNotEmpty() ->
                    Icon(Icons.Default.Warning, describe(stringResource(R.string.notebooks_sync_conflicts)), tint = c.amber)
                waiting != null -> Icon(Icons.Default.Sync, waiting, tint = c.ink)
                else -> SyncedCheckIcon(contentDescription = stringResource(R.string.notebooks_synced))
            }
        }
        if (pending > 0) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 6.dp, end = 4.dp)
                    .defaultMinSize(minWidth = 17.dp, minHeight = 17.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(c.amber)
                    .padding(horizontal = 4.dp)
                    .clearAndSetSemantics {}, // The icon says it.
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (pending > 99) "99+" else "$pending", // i18n: a number
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 10.5.sp, lineHeight = 12.sp,
                    color = c.bg,
                )
            }
        }
    }
}

// Each of these reads the status itself: it changes with every file of a pass, and the screen
// around them must not recompose for that.

@Composable
internal fun ServerSyncIconOf(viewModel: ServerSyncViewModel, onClick: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ServerSyncIcon(state, onClick)
}

@Composable
internal fun ServerSyncBannersOf(
    viewModel: ServerSyncViewModel,
    onServerSignIn: (loginMissing: Boolean) -> Unit,
    onSeeSkippedFiles: () -> Unit,
    onSwitchToFolder: () -> Unit = {},
    onReviewDeletes: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    state?.let {
        ServerSyncBanners(
            it, viewModel::syncNow, { onServerSignIn(it.isLoginMissing) }, onReviewDeletes, onSeeSkippedFiles, onSwitchToFolder,
        )
    }
}

/** Names the first conflict copy the user still has to be told about. OK moves on to the next. */
@Composable
internal fun RefusedDeleteDialogOf(viewModel: ServerSyncViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val path = state?.refusedDeletes?.firstOrNull() ?: return
    val told = { viewModel.refusedDeleteTold(path) }
    Dialog(onDismissRequest = told) { RefusedDeleteNotice(path, told) }
}

@Composable
internal fun RefusedDeleteNotice(path: String, onOk: () -> Unit) {
    val c = MaterialTheme.grove
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(c.surface)
            .testTag("server_refused_delete")
            .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 12.dp),
    ) {
        SheetTitle(stringResource(R.string.server_refused_delete_title), Modifier.padding(bottom = 10.dp))
        Text(
            stringResource(R.string.server_refused_delete_body, stringResource(R.string.app_name), isolated(path)),
            fontFamily = PlexSans, fontSize = 13.5.sp, lineHeight = 1.5.em, color = c.ink2,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        TextButton(onClick = onOk, modifier = Modifier.align(Alignment.End).testTag("server_refused_delete_ok")) {
            Text(
                stringResource(R.string.action_ok),
                fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = c.accent,
            )
        }
    }
}

/** The detail sheet and the mass-delete question, over whichever screen shows [viewModel]'s status. */
@Composable
internal fun ServerSyncSheets(
    viewModel: ServerSyncViewModel,
    showDetails: Boolean,
    onDetailsClosed: () -> Unit,
    onOpenLog: () -> Unit,
    onOpenConflict: (path: String) -> Unit,
    onServerSignIn: (loginMissing: Boolean) -> Unit,
    onSwitchToFolder: () -> Unit = {},
    showDeletes: Boolean = false,
    onDeletesClosed: () -> Unit = {},
) {
    if (!showDetails && !showDeletes) return
    val state = viewModel.state.collectAsStateWithLifecycle().value ?: return
    if (showDetails) {
        ServerSyncSheet(
            state,
            onSyncNow = viewModel::syncNow,
            onOpenLog = {
                onDetailsClosed()
                onOpenLog()
            },
            onOpenConflict = {
                onDetailsClosed()
                onOpenConflict(it)
            },
            onReenterPassword = {
                onDetailsClosed()
                onServerSignIn(state.isLoginMissing)
            },
            onSwitchToFolder = {
                onDetailsClosed()
                onSwitchToFolder()
            },
            onDismiss = onDetailsClosed,
        )
    }
    if (showDeletes) {
        if (state.heldDeletes.isEmpty()) {
            LaunchedEffect(Unit) { onDeletesClosed() } // Answered elsewhere, or the files came back.
        } else {
            HeldDeletesSheet(
                state.heldDeletes,
                onAnswer = { paths, choice ->
                    onDeletesClosed()
                    viewModel.answerDeletes(paths, choice)
                },
                onDismiss = onDeletesClosed,
            )
        }
    }
}

/** What needs saying above the notebook list: the first sync's progress, a problem, a mass delete, skipped files. */
@Composable
internal fun ServerSyncBanners(
    state: ServerSyncState,
    onRetry: () -> Unit,
    onReenterPassword: () -> Unit,
    onReviewDeletes: () -> Unit,
    onSeeSkippedFiles: () -> Unit,
    onSwitchToFolder: () -> Unit = {},
) {
    val spacing = Modifier.padding(top = 4.dp, bottom = 8.dp)
    if (state.isPaused) PausedBanner(onSwitchToFolder, spacing)
    if (state.progress != null && state.lastSyncedAt == null) {
        ProgressCard(stringResource(R.string.server_first_sync), state.progress, spacing)
    }
    if (state.problem != null) ProblemBanner(state, state.problem, onRetry, onReenterPassword, spacing)
    val held = state.heldDeletes.size
    if (held > 0) {
        ConflictWarningBanner(
            title = pluralStringResource(R.plurals.server_deletes_title, held, held),
            text = stringResource(R.string.server_deletes_banner),
            modifier = spacing.testTag("server_deletes_banner"),
        ) { BannerActionRow(stringResource(R.string.server_deletes_review), "server_deletes_review", onReviewDeletes) }
    }
    val skipped = state.collisions.sumOf { it.files.size }
    if (skipped > 0) {
        ConflictWarningBanner(
            title = pluralStringResource(R.plurals.server_skipped_title, skipped, skipped),
            text = stringResource(R.string.server_skipped_banner),
            modifier = spacing.testTag("server_skipped_banner"),
        ) { BannerActionRow(stringResource(R.string.server_skipped_see), "server_skipped_see", onSeeSkippedFiles) }
    }
}

/** The files that don't sync because of their names. Closes itself once there are none. */
@Composable
internal fun SkippedFilesScreen(viewModel: ServerSyncViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val collisions = state?.collisions
    if (collisions?.isEmpty() == true) LaunchedEffect(Unit) { onBack() }
    SkippedFiles(collisions.orEmpty(), onBack)
}

@Composable
internal fun SkippedFiles(collisions: List<NameCollision>, onBack: () -> Unit) =
    SettingsPageScaffold(title = stringResource(R.string.server_skipped_screen), onBack = onBack) {
        for (collision in collisions) {
            val count = collision.files.size
            ConflictWarningBanner(
                title = if (count == 2) {
                    stringResource(R.string.server_skipped_same_name)
                } else {
                    pluralStringResource(R.plurals.server_skipped_same_name_more, count, count)
                },
                text = stringResource(
                    if (collision.onServer) R.string.server_skipped_body else R.string.server_skipped_body_here,
                ),
                modifier = Modifier.padding(bottom = 12.dp),
            )
            FileList(count, limit = count) { i ->
                val file = collision.files[i]
                val composed = Normalizer.isNormalized(file, Normalizer.Form.NFC)
                FileRow(
                    file,
                    stringResource(if (composed) R.string.server_name_composed else R.string.server_name_decomposed),
                )
            }
        }
    }

/** For a vault on a server in a build that can't sync it: the notes work, but only the device has the changes. */
@Composable
private fun PausedBanner(onSwitchToFolder: () -> Unit, modifier: Modifier = Modifier) = ConflictWarningBanner(
    title = stringResource(R.string.server_paused_title),
    text = stringResource(R.string.server_paused_body),
    modifier = modifier.testTag("server_paused_banner"),
) { BannerActionRow(stringResource(R.string.remote_switch_folder), "server_paused_switch", onSwitchToFolder) }

@Composable
internal fun BannerActionRow(label: String, tag: String, onClick: () -> Unit) {
    // Pulled out by its own padding, so the label lines up with the text above.
    Row(Modifier.offset(x = (-8).dp)) { BannerAction(label, tag, onClick) }
}

@Composable
internal fun ProblemBanner(
    state: ServerSyncState,
    problem: SyncProblem,
    onRetry: () -> Unit,
    onReenterPassword: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val app = stringResource(R.string.app_name)
    val saved = state.pending.size.takeIf { it > 0 }
        ?.let { pluralStringResource(R.plurals.server_changes_saved_here, it, it) }
    val yourself = stringResource(R.string.server_sync_yourself)
    fun sentences(vararg s: String?) = s.filterNotNull().joinToString(" ")

    val title: String
    val text: String
    when (problem) {
        SyncProblem.OFFLINE -> {
            title = stringResource(R.string.server_offline_title)
            text = when {
                !state.isAutomatic -> sentences(saved, yourself)
                state.pending.isEmpty() -> stringResource(R.string.server_offline_body)
                else -> pluralStringResource(R.plurals.server_offline_pending, state.pending.size, state.pending.size)
            }
        }
        SyncProblem.UNREACHABLE -> {
            title = stringResource(R.string.server_unreachable_title)
            text = sentences(saved, if (state.isAutomatic) stringResource(R.string.server_will_retry, app) else yourself)
        }
        SyncProblem.SIGN_IN_REJECTED -> if (state.isLoginMissing) {
            title = stringResource(R.string.server_login_missing_title)
            text = stringResource(R.string.server_login_missing_body)
        } else {
            title = stringResource(R.string.server_sign_in_title)
            text = stringResource(R.string.server_sign_in_body)
        }
        SyncProblem.STORAGE_FULL -> {
            title = stringResource(R.string.server_full_title)
            text = stringResource(R.string.server_full_body)
        }
        SyncProblem.RATE_LIMITED -> {
            title = stringResource(R.string.server_busy_title, app)
            text = stringResource(if (state.isAutomatic) R.string.server_busy_body else R.string.server_busy_manual)
        }
    }
    val action: (@Composable () -> Unit)? = when (problem) {
        SyncProblem.UNREACHABLE, SyncProblem.STORAGE_FULL -> {
            { BannerActionRow(stringResource(R.string.server_retry_now), "server_retry", onRetry) }
        }
        SyncProblem.SIGN_IN_REJECTED -> {
            {
                val label =
                    if (state.isLoginMissing) R.string.server_login_missing_action else R.string.server_reenter_password
                BannerActionRow(stringResource(label), "server_reenter_password", onReenterPassword)
            }
        }
        SyncProblem.OFFLINE, SyncProblem.RATE_LIMITED -> null
    }
    ConflictWarningBanner(
        title = title,
        text = text,
        modifier = modifier.testTag("server_problem_banner"),
        tone = if (problem == SyncProblem.SIGN_IN_REJECTED) BannerTone.BAD else BannerTone.WARNING,
        actions = action,
    )
}

@Composable
internal fun ProgressCard(title: String, progress: SyncProgress, modifier: Modifier = Modifier) {
    val c = MaterialTheme.grove
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(15.dp))
            .background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(15.dp))
            .testTag("server_sync_progress")
            .padding(horizontal = 15.dp, vertical = 14.dp),
    ) {
        Text(title, fontFamily = PlexSans, fontWeight = FontWeight.Medium, fontSize = 14.5.sp, color = c.ink)
        Text(
            pluralStringResource(R.plurals.server_progress, progress.total, progress.done, progress.total),
            fontFamily = PlexSans, fontSize = 12.sp, color = c.ink2,
            modifier = Modifier.padding(top = 2.dp),
        )
        SyncProgressBar(progress.done, progress.total, Modifier.padding(vertical = 10.dp).fillMaxWidth())
        Text(
            isolated(progress.path),
            fontFamily = PlexMono, fontSize = 12.sp, color = c.ink2, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun SyncProgressBar(done: Int, total: Int, modifier: Modifier = Modifier) {
    val c = MaterialTheme.grove
    LinearProgressIndicator(
        progress = { done.toFloat() / total.coerceAtLeast(1) },
        modifier = modifier.height(4.dp).clip(RoundedCornerShape(2.dp)),
        color = c.accent,
        trackColor = c.surface3,
        strokeCap = StrokeCap.Butt,
        gapSize = 0.dp,
        drawStopIndicator = {},
    )
}

/** Keeps a path or host in one piece inside right-to-left text. */
internal fun isolated(text: String) = "\u2066$text\u2069"

/** "Last synced today, 14:32", or with the date when it wasn't today. */
@Composable
internal fun lastSyncedText(at: Long?): String {
    if (at == null) return stringResource(R.string.server_never_synced)
    val stamp = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
    val time = stamp.toLocalTime().format(LocalDates.clock(DateFormat.is24HourFormat(LocalContext.current)))
    if (stamp.toLocalDate() == LocalDate.now()) return stringResource(R.string.server_last_synced_today, time)
    val day = LocalDates.format(stamp.toLocalDate(), "MMMd", "MMM d")
    return stringResource(R.string.server_last_synced, "$day $time")
}

/** One line for Settings › Sync: "3 changes waiting · Last synced today, 14:32". */
@Composable
internal fun serverStatusSummary(state: ServerSyncState): String = if (state.isLoginMissing) {
    stringResource(R.string.server_login_missing_title)
} else listOfNotNull(
    if (state.isPaused) stringResource(R.string.server_paused_title) else null,
    state.pending.size.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.server_changes_waiting, it, it) },
    lastSyncedText(state.lastSyncedAt),
).joinToString(" · ")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ServerSheet(tag: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val c = MaterialTheme.grove
    GroveModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 14.dp)
                    .size(width = 38.dp, height = 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(c.line2),
            )
        },
    ) {
        Column(
            Modifier
                .testTag(tag)
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.navigationBars),
            content = content,
        )
    }
}

/** What waits to sync, when the last sync was, and what is wrong. */
@Composable
internal fun ServerSyncSheet(
    state: ServerSyncState,
    onSyncNow: () -> Unit,
    onOpenLog: () -> Unit,
    onOpenConflict: (path: String) -> Unit,
    onReenterPassword: () -> Unit,
    onSwitchToFolder: () -> Unit,
    onDismiss: () -> Unit,
) = ServerSheet("server_sync_sheet", onDismiss) {
    ServerSyncDetails(state, onSyncNow, onOpenLog, onReenterPassword, onSwitchToFolder, onOpenConflict)
}

@Composable
internal fun ServerSyncDetails(
    state: ServerSyncState,
    onSyncNow: () -> Unit,
    onOpenLog: () -> Unit,
    onReenterPassword: () -> Unit,
    onSwitchToFolder: () -> Unit = {},
    onOpenConflict: (path: String) -> Unit = {},
) {
    val c = MaterialTheme.grove
    // A file with a conflict waits for the user, not for the next upload.
    val waiting = remember(state.pending, state.conflicts) {
        val conflicted = state.conflicts.toSet()
        state.pending.filterNot { it.path in conflicted }
    }
    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
        Row(
            Modifier.padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SheetTitle(stringResource(R.string.server_sync_title))
            if (!state.isEncrypted) {
                Pill(stringResource(R.string.server_not_encrypted), fg = c.amber, bg = c.amberSoft)
            }
        }
        SheetText(
            listOfNotNull(
                state.host.takeIf { it.isNotEmpty() }?.let(::isolated),
                lastSyncedText(state.lastSyncedAt),
            ).joinToString(" · "),
        )
        if (state.isPaused) PausedBanner(onSwitchToFolder, Modifier.padding(bottom = 12.dp))
        if (state.problem != null) {
            ProblemBanner(state, state.problem, onSyncNow, onReenterPassword, Modifier.padding(bottom = 12.dp))
        } else if (state.hasFailed) {
            ConflictWarningBanner(
                title = stringResource(R.string.sync_failed),
                text = stringResource(R.string.server_failed_body),
                modifier = Modifier.padding(bottom = 12.dp),
            )
        }
        if (state.conflicts.isNotEmpty()) {
            val count = state.conflicts.size
            ConflictWarningBanner(
                title = pluralStringResource(R.plurals.notebooks_conflict_files, count, count),
                text = pluralStringResource(R.plurals.server_conflicts_body, count),
                modifier = Modifier.padding(bottom = 12.dp).testTag("server_conflicts_banner"),
            )
            FileList(count, CONFLICTS_SHOWN) { i -> ConflictRow(state.conflicts[i], onOpenConflict) }
        }
        if (state.progress != null) {
            ProgressCard(
                stringResource(if (state.lastSyncedAt == null) R.string.server_first_sync else R.string.server_syncing_files),
                state.progress,
                Modifier.padding(bottom = 12.dp),
            )
        } else if (waiting.isNotEmpty()) {
            FileList(waiting.size, PENDING_SHOWN) { i ->
                val file = waiting[i]
                FileRow(
                    file.path,
                    stringResource(
                        when (file.change) {
                            PendingChange.NEW -> R.string.server_pending_new
                            PendingChange.EDITED -> R.string.server_pending_edited
                            PendingChange.DELETED -> R.string.server_pending_deleted
                        },
                    ),
                )
            }
        } else if (!state.isPaused && state.problem == null && !state.hasFailed && state.lastSyncedAt != null &&
            state.heldDeletes.isEmpty() && state.collisions.isEmpty() && state.conflicts.isEmpty()
        ) {
            ConflictWarningBanner(
                title = stringResource(R.string.server_all_synced),
                text = stringResource(R.string.server_no_changes_waiting),
                modifier = Modifier.padding(bottom = 12.dp),
                tone = BannerTone.GOOD,
            )
        }
        if (!state.isLoginMissing && !state.isPaused) {
            SetupButton(
                label = stringResource(if (state.isBusy) R.string.server_syncing else R.string.server_sync_now),
                enabled = !state.isBusy, primary = true, tag = "server_sync_now", onClick = onSyncNow,
            )
        }
        SetupButton(
            label = stringResource(R.string.settings_sync_view_log),
            enabled = true, primary = false, tag = "server_view_log", onClick = onOpenLog,
        )
    }
}

/** Asks about files the server deleted. [onAnswer] gets exactly the files this was drawn with. */
@Composable
internal fun HeldDeletesSheet(
    paths: List<String>,
    onAnswer: (List<String>, HeldDeletesAnswer.Choice) -> Unit,
    onDismiss: () -> Unit,
) = ServerSheet("server_deletes_sheet", onDismiss) { HeldDeletesQuestion(paths, onAnswer, onDismiss) }

@Composable
internal fun HeldDeletesQuestion(
    paths: List<String>,
    onAnswer: (List<String>, HeldDeletesAnswer.Choice) -> Unit,
    onLater: () -> Unit,
) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
        SheetTitle(
            pluralStringResource(R.plurals.server_deletes_title, paths.size, paths.size),
            Modifier.padding(horizontal = 4.dp),
        )
        SheetText(stringResource(R.string.server_deletes_body))
        FileList(paths.size, DELETES_SHOWN) { FileRow(paths[it]) }
        SetupButton(
            label = stringResource(R.string.server_deletes_restore),
            enabled = true, primary = true, tag = "server_deletes_restore",
            onClick = { onAnswer(paths, HeldDeletesAnswer.Choice.RESTORE_TO_SERVER) },
        )
        SetupButton(
            label = stringResource(R.string.server_deletes_here),
            enabled = true, primary = false, tag = "server_deletes_here",
            onClick = { onAnswer(paths, HeldDeletesAnswer.Choice.DELETE_HERE) },
        )
        SetupButton(
            label = stringResource(R.string.server_deletes_later),
            enabled = true, primary = false, tag = "server_deletes_later", onClick = onLater,
        )
    }
}

@Composable
private fun SheetTitle(text: String, modifier: Modifier = Modifier) = Text(
    text,
    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = MaterialTheme.grove.ink,
    modifier = modifier.semantics { heading() },
)

@Composable
private fun SheetText(text: String) = Text(
    text,
    fontFamily = PlexSans, fontSize = 12.sp, lineHeight = 1.5.em, color = MaterialTheme.grove.ink2,
    modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 12.dp),
)

/** The first [limit] of [count] rows in a card, and how many there are beyond them. */
@Composable
internal fun FileList(count: Int, limit: Int, row: @Composable (Int) -> Unit) {
    Box(Modifier.padding(bottom = 12.dp)) {
        SettingsGroup {
            val shown = minOf(count, limit)
            repeat(shown) { i ->
                if (i > 0) RowDivider()
                row(i)
            }
            if (count > shown) {
                RowDivider()
                FileRowText(pluralStringResource(R.plurals.server_more_files, count - shown, count - shown), null)
            }
        }
    }
}

/** A file with a conflict. The whole row opens it; "Resolve" says so. */
@Composable
private fun ConflictRow(path: String, onOpen: (String) -> Unit) {
    val c = MaterialTheme.grove
    Row(
        Modifier
            .fillMaxWidth()
            .testTag("server_conflict_row")
            .clickable(role = Role.Button) { onOpen(path) }
            .padding(horizontal = 15.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            isolated(path),
            fontFamily = PlexSans, fontWeight = FontWeight.Medium, fontSize = 14.5.sp, color = c.ink,
            modifier = Modifier.weight(1f),
        )
        Text(
            stringResource(R.string.outline_conflict_resolve),
            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = c.accent,
        )
    }
}

@Composable
internal fun FileRow(path: String, detail: String? = null) = FileRowText(isolated(path), detail)

@Composable
private fun FileRowText(label: String, detail: String?) {
    val c = MaterialTheme.grove
    Column(Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 14.dp)) {
        Text(label, fontFamily = PlexSans, fontWeight = FontWeight.Medium, fontSize = 14.5.sp, color = c.ink)
        if (detail != null) {
            Text(
                detail,
                fontFamily = PlexSans, fontSize = 12.sp, color = c.ink2,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** Asks for the server's password again. The content of a dialog window, which the caller provides. */
@Composable
internal fun ServerSignInDialog(notSaved: Boolean, onSignIn: (String) -> Unit, onDismiss: () -> Unit) {
    val c = MaterialTheme.grove
    // Not saveable: a password doesn't belong in the saved instance state.
    var password by remember { mutableStateOf("") }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(c.surface)
            .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 12.dp),
    ) {
        SheetTitle(stringResource(R.string.server_reenter_password), Modifier.padding(bottom = 14.dp))
        SetupField(
            label = stringResource(R.string.remote_password),
            value = password,
            onChange = { password = it },
            placeholder = stringResource(R.string.remote_password),
            tag = "server_password",
            keyboardType = KeyboardType.Password,
            error = if (notSaved) stringResource(R.string.server_sign_in_not_saved) else null,
            isLast = true,
        )
        Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = onDismiss) {
                Text(
                    stringResource(R.string.action_cancel),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = c.accent,
                )
            }
            TextButton(
                onClick = { onSignIn(password) },
                enabled = password.isNotEmpty(),
                modifier = Modifier.testTag("server_sign_in"),
            ) {
                Text(
                    stringResource(R.string.server_sign_in),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
                    color = if (password.isEmpty()) c.ink3 else c.accent,
                )
            }
        }
    }
}
