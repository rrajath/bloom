package com.rrajath.grove.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.rrajath.grove.org.parseOrgTable
import com.rrajath.grove.ui.screens.OrgText
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.grove

private val CELL_PAD_H = 12.dp
private val CELL_PAD_V = 7.dp
private val MIN_COL_WIDTH = 40.dp
private val MAX_COL_WIDTH = 240.dp
private const val MAX_BODY_HEIGHT_FRACTION = 0.55f

/**
 * The cell of [col] with the longest rendered text, the first one on a tie, or null without rows.
 *
 * Markup almost only shortens a cell, so one whose raw text can't beat the longest so far isn't
 * tokenized. The exception is a phone number, which gains two characters for every twelve or more.
 */
internal fun widestCell(rows: List<List<String>>, col: Int): String? {
    var widest: String? = null
    var length = -1
    for (row in rows) {
        val cell = row[col]
        if (cell.length + cell.length / 6 <= length) continue
        val rendered = orgInlinePlainText(cell).length
        if (rendered > length) {
            widest = cell
            length = rendered
        }
    }
    return widest
}

/**
 * Renders an org table (Read mode) as a grid with a sticky, bolded header row.
 *
 * The whole grid shares one horizontal scroll, so a wide table pans sideways with
 * the header tracking its columns. The body has a capped height and scrolls
 * vertically inside that cap while the header stays pinned above it. Column widths
 * are measured from the widest cell in each column (clamped, then the text wraps).
 *
 * A double-tap anywhere on the table switches to edit mode, matching every other
 * block in the renderer. Cells render org inline markup like body text, at the
 * cell's own size. Every column is start-aligned.
 */
@Composable
fun OrgTableView(
    lines: List<String>,
    onOpenLink: (String) -> Unit,
    onLinkLongPress: (String, Offset, LayoutCoordinates) -> Unit,
    onDoubleTap: () -> Unit,
    modifier: Modifier = Modifier,
    /** Optional 0-based index into [lines] to reveal-highlight (Search text match). */
    highlightSourceLine: Int? = null,
    /** Reveal wash progress in `0f..1f`, read in draw scope. */
    highlightProgress: () -> Float = { 0f },
    /** Reports the highlighted row's coordinates so the host can scroll it into view. */
    onHighlightPositioned: ((LayoutCoordinates) -> Unit)? = null,
) {
    val c = MaterialTheme.grove
    val model = remember(lines) { parseOrgTable(lines) }
    if (model.isEmpty) return

    val highlightHeaderIdx = remember(model, highlightSourceLine) {
        highlightSourceLine?.let { model.headerSourceLines.indexOf(it).takeIf { i -> i >= 0 } }
    }
    val highlightBodyIdx = remember(model, highlightSourceLine) {
        highlightSourceLine?.let { model.bodySourceLines.indexOf(it).takeIf { i -> i >= 0 } }
    }
    val bodyListState = rememberLazyListState()
    LaunchedEffect(highlightBodyIdx) {
        if (highlightBodyIdx != null) bodyListState.scrollToItem(highlightBodyIdx)
    }

    // A table whose first strong character is RTL mirrors as a whole: columns run
    // right to left and the grid anchors to the right. Each cell's text still takes
    // its own direction (Content), so a Latin name in a Persian table reads LTR.
    val rtl = remember(lines) { orgInlineStartsRtl(lines.joinToString(" ")) }
    val bodyStyle = TextStyle(
        fontFamily = PlexMono, fontSize = 12.5.sp, lineHeight = 1.5.em, color = c.ink,
        textDirection = TextDirection.Content,
    )
    val headerStyle = bodyStyle.copy(fontWeight = FontWeight.SemiBold)

    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    // Keyed on `density` too: ContentFontScale (the Settings § Notes font lever)
    // swaps LocalDensity's fontScale, which changes measured text widths.
    //
    // The cells are monospace (PlexMono), so the longest rendered string by character
    // count is the widest — measure only that one per column instead of every
    // cell of every row (`cols` layouts, not `rows × cols`).
    val widestCells = remember(model) {
        (0 until model.columnCount).map { col -> widestCell(model.headerRows, col) to widestCell(model.bodyRows, col) }
    }
    val colWidths = remember(widestCells, density) {
        widestCells.map { (header, body) ->
            fun widthPx(cell: String?, style: TextStyle): Int =
                cell?.let { measurer.measure(annotateOrgInline(it, c, monoSize = TextUnit.Unspecified), style).size.width }
                    ?: 0
            val headerPx = widthPx(header, headerStyle)
            val bodyPx = widthPx(body, bodyStyle)
            // Summed in px: `width` and `padding` each round to whole pixels, so adding
            // the padding in dp can leave the text 1px short (12dp is 31.5px at 420dpi,
            // rounded up on both sides) and wrap its last character.
            with(density) {
                val textPx = maxOf(headerPx, bodyPx)
                    .coerceIn(MIN_COL_WIDTH.roundToPx(), MAX_COL_WIDTH.roundToPx())
                (textPx + CELL_PAD_H.roundToPx() * 2).toDp()
            }
        }
    }
    // Grid content width: every column plus a 1dp separator between columns.
    val gridWidth = colWidths.fold(0.dp) { acc, w -> acc + w } + (model.columnCount - 1).dp

    val containerHeightPx = LocalWindowInfo.current.containerSize.height
    val maxBodyHeight = with(density) { (containerHeightPx * MAX_BODY_HEIGHT_FRACTION).toDp() }
    val hScroll = rememberScrollState()

    val fallbackContainerAnchor = highlightSourceLine != null && highlightHeaderIdx == null && highlightBodyIdx == null
    CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
    Box(Modifier.fillMaxWidth()) {
    Column(
        modifier
            .testTag("org_table")
            .then(
                if (fallbackContainerAnchor) Modifier.onGloballyPositioned { onHighlightPositioned?.invoke(it) }
                else Modifier
            )
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, c.line, RoundedCornerShape(10.dp))
            .background(c.surface)
            .doubleTapToEdit(layoutResult = { null }, onDoubleTap = onDoubleTap),
    ) {
        Column(
            Modifier
                .horizontalScroll(hScroll)
                .width(gridWidth),
        ) {
            // Header: outside the vertical scroll, so it stays pinned.
            model.headerRows.forEachIndexed { i, row ->
                val isTarget = i == highlightHeaderIdx
                TableRow(
                    row, colWidths, headerStyle, c.surface2, c.line,
                    onOpenLink, onLinkLongPress,
                    // The header is already surface2, so code there takes the table's surface.
                    codeBackground = c.surface,
                    divider = i < model.headerRows.lastIndex,
                    highlightProgress = if (isTarget) highlightProgress else null,
                    highlightColor = c.accentSoft,
                    onHighlightPositioned = if (isTarget) onHighlightPositioned else null,
                )
            }
            if (model.bodyRows.isNotEmpty()) {
                HorizontalDivider(color = c.line2)
                // Body: only the visible rows are composed; scrolls vertically
                // within the height cap. Shares `hScroll` via the parent Column.
                LazyColumn(
                    state = bodyListState,
                    modifier = Modifier
                        .heightIn(max = maxBodyHeight)
                        .width(gridWidth),
                ) {
                    itemsIndexed(model.bodyRows, key = { i, row -> "$i:${row.hashCode()}" }) { i, row ->
                        val isTarget = i == highlightBodyIdx
                        TableRow(
                            row, colWidths, bodyStyle, Color.Transparent, c.line,
                            onOpenLink, onLinkLongPress,
                            codeBackground = c.surface2,
                            divider = i < model.bodyRows.lastIndex,
                            highlightProgress = if (isTarget) highlightProgress else null,
                            highlightColor = c.accentSoft,
                            onHighlightPositioned = if (isTarget) onHighlightPositioned else null,
                        )
                    }
                }
            }
        }
    }
    }
    }
}

