package com.rrajath.grove.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.grove

/**
 * `#+BEGIN_<kind>` block kinds whose body wraps to the card width instead of
 * scrolling horizontally. Every other block kind, standalone `#+KEYWORD:` runs,
 * and metadata drawers (`:PROPERTIES:`, `PREFACE`, `:LOGBOOK:`) stay unwrapped
 * and scroll horizontally.
 */
private val WORD_WRAP_BLOCK_KINDS = setOf("QUOTE", "COMMENT")

internal fun blockWordWraps(kind: String, keywordRun: Boolean = false): Boolean =
    !keywordRun && kind.uppercase() in WORD_WRAP_BLOCK_KINDS

/**
 * Collapsible, faded (66% alpha), monospace key-value section for file-level
 * `#+` keyword lines or a `:PROPERTIES:` drawer (design/Grove.dc.html lines
 * 499-552, style block at 1682+). The header row expands/collapses; the body is
 * hidden unless [expanded] and scrolls horizontally without wrapping. Display-only
 * by default: never mutates the source file, unless the caller opts in via
 * [onDoubleTap] (e.g. Outline's PREFACE and file-level `:PROPERTIES:` sections,
 * which double-tap-open a scoped editor; see [doubleTapToEdit]).
 */
@Composable
fun CollapsibleKvSection(
    label: String,
    entries: List<Pair<String, String>>,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    /** Double-tapping anywhere on the expanded body (not the header) opens an editor scoped to
     *  this section. Null (default) leaves the section purely display-only. */
    onDoubleTap: (() -> Unit)? = null,
) {
    val c = MaterialTheme.grove
    CollapsibleDrawer(
        label = label,
        count = entries.size,
        expanded = expanded,
        onToggle = onToggle,
        modifier = modifier,
        wordWrap = false,
        onBodyDoubleTap = onDoubleTap,
    ) {
        entries.forEach { (key, value) ->
            // The row stays LTR (the Latin key comes first, as in Emacs); only the
            // value takes its own direction, so an RTL value's punctuation and digits
            // land on the right side.
            Row {
                KvText("$key ", color = c.synKw)
                KvText(value, color = c.ink2, direction = TextDirection.Content)
            }
        }
    }
}

/** A single key or value run within [CollapsibleKvSection]. */
@Composable
private fun KvText(text: String, color: Color, direction: TextDirection = TextDirection.Unspecified) {
    Text(
        text, style = TextStyle(textDirection = direction),
        fontFamily = PlexMono, fontSize = 12.sp, lineHeight = 1.5.em, color = color,
        softWrap = false,
    )
}

/** Whole-body double-tap-to-edit for a link-free drawer body; no-op when [onDoubleTap] is null. */
private fun Modifier.doubleTapEditRow(onDoubleTap: (() -> Unit)?): Modifier =
    this.doubleTapToEdit(
        layoutResult = { null },
        enabled = onDoubleTap != null,
        onDoubleTap = { onDoubleTap?.invoke() },
    )

/**
 * Collapsible, faded, monospace section for a `:LOGBOOK:` drawer, same
 * header/body chrome as [CollapsibleKvSection], but each line is raw log text
 * (state changes, CLOCK entries) rather than a `:key: value` pair. Scrolls
 * horizontally without wrapping.
 */
@Composable
fun CollapsibleLogSection(
    label: String,
    lines: List<String>,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    /** Double-tapping anywhere in the expanded body (not the header) opens an editor scoped to this
     *  drawer. Null (default) leaves the section purely display-only. */
    onDoubleTap: (() -> Unit)? = null,
) {
    val c = MaterialTheme.grove
    CollapsibleDrawer(
        label = label,
        count = lines.size,
        expanded = expanded,
        onToggle = onToggle,
        modifier = modifier,
        wordWrap = false,
        onBodyDoubleTap = onDoubleTap,
    ) {
        // Each line takes its own direction: CLOCK/state lines start Latin and stay
        // LTR, a Persian note body reads RTL and aligns right.
        lines.forEach { line ->
            Text(
                line.trim(),
                style = TextStyle(textDirection = TextDirection.Content),
                fontFamily = PlexMono, fontSize = 12.sp, lineHeight = 1.5.em, color = c.ink2,
                softWrap = false,
            )
        }
    }
}

/**
 * Collapsible, faded, monospace section for a `#+BEGIN_x … #+END_x` block
 * (`QUOTE`, `SRC`, `EXAMPLE`, `VERSE`, `LATEX`, a custom name, …). Same
 * header/body chrome as [CollapsibleKvSection]; [label] is the upper-cased block
 * kind and [trailingLabel] (e.g. a `SRC` language) sits next to it. [affiliated]
 * are the folded-in `#+ATTR_*` / `#+CAPTION:` / `#+NAME:` lines, shown dimmer
 * above the content. Unlike the drawer sections this opens **expanded**: block
 * content is note content, not metadata.
 *
 * When [wordWrap] is true (`QUOTE`, `COMMENT`), lines wrap to the card width;
 * otherwise (the default) lines stay unwrapped and the body scrolls horizontally.
 */
