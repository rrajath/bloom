package com.rrajath.grove.ui.components

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import kotlin.math.ceil
import kotlin.math.floor

/** Line height of a wrapped title, as a multiple of its font size. */
private const val WRAPPED_LINE_HEIGHT = 1.25f

/** Zero-width space: an invisible line-break opportunity for the platform line breaker. */
private const val ZWSP = '​'

/** Delimiters a wrapped file name may break after; `.` breaks before instead (see [wrapFriendlyFileName]). */
private val BREAK_AFTER = setOf('-', '_', '/', ' ')

/**
 * [name] with an invisible break opportunity at each delimiter, so a wrapped
 * title breaks there rather than mid-word: after `-`, `_`, `/` and spaces, and
 * before `.` so an extension moves down whole (`meeting-notes` / `.org`, never
 * `meeting-notes.` / `org`). A run with no delimiter still breaks mid-word when
 * it alone is wider than the line.
 */
internal fun wrapFriendlyFileName(name: String): String = buildString(name.length + 8) {
    name.forEachIndexed { i, ch ->
        if (ch == '.' && i > 0 && last() != ZWSP) append(ZWSP)
        append(ch)
        if (ch in BREAK_AFTER && i < name.lastIndex) append(ZWSP)
    }
}

/**
 * Largest font size from [maxSp] down to [minSp], in [stepSp] steps, at which
 * [fitsOnOneLine] holds, or null when even [minSp] doesn't fit.
 */
internal fun largestFittingFontSize(
    maxSp: Float,
    minSp: Float,
    stepSp: Float,
    fitsOnOneLine: (Float) -> Boolean,
): Float? {
    var sp = maxSp
    while (sp >= minSp - 0.001f) {
        if (fitsOnOneLine(sp)) return sp
        sp -= stepSp
    }
    return null
}

/**
 * [largestFittingFontSize] for text whose one-line width at a size is
 * [widthAt] (px), from about two measurements instead of one per step.
 *
 * Unhinted text width scales with font size, so the width at [maxSp] predicts
 * the size that fills [maxWidth]; that size, snapped down to the [stepSp] grid,
 * is checked with one more measurement. Widths are whole pixels rounded up, so
 * the prediction can be a hair low: a grid point the rounding could hide is
 * measured too. A size that still overflows falls back to stepping down.
 */
internal fun estimatedFittingFontSize(
    maxSp: Float,
    minSp: Float,
    stepSp: Float,
    maxWidth: Int,
    widthAt: (Float) -> Int,
): Float? {
    val widthAtMax = widthAt(maxSp)
    if (widthAtMax <= maxWidth) return maxSp
    fun fits(sp: Float) = widthAt(sp) <= maxWidth
    // Grid points are maxSp - k * stepSp, as largestFittingFontSize visits them.
    fun snapDown(sp: Float): Float = maxSp - ceil((maxSp - sp) / stepSp - 0.001f).coerceAtLeast(1f) * stepSp
    val lowestGrid = maxSp - floor((maxSp - minSp) / stepSp + 0.002f) * stepSp
    // The largest size the rounding could allow: width at maxSp at most 1px over its true value.
    val upper = snapDown(maxSp * maxWidth / (widthAtMax - 1).coerceAtLeast(1))
    if (upper < lowestGrid - 0.001f) return null
    var sp = snapDown(maxSp * maxWidth / widthAtMax).coerceAtLeast(lowestGrid)
    if (!fits(sp)) return largestFittingFontSize(sp - stepSp, minSp, stepSp, ::fits)
    while (sp + stepSp <= upper + 0.001f && fits(sp + stepSp)) sp += stepSp
    return sp
}

/**
 * A top bar title (a file name) that stays on one line by shrinking from
 * [maxFontSize] toward [minFontSize]. Past [minFontSize] it wraps at that size
 * onto up to [maxLines] lines, breaking at delimiters (see
 * [wrapFriendlyFileName]) and mid-word only when a run has none, then ellipsizes.
 *
 * Wrapped lines use a tight line height ([WRAPPED_LINE_HEIGHT] x [minFontSize],
 * padding trimmed): at Plex Mono's natural ~1.7x, two lines plus the Outline
 * bar's note-count line overflow the fixed 56dp bar and clip the count.
 *
 * Accessibility and test text is always [text] itself, without the invisible
 * break characters.
 */
@Composable
fun FitOrWrapTitle(
    text: String,
    fontFamily: FontFamily,
    fontWeight: FontWeight,
    color: Color,
    modifier: Modifier = Modifier,
    maxFontSize: TextUnit = 17.sp,
    minFontSize: TextUnit = 13.sp,
    maxLines: Int = 2,
    onTextLayout: (TextLayoutResult) -> Unit = {},
) {
    BoxWithConstraints(modifier.clearAndSetSemantics { this.text = AnnotatedString(text) }) {
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val fontResolver = LocalFontFamilyResolver.current
        val maxWidth = constraints.maxWidth
        val fitted = remember(text, maxWidth, density, fontResolver, fontFamily, fontWeight, maxFontSize, minFontSize) {
            if (maxWidth == Constraints.Infinity) {
                maxFontSize.value
            } else {
                estimatedFittingFontSize(maxFontSize.value, minFontSize.value, stepSp = 0.5f, maxWidth) { sp ->
                    measurer.measure(
                        text,
                        TextStyle(fontFamily = fontFamily, fontWeight = fontWeight, fontSize = sp.sp),
                        softWrap = false,
                        maxLines = 1,
                    ).size.width
                }
            }
        }
        val wrapped = fitted == null
        Text(
            if (wrapped) wrapFriendlyFileName(text) else text,
            fontFamily = fontFamily,
            fontWeight = fontWeight,
            fontSize = fitted?.sp ?: minFontSize,
            color = color,
            softWrap = wrapped,
            maxLines = if (wrapped) maxLines else 1,
            overflow = TextOverflow.Ellipsis,
            lineHeight = if (wrapped) (minFontSize.value * WRAPPED_LINE_HEIGHT).sp else TextUnit.Unspecified,
            style = if (wrapped) {
                LocalTextStyle.current.copy(
                    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
                )
            } else {
                LocalTextStyle.current
            },
            onTextLayout = onTextLayout,
        )
    }
}