@Composable
private fun TableRow(
    cells: List<String>,
    colWidths: List<Dp>,
    style: TextStyle,
    background: Color,
    dividerColor: Color,
    onOpenLink: (String) -> Unit,
    onLinkLongPress: (String, Offset, LayoutCoordinates) -> Unit,
    codeBackground: Color,
    divider: Boolean,
    highlightProgress: (() -> Float)? = null,
    highlightColor: Color = Color.Transparent,
    onHighlightPositioned: ((LayoutCoordinates) -> Unit)? = null,
) {
    Row(
        Modifier
            .background(background)
            .then(
                if (highlightProgress != null) {
                    Modifier
                        .testTag("revealed_body_line")
                        .onGloballyPositioned { onHighlightPositioned?.invoke(it) }
                } else {
                    Modifier
                }
            )
            // Draws the per-cell dividers against the row's own measured height, instead of
            // forcing an IntrinsicSize.Min pass (an extra full measurement of every cell) just
            // so a sibling Box could fillMaxHeight to match.
            .drawBehind {
                if (highlightProgress != null) {
                    val h = highlightProgress()
                    if (h > 0f) {
                        val wash = if (background == Color.Transparent) {
                            highlightColor.copy(alpha = highlightColor.alpha * h)
                        } else {
                            lerp(background, highlightColor, h)
                        }
                        drawRect(wash)
                    }
                }
                // Measured from the row's start edge, so mirror x in an RTL table.
                val lineWidth = 1.dp.toPx()
                var x = 0f
                for (i in 1 until cells.size) {
                    x += colWidths[i - 1].toPx()
                    val left = if (layoutDirection == LayoutDirection.Rtl) size.width - x - lineWidth else x
                    drawRect(color = dividerColor, topLeft = Offset(left, 0f), size = Size(lineWidth, size.height))
                }
            },
    ) {
        cells.forEachIndexed { i, cell ->
            // No onDoubleTapAt: the table's own handler covers every cell.
            OrgText(
                cell,
                onOpenLink,
                onLinkLongPress,
                style = style,
                monoSize = TextUnit.Unspecified,
                codeBackground = codeBackground,
                modifier = Modifier
                    .width(colWidths[i])
                    .padding(horizontal = CELL_PAD_H, vertical = CELL_PAD_V),
            )
        }
    }
    if (divider) HorizontalDivider(color = dividerColor)
}
