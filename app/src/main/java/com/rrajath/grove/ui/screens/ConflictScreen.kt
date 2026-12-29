package com.rrajath.grove.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.difflib.DiffUtils
import com.github.difflib.UnifiedDiffUtils
import com.rrajath.grove.ui.components.SyncedCheckIcon
import com.rrajath.grove.R
import com.rrajath.grove.sync.ConflictResolution
import com.rrajath.grove.sync.ConflictSource
import com.rrajath.grove.sync.OrphanResolution
import com.rrajath.grove.ui.components.GroveTopBar
import com.rrajath.grove.ui.editor.BannerAction
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.util.backArrowGlyph
import com.rrajath.grove.ui.util.forwardArrowGlyph
import com.rrajath.grove.ui.util.uppercaseForUi
import com.rrajath.grove.ui.vault.ConflictUiState
import com.rrajath.grove.ui.vault.ConflictViewModel

/** Conflict picker (design spec §10) over a conflict copy, whichever tool made it. */
@Composable
fun ConflictScreen(
    notebookId: String,
    onBack: () -> Unit,
    viewModel: ConflictViewModel = viewModel(factory = ConflictViewModel.Factory),
) {
    val c = MaterialTheme.grove
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(notebookId) { viewModel.load(notebookId) }
    LaunchedEffect(state) { if (state is ConflictUiState.Resolved) onBack() }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        containerColor = c.bg,
        topBar = {
            ConflictTopBar(notebookId, onBack)
        },
    ) { padding ->
        when (val s = state) {
            is ConflictUiState.Loading, is ConflictUiState.Resolved -> {}
            is ConflictUiState.NoConflict -> Box(
                Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(R.string.conflict_none), fontFamily = PlexSans, color = c.ink2)
            }

            is ConflictUiState.Loaded -> Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            ) {
                SourcedConflictChoices(s) { viewModel.resolve(s.fileName, it) }
            }

            is ConflictUiState.Orphaned -> Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            ) {
                val maker = s.source.label
                ConflictWarningBanner(
                    text = if (maker == null) {
                        stringResource(R.string.conflict_orphaned_server)
                    } else {
                        stringResource(R.string.conflict_orphaned_explanation, maker)
                    },
                )
                Spacer(Modifier.height(16.dp))

                CopyTextCard(
                    label = stringResource(
                        if (maker == null) R.string.conflict_server_version else R.string.conflict_other_device_version,
                    ),
                    dateLabel = s.copyLabel.takeIf { maker != null },
                    text = s.copyText,
                )
                Spacer(Modifier.height(18.dp))

                PrimaryButton(stringResource(R.string.conflict_restore)) {
                    viewModel.resolveOrphan(s.fileName, OrphanResolution.RESTORE)
                }
                Spacer(Modifier.height(10.dp))
                SecondaryButton(
                    stringResource(R.string.conflict_discard),
                    Modifier.fillMaxWidth(),
                    labelColor = c.red,
                ) { confirmDiscard = true }
                Spacer(Modifier.height(14.dp))
                Text(
                    stringResource(R.string.conflict_copy_removed),
                    fontFamily = PlexMono, fontSize = 11.5.sp, color = c.ink3,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(24.dp))

                if (confirmDiscard) {
                    DiscardConfirmDialog(
                        fileName = s.fileName,
                        isServerVersion = maker == null,
                        onConfirm = {
                            confirmDiscard = false
                            viewModel.resolveOrphan(s.fileName, OrphanResolution.DISCARD)
                        },
                        onDismiss = { confirmDiscard = false },
                    )
                }
            }
        }
    }
}

@Composable
internal fun ConflictTopBar(fileName: String, onBack: () -> Unit) {
    val c = MaterialTheme.grove
    GroveTopBar(
        leading = { IconGlyph(backArrowGlyph(), onClick = onBack) },
        title = {
            Column(Modifier.padding(start = 4.dp)) {
                Text(
                    stringResource(R.string.notebooks_menu_resolve_conflict),
                    style = MaterialTheme.typography.titleMedium, color = c.ink,
                )
                Text(fileName, fontFamily = PlexMono, fontSize = 11.5.sp, color = c.ink2)
            }
        },
    )
}

