package com.rrajath.grove.ui.nav

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp

/** Scale of the page behind a fully open drawer. */
internal const val DRAWER_PUSH_BACK_SCALE = 0.92f

/** Corner radius of the page behind a fully open drawer (the bottom-sheet radius). */
internal val DRAWER_PUSH_BACK_CORNER = 24.dp

/** End-side (right in LTR) corner radius of the drawer sheet itself. */
internal val DRAWER_SHEET_CORNER = 16.dp

/**
 * How far open a `ModalNavigationDrawer` is, 0 (closed) to 1 (open), from its
 * `DrawerState.currentOffset` and the measured width of its sheet. M3 anchors the
 * sheet at `-width` (closed) and `0` (open) in both layout directions (RTL mirrors
 * the placement, not the offset), so no direction handling is needed here. The
 * offset is NaN until the drawer's anchors are first measured: that reads as closed.
 */
internal fun drawerOpenFraction(offset: Float, drawerWidthPx: Int): Float {
    if (offset.isNaN() || drawerWidthPx <= 0) return 0f
    return ((drawerWidthPx + offset) / drawerWidthPx).coerceIn(0f, 1f)
}

/**
 * Pushes the page back as the drawer opens: it shrinks around its centre to
 * [DRAWER_PUSH_BACK_SCALE] and rounds its corners to [DRAWER_PUSH_BACK_CORNER] over a
 * black backdrop, tracking [fraction] frame by frame (open/close animations, swipes,
 * and scrim taps alike). The drawer's own scrim does the dimming.
 *
 * Cost per frame is kept to a recomposite of one cached layer:
 * - [fraction] is read only in the draw/layer phase, so a moving drawer never
 *   recomposes (or re-lays-out) the page.
 * - While pushed back the layer is [CompositingStrategy.Offscreen], a hardware layer:
 *   the page is rendered into it once at full size and the per-frame scale and clip
 *   only transform that bitmap. Without it, every frame re-draws the whole NavHost
 *   (text re-rasterised at a new scale each time), which is what made the motion jitter.
 * - The corner shape is one [FractionCornerShape] instance per fraction value
 *   rather than a fresh allocation inside the layer block.
 */
internal fun Modifier.drawerPushBack(fraction: () -> Float): Modifier = this
    .drawBehind { if (fraction() > 0f) drawRect(Color.Black) }
    .graphicsLayer {
        val p = fraction()
        val s = lerp(1f, DRAWER_PUSH_BACK_SCALE, p)
        scaleX = s
        scaleY = s
        if (p > 0f) {
            shape = FractionCornerShape.of(p)
            clip = true
            compositingStrategy = CompositingStrategy.Offscreen
        } else {
            shape = RectangleShape
            clip = false
            compositingStrategy = CompositingStrategy.Auto
        }
    }

/** [DRAWER_PUSH_BACK_CORNER] scaled by the drawer fraction, cached by value. */
private object FractionCornerShape {
    private var lastFraction = -1f
    private var lastShape: Shape = RectangleShape

    fun of(fraction: Float): Shape {
        if (fraction != lastFraction) {
            lastFraction = fraction
            lastShape = RoundedCornerShape(DRAWER_PUSH_BACK_CORNER * fraction)
        }
        return lastShape
    }
}