@Composable
fun CollapsibleBlockSection(
    label: String,
    trailingLabel: String?,
    affiliated: List<String>,
    contentLines: List<String>,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    /** Double-tapping anywhere in the block body opens an editor scoped to this block. */
    onDoubleTap: (() -> Unit)? = null,
    wordWrap: Boolean = blockWordWraps(label),
    /** Optional 0-based index in [affiliated] to reveal-highlight (Search text match). */
    highlightAffiliatedIndex: Int? = null,
    /** Optional 0-based index in [contentLines] to reveal-highlight (Search text match). */
    highlightContentIndex: Int? = null,
    /** Reveal wash progress in `0f..1f`, read in draw scope to avoid recomposing the block. */
    highlightProgress: () -> Float = { 0f },
    /** Reports the highlighted line's coordinates so the host can scroll it into view. */
    onHighlightPositioned: ((LayoutCoordinates) -> Unit)? = null,
) {
    val c = MaterialTheme.grove
    CollapsibleDrawer(
        label = label,
        count = contentLines.size,
        expanded = expanded,
        onToggle = onToggle,
        modifier = modifier,
        trailingLabel = trailingLabel,
        wordWrap = wordWrap,
        onBodyDoubleTap = onDoubleTap,
    ) {
        val lineModifier = if (wordWrap) Modifier.fillMaxWidth() else Modifier
        fun Modifier.maybeHighlight(isTarget: Boolean): Modifier = if (!isTarget) {
            this
        } else {
            this
                .testTag("revealed_body_line")
                .onGloballyPositioned { onHighlightPositioned?.invoke(it) }
                .drawBehind {
                    val h = highlightProgress()
                    if (h > 0f) {
                        val bx = 4.dp.toPx()
                        val r = 4.dp.toPx()
                        drawRoundRect(
                            color = c.accentSoft.copy(alpha = c.accentSoft.alpha * h),
                            topLeft = Offset(-bx, 0f),
                            size = Size(size.width + bx * 2f, size.height),
                            cornerRadius = CornerRadius(r, r),
                        )
                    }
                }
        }
        affiliated.forEachIndexed { idx, line ->
            Text(
                line.trim(),
                fontFamily = PlexMono, fontSize = 12.sp, lineHeight = 1.5.em, color = c.ink3,
                softWrap = wordWrap,
                modifier = lineModifier.maybeHighlight(idx == highlightAffiliatedIndex),
            )
        }
        // Prose blocks (QUOTE, CENTER, ...) take each line's direction from its first
        // strong character, full width so an RTL line aligns right. Code stays LTR.
        val contentStyle = if (label == "SRC" || label == "EXAMPLE") TextStyle.Default
        else TextStyle(textDirection = TextDirection.Content)
        contentLines.forEachIndexed { idx, line ->
            Text(
                line,
                style = contentStyle,
                fontFamily = PlexMono, fontSize = 12.sp, lineHeight = 1.5.em, color = c.ink2,
                softWrap = wordWrap,
                modifier = lineModifier.maybeHighlight(idx == highlightContentIndex),
            )
        }
    }
}

@Composable
private fun CollapsibleDrawer(
    label: String,
    count: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    trailingLabel: String? = null,
    wordWrap: Boolean = false,
    onBodyDoubleTap: (() -> Unit)? = null,
    body: @Composable ColumnScope.() -> Unit,
) {
    val c = MaterialTheme.grove
    val caretRotation by animateFloatAsState(if (expanded) 90f else 0f, label = "collapsibleCaret")
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(c.surface2)
            .alpha(0.66f),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "▸",
                fontFamily = PlexMono, fontSize = 10.sp, color = c.ink3,
                modifier = Modifier.width(10.dp).rotate(caretRotation),
            )
            Spacer(Modifier.width(8.dp))
            Text(label, fontFamily = PlexMono, fontSize = 12.sp, color = c.ink3)
            if (trailingLabel != null) {
                Spacer(Modifier.width(8.dp))
                Text(trailingLabel, fontFamily = PlexMono, fontSize = 11.sp, color = c.synKw)
            }
            Spacer(Modifier.weight(1f))
            Text(count.toString(), fontFamily = PlexMono, fontSize = 11.sp, color = c.ink3)
        }
        if (expanded) {
            val scrollModifier = if (wordWrap) {
                Modifier
            } else {
                Modifier.horizontalScroll(rememberScrollState())
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .doubleTapEditRow(onBodyDoubleTap)
                    .then(scrollModifier)
                    .padding(start = 30.dp, end = 12.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                body()
            }
        }
    }
}
