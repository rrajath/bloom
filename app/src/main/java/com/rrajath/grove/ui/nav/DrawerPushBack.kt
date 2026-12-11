package com.rrajath.grove.ui.nav

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.rrajath.grove.ui.theme.GroveColors

/** Scale of the page behind a fully open drawer. */
internal const val DRAWER_PUSH_BACK_SCALE = 0.92f

/** Corner radius of the page behind a fully open drawer (the bottom-sheet radius). */
internal val DRAWER_PUSH_BACK_CORNER = 24.dp

/**
 * Shadow elevation of the page behind a fully open drawer: the `NotebooksDock`'s 18dp,
 * the design system's largest floating-surface shadow. Scaled with the fraction so it
 * grows in rather than popping on.
 */
internal val DRAWER_PUSH_BACK_SHADOW = 18.dp

/** End-side (right in LTR) corner radius of the drawer sheet itself. */
internal val DRAWER_SHEET_CORNER = 16.dp

/** How far a dark theme's [GroveColors.bg] is darkened toward black for the backdrop. */
internal const val DRAWER_BACKDROP_DARKEN = 0.35f

/**
 * The color around the pushed-back page: a touch darker than the page's `bg`.
 * Light themes have a palette token for that ([GroveColors.surface2] sits just below
 * `bg`); dark themes' surfaces all step lighter, so there `bg` is darkened
 * [DRAWER_BACKDROP_DARKEN] toward black. A pure-black `bg` stays black.
 */
internal fun drawerBackdropColor(colors: GroveColors): Color =
    if (colors.surface2.luminance() < colors.bg.luminance()) {
        colors.surface2
    } else {
        lerp(colors.bg, Color.Black, DRAWER_BACKDROP_DARKEN)
    }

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
 * [backdrop] with a [DRAWER_PUSH_BACK_SHADOW] shadow, tracking [fraction] frame by frame (open/close animations, swipes,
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
internal fun Modifier.drawerPushBack(backdrop: Color, fraction: () -> Float): Modifier = this
    .drawBehind { if (fraction() > 0f) drawRect(backdrop) }
    .graphicsLayer {
        val p = fraction()
        val s = 1f + (DRAWER_PUSH_BACK_SCALE - 1f) * p
        scaleX = s
        scaleY = s
        if (p > 0f) {
            shape = FractionCornerShape.of(p)
            clip = true
            // Cast from the rounded outline onto the backdrop; HWUI draws it outside the
            // clip, from the outline alone, so the offscreen layer doesn't re-render for it.
            shadowElevation = DRAWER_PUSH_BACK_SHADOW.toPx() * p
            compositingStrategy = CompositingStrategy.Offscreen
        } else {
            shape = RectangleShape
            clip = false
            shadowElevation = 0f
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