/** [ConflictChoices] in the words for what raised [conflict]. */
@Composable
internal fun SourcedConflictChoices(conflict: ConflictUiState.Loaded, onResolve: (ConflictResolution) -> Unit) {
    val maker = conflict.source.label
    val copyLabel = if (maker == null) {
        stringResource(R.string.conflict_server_version)
    } else {
        stringResource(R.string.conflict_client_copy, maker)
    }
    ConflictChoices(
        warningTitle = if (maker == null) stringResource(R.string.conflict_both_changed) else copyLabel,
        warning = when {
            maker == null -> stringResource(R.string.conflict_both_changed_text)
            conflict.source == ConflictSource.SYNCTHING -> stringResource(R.string.conflict_syncthing_text)
            else -> stringResource(R.string.conflict_client_text, maker)
        },
        currentLabel = stringResource(
            if (maker == null) R.string.conflict_this_device else R.string.conflict_current_version,
        ),
        copyLabel = copyLabel,
        // For a conflict found while syncing, the copy's time is only when sync noticed.
        dateLabel = conflict.copyLabel.takeIf { maker != null },
        current = conflict.currentText,
        copy = conflict.copyText,
        footnote = stringResource(R.string.conflict_copy_removed),
        onResolve = onResolve,
    )
}

/** Above an outline whose notebook has a conflict from [source]. */
@Composable
internal fun ConflictMarkerBanner(source: ConflictSource, onResolve: () -> Unit, modifier: Modifier = Modifier) {
    ConflictWarningBanner(
        title = stringResource(R.string.outline_conflict_title),
        text = source.label?.let { stringResource(R.string.outline_conflict_client, it) }
            ?: stringResource(R.string.outline_conflict_server),
        modifier = modifier.testTag("outline_conflict_banner"),
    ) {
        // Pulled out by its own padding, so the label lines up with the text above.
        Row(Modifier.offset(x = (-8).dp)) {
            BannerAction(stringResource(R.string.outline_conflict_resolve), "outline_conflict_resolve", onResolve)
        }
    }
}

/** What happened, both texts as a diff, and the three ways to settle it. For a scrolling column. */
@Composable
internal fun ConflictChoices(
    warningTitle: String?,
    warning: String,
    currentLabel: String,
    copyLabel: String,
    /** When the copy was made; null leaves it out. */
    dateLabel: String?,
    current: String,
    copy: String,
    footnote: String?,
    onResolve: (ConflictResolution) -> Unit,
) {
    ConflictWarningBanner(title = warningTitle, text = warning)
    Spacer(Modifier.height(16.dp))

    DiffCards(currentLabel, copyLabel, dateLabel, current, copy)
    Spacer(Modifier.height(18.dp))

    PrimaryButton(stringResource(R.string.conflict_keep_both)) { onResolve(ConflictResolution.KEEP_BOTH) }
    Spacer(Modifier.height(10.dp))
    Row {
        SecondaryButton(stringResource(R.string.conflict_keep_current), Modifier.weight(1f)) {
            onResolve(ConflictResolution.KEEP_CURRENT)
        }
        Spacer(Modifier.width(10.dp))
        SecondaryButton(stringResource(R.string.conflict_keep_copy), Modifier.weight(1f)) {
            onResolve(ConflictResolution.KEEP_CONFLICT_COPY)
        }
    }
    if (footnote != null) {
        Spacer(Modifier.height(14.dp))
        Text(
            footnote,
            fontFamily = PlexMono, fontSize = 11.5.sp, color = MaterialTheme.grove.ink3,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    Spacer(Modifier.height(24.dp))
}

/** [WARNING] is amber, [BAD] red, both with a "!"; [GOOD] is green with the synced check. */
internal enum class BannerTone { WARNING, BAD, GOOD }

/** Banner explaining a conflict or a sync problem, with an optional bold [title] line and [actions] below. */
@Composable
internal fun ConflictWarningBanner(
    text: String,
    modifier: Modifier = Modifier,
    title: String? = null,
    tone: BannerTone = BannerTone.WARNING,
    actions: (@Composable () -> Unit)? = null,
) {
    val c = MaterialTheme.grove
    val (line, fill) = when (tone) {
        BannerTone.WARNING -> c.amber to c.amberSoft
        BannerTone.BAD -> c.red to c.redSoft
        BannerTone.GOOD -> c.green to c.greenSoft
    }
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(13.dp))
            .background(fill)
            .border(1.dp, line, RoundedCornerShape(13.dp))
            .padding(13.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier.size(20.dp).clip(CircleShape).background(line),
            contentAlignment = Alignment.Center,
        ) {
            if (tone == BannerTone.GOOD) {
                SyncedCheckIcon(contentDescription = null, modifier = Modifier.size(14.dp), tint = c.surface)
            } else {
                Text(
                    "!",
                    fontFamily = PlexSans, fontWeight = FontWeight.Bold,
                    // The badge doesn't grow with the text size, so its glyph can't either.
                    fontSize = with(LocalDensity.current) { 13.dp.toSp() },
                    color = c.surface,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            if (title != null) {
                Text(
                    title,
                    fontFamily = PlexSans, fontWeight = FontWeight.Bold,
                    fontSize = 13.sp, lineHeight = 1.5.em, color = c.ink,
                )
            }
            Text(
                text,
                fontFamily = PlexSans, fontSize = 13.sp, lineHeight = 1.5.em, color = c.ink,
                // At its own width, a right-to-left layout moves the closing period to a second line.
                modifier = Modifier.fillMaxWidth(),
            )
            actions?.invoke()
        }
    }
}

/**
 * The orphaned conflict copy's text, read-only, in the diff card's frame and
 * line style (no +/- marks: there is no current version to compare against).
 */
@Composable
private fun CopyTextCard(label: String, dateLabel: String?, text: String) {
    val c = MaterialTheme.grove
    val lines = remember(text) { text.lines() }
    val header = label.uppercaseForUi()
    Column {
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = c.green)) { append(header) }
                if (dateLabel != null) append(" · $dateLabel")
            },
            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
            fontSize = 12.sp, letterSpacing = 0.8.sp, color = c.ink3,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        // Org source text: laid out left to right like the diff card (see DiffCard).
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(c.surface)
                    .border(1.dp, c.line, RoundedCornerShape(13.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 8.dp),
            ) {
                lines.forEach { line ->
                    Text(
                        line.ifEmpty { " " },
                        fontFamily = PlexMono, fontSize = 12.5.sp, lineHeight = 1.5.em,
                        color = c.ink,
                        style = TextStyle(textDirection = TextDirection.Content),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 1.dp),
                    )
                }
            }
        }
    }
}

