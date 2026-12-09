package com.rrajath.grove.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * The calendar widgets' provider XMLs against the launcher's own sizing rule, so a
 * widget can't again be left out of the picker on a stock 4x5 grid.
 *
 * The Pixel launcher (Launcher3, `LauncherAppWidgetProviderInfo.initSpans`) turns
 * each dp size into cells as `ceil((px + gap) / (cell + gap))`, taking the largest
 * minimum and the smallest maximum over every device profile it supports,
 * landscape included. It hides a widget whose minimum spans exceed the grid, and
 * it ignores `targetCellWidth`/`targetCellHeight` outside [min span, max span].
 * The profiles below were read with `dumpsys activity` from the Pixel launcher on
 * the `Pixel_9_Widgets` AVD (Pixel 9, API 35, 4x5 grid, 420dpi, no widget padding);
 * the rule reproduces every size its picker showed for the old XMLs.
 */
class CalendarWidgetProviderSizeTest {

    private data class Profile(val cellX: Int, val cellY: Int, val gapX: Int, val gapY: Int)

    private val density = 420f / 160f
    private val columns = 4
    private val rows = 5
    private val profiles = listOf(
        Profile(cellX = 205, cellY = 273, gapX = 42, gapY = 42), // portrait
        Profile(cellX = 390, cellY = 155, gapX = 32, gapY = 26), // landscape
    )

    /** Provider file -> the default cells the spec gives it. */
    private val expectedTargets = mapOf(
        "calendar_month_widget_info.xml" to (4 to 5),
        "calendar_month_agenda_widget_info.xml" to (4 to 5),
        "calendar_week_agenda_widget_info.xml" to (4 to 3),
        "calendar_two_weeks_widget_info.xml" to (4 to 4),
        // The Agenda (ledger) widget follows the same launcher rule.
        "ledger_widget_info.xml" to (4 to 3),
    )

    private fun span(dp: Float, cell: Int, gap: Int): Int =
        max(1, ceil((dp * density + gap) / (cell + gap)).toInt())

    private fun attrs(file: String): Map<String, String> {
        val xml = File("src/main/res/xml/$file").readText()
        return Regex("""android:(\w+)="([^"]*)"""").findAll(xml).associate { it.groupValues[1] to it.groupValues[2] }
    }

    private fun Map<String, String>.dp(name: String): Float? = get(name)?.removeSuffix("dp")?.toFloat()

    @Test
    fun everyCalendarWidgetIsListedAndPlacesAtItsTargetOnA4x5Grid() {
        for ((file, target) in expectedTargets) {
            val a = attrs(file)
            val targetX = a.getValue("targetCellWidth").toInt()
            val targetY = a.getValue("targetCellHeight").toInt()
            assertEquals("$file default cells", target, targetX to targetY)

            var minSpanX = 0
            var minSpanY = 0
            var maxSpanX = columns
            var maxSpanY = rows
            for (p in profiles) {
                minSpanX = max(minSpanX, span(a.dp("minResizeWidth") ?: a.dp("minWidth")!!, p.cellX, p.gapX))
                minSpanY = max(minSpanY, span(a.dp("minResizeHeight") ?: a.dp("minHeight")!!, p.cellY, p.gapY))
                minSpanX = max(minSpanX, span(a.dp("minWidth")!!, p.cellX, p.gapX))
                minSpanY = max(minSpanY, span(a.dp("minHeight")!!, p.cellY, p.gapY))
                a.dp("maxResizeWidth")?.let { maxSpanX = min(maxSpanX, span(it, p.cellX, p.gapX)) }
                a.dp("maxResizeHeight")?.let { maxSpanY = min(maxSpanY, span(it, p.cellY, p.gapY)) }
            }
            assertTrue("$file needs $minSpanX x $minSpanY cells: hidden from a ${columns}x$rows picker", minSpanX <= columns && minSpanY <= rows)
            assertTrue(
                "$file target ${targetX}x$targetY is outside its spans [$minSpanX..$maxSpanX] x [$minSpanY..$maxSpanY], so the launcher ignores it",
                targetX in minSpanX..maxSpanX && targetY in minSpanY..maxSpanY,
            )
        }
    }
}
