package com.rrajath.grove.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.rrajath.grove.org.OrgBlock
import com.rrajath.grove.ui.components.playRevealHighlight
import com.rrajath.grove.ui.theme.grove
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/**
 * Coordinates scrolling to and briefly highlighting one body line in Read mode
 * when opened from a Search text match (mirroring Outline Reveal and Settings search).
 *
 * [targetLine] is 0-based within the `bodyLines` list passed to [BodyBlocks].
 */
internal class BodyLineRevealState(val targetLine: Int?) {
    var itemCoords by mutableStateOf<LayoutCoordinates?>(null)
    var targetCoords by mutableStateOf<LayoutCoordinates?>(null)
    val highlight = Animatable(0f)
    var active by mutableStateOf(false)

    fun wants(line: Int): Boolean = targetLine == line
    fun wantsIn(range: IntRange): Boolean = targetLine != null && targetLine in range
}

@Composable
internal fun rememberBodyLineReveal(targetLine: Int?): BodyLineRevealState =
    remember(targetLine) { BodyLineRevealState(targetLine) }

/**
 * Scrolls item 0 of [listState] so the anchored body line lands roughly a quarter of the way
 * down the viewport, then plays the standard [playRevealHighlight] wash once.
 */
@Composable
internal fun BodyLineRevealEffect(
    reveal: BodyLineRevealState,
    listState: LazyListState,
    revealDone: Boolean,
    onRevealDone: () -> Unit,
) {
    LaunchedEffect(reveal) {
        if (reveal.targetLine == null || revealDone) return@LaunchedEffect
        val ready = withTimeoutOrNull(1_000) {
            snapshotFlow {
                Triple(reveal.itemCoords, reveal.targetCoords, listState.layoutInfo.viewportSize.height)
            }.first { (item, anchor, vh) ->
                item != null && item.isAttached && anchor != null && anchor.isAttached && vh > 0
            }
        } ?: return@LaunchedEffect
        val (item, anchor, viewportHeight) = ready
        if (item == null || !item.isAttached || anchor == null || !anchor.isAttached) return@LaunchedEffect
        val yInItem = item.localPositionOf(anchor, Offset.Zero).y
        val scrollOffset = (yInItem - viewportHeight / 4f).roundToInt().coerceAtLeast(0)
        if (scrollOffset > 0) {
            listState.scrollToItem(0, scrollOffset)
        }
        reveal.active = true
        reveal.highlight.playRevealHighlight()
        reveal.active = false
        onRevealDone()
    }
}

/**
 * Marks a rendered body line as the reveal target when [isTarget] is true: reports its
 * coordinates for scrolling and draws the `accentSoft` wash behind it with symmetric bleed
 * (no layout shift, identical in LTR and RTL).
 */
internal fun Modifier.bodyLineRevealAnchor(
    reveal: BodyLineRevealState?,
    isTarget: Boolean,
    bleedX: Dp = 6.dp,
    bleedY: Dp = 2.dp,
    cornerRadius: Dp = 6.dp,
): Modifier {
    // Every Read-mode paragraph, item, block and image carries this; only the
    // target needs the composed part, so the rest skip `composed` altogether.
    if (reveal?.targetLine == null || !isTarget) return this
    return composed { revealWash(reveal, bleedX, bleedY, cornerRadius) }
}

@Composable
private fun Modifier.revealWash(reveal: BodyLineRevealState, bleedX: Dp, bleedY: Dp, cornerRadius: Dp): Modifier {
    val accentSoft = MaterialTheme.grove.accentSoft
    return this
        .testTag("revealed_body_line")
        .onGloballyPositioned { reveal.targetCoords = it }
        .drawBehind {
            if (reveal.active) {
                val h = reveal.highlight.value
                if (h > 0f) {
                    val bx = bleedX.toPx()
                    val by = bleedY.toPx()
                    val r = cornerRadius.toPx()
                    drawRoundRect(
                        color = accentSoft.copy(alpha = accentSoft.alpha * h),
                        topLeft = Offset(-bx, -by),
                        size = Size(size.width + bx * 2f, size.height + by * 2f),
                        cornerRadius = CornerRadius(r, r),
                    )
                }
            }
        }
}

/** True when [targetLine] (0-based in `bodyLines`) falls anywhere inside [block]. */
internal fun blockContainsBodyLine(block: OrgBlock.Block, targetLine: Int): Boolean {
    val endExclusive = if (block.keywordRun) {
        block.startLine + block.contentLines.size
    } else {
        // affiliated + #+BEGIN + contentLines + #+END
        block.startLine + block.affiliated.size + 1 + block.contentLines.size + 1
    }
    return targetLine in block.startLine until endExclusive
}

/** 0-based index into [OrgBlock.Block.affiliated] for [targetLine], or null. */
internal fun blockAffiliatedIndex(block: OrgBlock.Block, targetLine: Int): Int? {
    if (block.keywordRun) return null
    val idx = targetLine - block.startLine
    return idx.takeIf { it in block.affiliated.indices }
}

/** 0-based index into [OrgBlock.Block.contentLines] for [targetLine], or null. */
internal fun blockContentIndex(block: OrgBlock.Block, targetLine: Int): Int? {
    val contentStart = if (block.keywordRun) {
        block.startLine
    } else {
        block.startLine + block.affiliated.size + 1
    }
    val idx = targetLine - contentStart
    return idx.takeIf { it in block.contentLines.indices }
}
