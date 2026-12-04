package com.rrajath.grove.clock

import android.content.Context
import androidx.glance.appwidget.updateAll
import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.org.clockSummary
import com.rrajath.grove.org.clocks
import com.rrajath.grove.widget.ClockWidget
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import java.time.LocalDateTime

/**
 * What the clock's surfaces outside the app show: the running clock (null when
 * none), the minutes already closed on its heading by the mode line's rule, how
 * many other clocks are open, and whether the notification is on.
 */
data class ClockSurfaceState(
    val clock: RunningClock?,
    val priorMinutes: Int,
    val others: Int,
    val notify: Boolean,
)

/** Draws a [ClockSurfaceState]: the notification and the widget on a device, a list in tests. */
fun interface ClockSurfaceRenderer {
    suspend fun render(state: ClockSurfaceState)
}

/**
 * Keeps the clock notification and the clock widget in step with the index's
 * open clocks, wherever they were started, and the notification setting.
 * [running] should be the index's own query (not a `StateFlow` seeded empty),
 * so a one-off [refresh] sees the real rows and nothing flashes away and back.
 */
class ClockSurfaces(
    private val running: Flow<List<RunningClock>>,
    private val notificationEnabled: Flow<Boolean>,
    private val openDoc: suspend (fileName: String) -> OrgDocument?,
    private val renderer: ClockSurfaceRenderer,
    private val now: () -> LocalDateTime = LocalDateTime::now,
) {
    /** Follow the index for as long as the caller's scope lives (from app start). */
    suspend fun follow() {
        combine(running, notificationEnabled.distinctUntilChanged()) { clocks, enabled -> clocks to enabled }
            .distinctUntilChanged()
            .collect { (clocks, enabled) -> renderer.render(state(clocks, enabled)) }
    }

    /** Draw once from the index as it is now (after a reboot, before anything else has run). */
    suspend fun refresh() {
        renderer.render(state(running.first(), notificationEnabled.first()))
    }

    private suspend fun state(clocks: List<RunningClock>, enabled: Boolean): ClockSurfaceState {
        val clock = clocks.firstOrNull()
        return ClockSurfaceState(
            clock = clock,
            priorMinutes = if (clock != null && enabled) priorMinutes(clock.id) else 0,
            others = (clocks.size - 1).coerceAtLeast(0),
            notify = enabled,
        )
    }

    /**
     * Minutes already closed on [clock]'s heading since its mode-line start
     * (`clockTotalStart`), which the notification's chronometer adds to the
     * running span so it reads as Emacs' total does. Zero when the file can't
     * be read or the clock is no longer in it.
     */
    internal suspend fun priorMinutes(clock: ClockId): Int {
        val doc = openDoc(clock.fileName) ?: return 0
        val h = doc.headlines.firstOrNull { h -> doc.clocks(h).any { it.isRunning && it.start == clock.start } }
            ?: return 0
        return doc.clockSummary.modeLineClosedMinutes(h, now())
    }

    companion object {
        /** The device's surfaces: [ClockNotification] (when enabled) and every [ClockWidget]. */
        fun androidRenderer(context: Context) = ClockSurfaceRenderer { s ->
            if (!s.notify || s.clock == null) {
                ClockNotification.hide(context)
            } else {
                ClockNotification.show(context, s.clock, s.priorMinutes, s.others)
            }
            ClockWidget().updateAll(context)
        }
    }
}