/** Confirms discarding the other version: there is no trash, so it is gone for good. */
@Composable
private fun DiscardConfirmDialog(fileName: String, isServerVersion: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val c = MaterialTheme.grove
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        title = {
            Text(
                stringResource(
                    if (isServerVersion) R.string.conflict_discard_server_title else R.string.conflict_discard_confirm_title,
                ),
                fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, color = c.ink,
            )
        },
        text = {
            val body = stringResource(
                if (isServerVersion) R.string.conflict_discard_server_text else R.string.conflict_discard_confirm_text,
                fileName,
            )
            val warning = stringResource(R.string.conflict_discard_confirm_warning)
            Text(
                buildAnnotatedString {
                    append(body)
                    append(' ')
                    withStyle(SpanStyle(color = c.red, fontWeight = FontWeight.Bold)) { append(warning) }
                },
                fontFamily = PlexSans, fontSize = 13.sp, color = c.ink2,
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    stringResource(R.string.conflict_discard),
                    fontFamily = PlexSans, color = c.red, fontWeight = FontWeight.SemiBold,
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

/** One row of a rendered unified diff: a hunk boundary label, or a single line. */
private sealed class DiffRow {
    /** [line] is the hunk's first line number in the current file. */
    data class Hunk(val line: Int) : DiffRow()
    data class Line(val prefix: Char, val text: String) : DiffRow()
}

private val HUNK_HEADER = Regex("""^@@ -\d+(?:,\d+)? \+(\d+)(?:,\d+)? @@""")

/** Line diff between [current] and [copy], 5 lines of context around each hunk. */
private fun computeUnifiedDiff(current: String, copy: String): List<DiffRow> {
    val originalLines = current.lines()
    val revisedLines = copy.lines()
    val patch = DiffUtils.diff(originalLines, revisedLines)
    if (patch.deltas.isEmpty()) return emptyList()

    val unified = UnifiedDiffUtils.generateUnifiedDiff("current", "copy", originalLines, patch, 5)
    val rows = mutableListOf<DiffRow>()
    for (line in unified.drop(2)) { // drop the "---"/"+++" file header lines
        val hunkMatch = HUNK_HEADER.find(line)
        when {
            hunkMatch != null -> rows += DiffRow.Hunk(hunkMatch.groupValues[1].toInt())
            line.startsWith("+") -> rows += DiffRow.Line('+', line.drop(1))
            line.startsWith("-") -> rows += DiffRow.Line('-', line.drop(1))
            line.startsWith(" ") -> rows += DiffRow.Line(' ', line.drop(1))
        }
    }
    return rows
}

/** From this font scale on, or below this width, the two versions are shown one above the other. */
private const val STACKED_FONT_SCALE = 1.3f
private val STACKED_BELOW_WIDTH = 320.dp

/** [current] against [copy]: one unified diff, or stacked cards where a line has little room. */
@Composable
private fun DiffCards(
    currentLabel: String,
    copyLabel: String,
    dateLabel: String?,
    current: String,
    copy: String,
) {
    val c = MaterialTheme.grove
    val rows = remember(current, copy) { computeUnifiedDiff(current, copy) }
    val currentCaption = currentLabel.uppercaseForUi()
    val copyCaption = copyLabel.uppercaseForUi()
    val largeText = LocalDensity.current.fontScale >= STACKED_FONT_SCALE
    BoxWithConstraints {
        if (rows.isNotEmpty() && (largeText || maxWidth < STACKED_BELOW_WIDTH)) {
            Column {
                DiffCaption { withStyle(SpanStyle(color = c.red)) { append(currentCaption) } }
                DiffCard(rows.without('+'), gutter = false)
                Spacer(Modifier.height(12.dp))
                DiffCaption {
                    withStyle(SpanStyle(color = c.green)) { append(copyCaption) }
                    if (dateLabel != null) append(" · $dateLabel")
                }
                DiffCard(rows.without('-'), gutter = false)
            }
        } else {
            val arrow = forwardArrowGlyph()
            Column {
                DiffCaption {
                    withStyle(SpanStyle(color = c.red)) { append(currentCaption) }
                    append(" $arrow ")
                    withStyle(SpanStyle(color = c.green)) { append(copyCaption) }
                    if (dateLabel != null) append(" · $dateLabel")
                }
                DiffCard(rows, gutter = true)
            }
        }
    }
}

private fun List<DiffRow>.without(prefix: Char) = filterNot { it is DiffRow.Line && it.prefix == prefix }

@Composable
private fun DiffCaption(text: AnnotatedString.Builder.() -> Unit) = Text(
    buildAnnotatedString(text),
    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
    fontSize = 12.sp, letterSpacing = 0.8.sp, color = MaterialTheme.grove.ink3,
    modifier = Modifier.padding(bottom = 6.dp),
)

@Composable
private fun DiffCard(rows: List<DiffRow>, gutter: Boolean) {
    val c = MaterialTheme.grove
    // The diff is the org file's own text, so it lays out left to right like the
    // editor's source view even under an RTL UI: the +/- gutter stays on the left,
    // and each line picks its paragraph direction from its own content (so an
    // English line keeps its punctuation in place and an Arabic line reads RTL).
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(c.surface)
                .border(1.dp, c.line, RoundedCornerShape(13.dp))
                .verticalScroll(rememberScrollState())
                .padding(vertical = 8.dp),
        ) {
            if (rows.isEmpty()) {
                Text(
                    stringResource(R.string.conflict_no_differences),
                    fontFamily = PlexMono, fontSize = 12.5.sp, color = c.ink3,
                    style = TextStyle(textDirection = TextDirection.Content),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
            rows.forEach { row ->
                when (row) {
                    is DiffRow.Hunk -> DiffHunkSeparator(stringResource(R.string.conflict_hunk_line, row.line))
                    is DiffRow.Line -> DiffLineRow(row, gutter)
                }
            }
        }
    }
}

@Composable
private fun DiffHunkSeparator(label: String) {
    val c = MaterialTheme.grove
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HorizontalDivider(Modifier.weight(1f), color = c.line)
        Text(
            label,
            fontFamily = PlexSans, fontSize = 10.5.sp, color = c.ink3,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
        HorizontalDivider(Modifier.weight(1f), color = c.line)
    }
}

@Composable
private fun DiffLineRow(row: DiffRow.Line, gutter: Boolean) {
    val c = MaterialTheme.grove
    val (bg, fg, mark) = when (row.prefix) {
        '+' -> Triple(c.greenSoft, c.green, "+")
        '-' -> Triple(c.redSoft, c.red, "-")
        else -> Triple(Color.Transparent, c.ink, " ")
    }
    Row(
        Modifier
            .fillMaxWidth()
            .background(bg)
            .padding(horizontal = 12.dp, vertical = 1.dp),
    ) {
        if (gutter) {
            Text(
                mark,
                fontFamily = PlexMono, fontWeight = FontWeight.Bold,
                fontSize = 12.5.sp, color = fg,
                modifier = Modifier.width(14.dp),
            )
        }
        Text(
            row.text.ifEmpty { " " },
            fontFamily = PlexMono, fontSize = 12.5.sp, lineHeight = 1.5.em,
            color = if (row.prefix == ' ') c.ink else fg,
            style = TextStyle(textDirection = TextDirection.Content),
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun PrimaryButton(label: String, onClick: () -> Unit) {
    val c = MaterialTheme.grove
    Box(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(c.accent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
            fontSize = 14.5.sp, color = c.accentInk,
        )
    }
}

@Composable
private fun SecondaryButton(
    label: String,
    modifier: Modifier = Modifier,
    labelColor: Color = MaterialTheme.grove.ink,
    onClick: () -> Unit,
) {
    val c = MaterialTheme.grove
    Box(
        modifier
            .height(46.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(13.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp, color = labelColor,
        )
    }
}
