package com.rrajath.grove.ui.components.clock

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.rrajath.grove.BuildConfig
import com.rrajath.grove.R
import com.rrajath.grove.clock.ClockId
import com.rrajath.grove.clock.ClockStartSeconds
import com.rrajath.grove.org.OrgClock
import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.org.OrgHeadline
import com.rrajath.grove.org.clockSummary
import com.rrajath.grove.org.runningClock
import com.rrajath.grove.ui.theme.PlexMono
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicInteger

/**
 * What a surface offers for clocking one heading: nothing, Clock in, or the running
 * clock with Out and Cancel. [Running.closedMinutes] is the mode-line total without
 * the running clock, so the shown total grows with the live session.
 */
sealed interface ClockControl {
    data object Hidden : ClockControl

    class Idle(val onIn: () -> Unit) : ClockControl

    class Running(
        val start: LocalDateTime,
        val closedMinutes: Int,
        val onOut: () -> Unit,
        val onCancel: () -> Unit,
    ) : ClockControl

    companion object {
        /** [h]'s clock in [doc]: [Running] when its own clock runs, else [Idle]; [Hidden] with no heading. */
        fun of(
            doc: OrgDocument?,
            h: OrgHeadline?,
            onIn: () -> Unit,
            onOut: () -> Unit,
            onCancel: () -> Unit,
            now: LocalDateTime = LocalDateTime.now(),
        ): ClockControl {
            if (doc == null || h == null) return Hidden
            val start = doc.runningClock(h)?.start ?: return Idle(onIn)
            return Running(start, doc.clockSummary.modeLineClosedMinutes(h, now), onOut, onCancel)
        }
    }
}

/**
 * Exact clock-in moments ([ClockStartSeconds.exact]), provided at the app root,
 * so every live timer counts from the second the clock started on this device.
 */
val LocalClockStarts = compositionLocalOf<Map<ClockId, LocalDateTime>> { emptyMap() }

/** Where a live timer for the clock stamped [start] counts from; see [ClockStartSeconds.displayStart]. */
@Composable
fun liveStart(start: LocalDateTime): LocalDateTime = ClockStartSeconds.displayStart(LocalClockStarts.current, start, null)

/** Debug builds count live [rememberClockTicker]s, so a test can catch one that outlives its screen. */
object ClockTickers {
    private val count = AtomicInteger()

    val active: Int get() = count.get()

    internal fun started() {
        if (BuildConfig.DEBUG) count.incrementAndGet()
    }

    internal fun stopped() {
        if (BuildConfig.DEBUG) count.decrementAndGet()
    }
}

/**
 * The current time, updated on each second boundary while the screen is at least
 * STARTED; it stops in the background and when the caller leaves composition.
 * Read it only in a small leaf (as [ClockFigure] does) so only that leaf recomposes.
 */
@Composable
fun rememberClockTicker(): State<LocalDateTime> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState(LocalDateTime.now(), lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            ClockTickers.started()
            try {
                while (true) {
                    value = LocalDateTime.now()
                    delay(1_000L - LocalDateTime.now().nano / 1_000_000)
                }
            } finally {
                ClockTickers.stopped()
            }
        }
    }
}

/**
 * A running clock's live figure: the session as `h:mm:ss`, then the total as `h:mm`
 * (`0:25:13 · 1:40`), the total being [closedMinutes] plus the session. Null
 * [closedMinutes] shows the session alone.
 */
@Composable
fun ClockFigure(
    start: LocalDateTime,
    closedMinutes: Int?,
    color: Color,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 13.5.sp,
    fontWeight: FontWeight = FontWeight.SemiBold,
    /** Spell the total out (`0:25:13 · 1:40 total`), as Read mode's chip does. */
    totalLabel: Boolean = false,
) {
    val now by rememberClockTicker()
    val seconds = Duration.between(liveStart(start), now).seconds.coerceAtLeast(0)
    val session = OrgClock.hmmss(seconds)
    val text = if (closedMinutes == null) {
        session
    } else {
        // The total counts from the stamp, as Emacs' mode line and the logged line do.
        val stampMinutes = Duration.between(start, now).toMinutes().coerceAtLeast(0).toInt()
        val total = OrgClock.hmm(closedMinutes + stampMinutes)
        stringResource(if (totalLabel) R.string.clock_figure_total else R.string.clock_figure, session, total)
    }
    Text(
        text,
        fontFamily = PlexMono, fontWeight = fontWeight, fontSize = fontSize, color = color,
        maxLines = 1, softWrap = false,
        modifier = modifier,
    )
}

/** The running-clock mark next to a heading or task: `Icons.Outlined.Timer`. */
@Composable
fun RunningClockMark(
    size: Dp,
    tint: Color,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    Icon(Icons.Outlined.Timer, contentDescription = contentDescription, tint = tint, modifier = modifier.size(size))
}

/** CSS `ease`, the prototype's pulse timing. */
private val CssEase = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)

/**
 * The live dot of a running clock: [size] across, ringed [ring] wide in [color] at
 * 28%, pulsing (opacity 1 to 0.55, scale 1 to 0.86) every 1.8 s. The ring is drawn
 * outside the layout bounds, like a CSS box-shadow, so it takes no space.
 */
@Composable
fun PulsingClockDot(color: Color, modifier: Modifier = Modifier, size: Dp = 8.dp, ring: Dp = 3.dp) {
    val pulse = rememberInfiniteTransition(label = "clockDot")
    val t = pulse.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900, easing = CssEase), RepeatMode.Reverse),
        label = "clockDotPulse",
    )
    Box(
        modifier
            .size(size)
            .drawBehind {
                // Draw alpha and scale directly instead of via graphicsLayer: an
                // alpha < 1f layer allocates an offscreen buffer at the Box's
                // layout bounds (`size`), which clips the outer halo ring at the
                // dot's edge. Drawing the halo as a Stroke avoids overlap with the
                // translucent core while letting it extend past `size`.
                val progress = t.value
                val dotAlpha = 1f - 0.45f * progress
                val scale = 1f - 0.14f * progress
                val coreRadius = (this.size.minDimension / 2f) * scale
                val ringWidth = ring.toPx() * scale
                drawCircle(
                    color = color.copy(alpha = 0.28f * dotAlpha),
                    radius = coreRadius + ringWidth / 2f,
                    style = Stroke(width = ringWidth),
                )
                drawCircle(
                    color = color.copy(alpha = dotAlpha),
                    radius = coreRadius,
                )
            },
    )
}
