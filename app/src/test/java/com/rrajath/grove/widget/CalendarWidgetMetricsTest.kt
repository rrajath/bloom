package com.rrajath.grove.widget

import com.rrajath.grove.ui.agenda.calendar.CalendarEntry
import com.rrajath.grove.ui.agenda.calendar.CalendarKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.rrajath.grove.widget.CalendarWidgetMetrics as M

/** The bars-grid cell fit, retuned to the `widgets.html` metrics (task 4.2). */
class CalendarWidgetMetricsTest {

    // Round line heights so the expected numbers read off the mockup metrics directly.
    private val lines = M.Lines(weekday = 12f, pillTitle = 12f, pillTime = 11f, more = 11f, header = 17f)

    private fun entries(n: Int, kind: CalendarKind = CalendarKind.SCHEDULED) =
        (0 until n).map { CalendarEntry("work.org", it, "Item $it", kind, false, false, null, null) }

    private fun fitW1(entries: List<CalendarEntry>, body: Float) = M.fit(entries, body, lines, { 1 }, { false })

    @Test
    fun `a one-line pill is its title plus 2dp padding top and bottom`() {
        assertEquals(16f, M.pillHeight(1, timed = false, lines))
    }

    @Test
    fun `a W4 pill adds its second title line and a time line 1dp under it`() {
        assertEquals(4f + 24f + 1f + 11f, M.pillHeight(2, timed = true, lines))
    }

    @Test
    fun `a cell that fits two pills shows two of five entries and leaves room for more`() {
        // Two 16dp pills, a 2dp gap, then "+3 more" (2dp gap + 11dp line).
        val body = 16f + 2f + 16f + 2f + 11f
        assertEquals(2, fitW1(entries(5), body))
        assertEquals(1, fitW1(entries(5), body - 0.5f))
    }

    @Test
    fun `the last entry needs no more line`() {
        assertEquals(3, fitW1(entries(3), 16f * 3 + 2f * 2))
    }

    @Test
    fun `zero pills when even one cannot fit beside the more line, so the cell shows a count`() {
        assertEquals(0, fitW1(entries(3), 16f + 2f + 11f - 0.5f))
    }

    @Test
    fun `never more than eight pills however tall the cell`() {
        assertEquals(M.MAX_PILLS, fitW1(entries(20), 10_000f))
    }

    @Test
    fun `whatever the height, the pills shown plus the more line fit, and one more pill would not`() {
        val all = entries(6, CalendarKind.DEADLINE)
        var body = 0f
        while (body <= 200f) {
            val n = fitW1(all, body)
            val used = n * 16f + maxOf(0, n - 1) * M.PILL_GAP
            val more = if (n < all.size) (if (n > 0) M.PILL_GAP else 0f) + lines.more else 0f
            if (n > 0) assertTrue("body=$body n=$n", used + more <= body)
            if (n < all.size && n < M.MAX_PILLS) {
                val next = n + 1
                val usedNext = next * 16f + (next - 1) * M.PILL_GAP
                val moreNext = if (next < all.size) M.PILL_GAP + lines.more else 0f
                assertTrue("body=$body n=$n", usedNext + moreNext > body)
            }
            body += 0.5f
        }
    }

    @Test
    fun `a bars row splits what the card padding, header and weekday row leave`() {
        // 12 top + 24 header + 8 + 12 weekday + 8 + 11 bottom = 75dp of chrome.
        assertEquals((560f - 75f) / 5, M.barsRowHeight(560f, 5, lines))
        // A header line taller than the 24dp buttons pushes the grid down.
        assertEquals((560f - 81f) / 5, M.barsRowHeight(560f, 5, lines.copy(header = 30f)))
    }

    @Test
    fun `a deadline pill has a 3dp rail and so less title width than a scheduled one`() {
        assertEquals(
            M.pillTextWidth(360f, CalendarKind.SCHEDULED) - 0.5f,
            M.pillTextWidth(360f, CalendarKind.DEADLINE),
        )
    }
}
