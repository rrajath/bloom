package com.rrajath.grove.ui.agenda

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.rrajath.grove.settings.AgendaCalendarView
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.agenda.calendar.CalendarEntry
import com.rrajath.grove.ui.agenda.calendar.CalendarKind
import com.rrajath.grove.ui.agenda.calendar.CalendarRange
import com.rrajath.grove.ui.support.setGroveContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/**
 * Month and 2-Week cells at font scales 1.0, 1.3 and 2.0: every pill, "+N more"
 * and count label lies inside its cell (nothing clipped), and a cell with
 * room for no pill shows its entry count instead.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp-xxhdpi")
class CalendarMonthGridFitTest(private val fontScale: Float) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "fontScale={0}")
        fun scales(): List<Array<Any>> = listOf(1.0f, 1.3f, 2.0f).map { arrayOf(it) }

        private val TODAY = LocalDate.of(2026, 12, 9)
        private val BUSY = LocalDate.of(2026, 12, 11) // In both the Month and the 2-Week range.
        private val THREE = LocalDate.of(2026, 12, 10)

        private fun entry(i: Int, kind: CalendarKind, start: LocalTime? = null) = CalendarEntry(
            fileName = "cal.org", lineIndex = i, title = "Entry number $i with a longer title",
            kind = kind, isDone = false, isRepeat = false, start = start, end = start?.plusHours(1),
        )

        private val ENTRIES: Map<LocalDate, List<CalendarEntry>> = mapOf(
            BUSY to List(6) { entry(it, CalendarKind.entries[it % 3], LocalTime.of(8 + it, 0)) },
            THREE to List(3) { entry(10 + it, CalendarKind.SCHEDULED) },
        )
    }

    @get:Rule
    val composeRule = createComposeRule()

    private fun grid(view: AgendaCalendarView, heightDp: Int) {
        val range = CalendarRange(view, TODAY, DayOfWeek.SUNDAY)
        composeRule.setGroveContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                Box(Modifier.size(391.dp, heightDp.dp)) {
                    CalendarMonthGrid(range, ENTRIES, TODAY, is24Hour = true, onOpenDay = {})
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun bottom(node: SemanticsNode): Float = node.positionInRoot.y + node.size.height

    /** Every label in [day]'s cell, and how many pills it shows. */
    private fun assertNothingClipped(day: LocalDate): Int {
        val cellTag = "calendar_cell_$day"
        val cell = composeRule.onNodeWithTag(cellTag, useUnmergedTree = true).fetchSemanticsNode()
        val inCell = hasAnyAncestor(hasTestTag(cellTag))
        var pills = 0
        listOf("calendar_pill", "calendar_more", "calendar_count").forEach { tag ->
            composeRule.onAllNodes(hasTestTag(tag) and inCell, useUnmergedTree = true).fetchSemanticsNodes().forEach { node ->
                if (tag == "calendar_pill") pills++
                assertTrue(
                    "$tag in $day ends at ${bottom(node)}, below its cell's ${bottom(cell)} (font scale $fontScale)",
                    bottom(node) <= bottom(cell) + 0.5f,
                )
            }
        }
        return pills
    }

    private fun texts(tag: String, day: LocalDate): List<String> =
        composeRule.onAllNodes(hasTestTag(tag) and hasAnyAncestor(hasTestTag("calendar_cell_$day")), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .map { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { it.text } }

    @Test
    fun monthCellsNeverClipAndCountTheRest() {
        grid(AgendaCalendarView.MONTH, heightDp = 520)
        val shown = assertNothingClipped(BUSY)
        assertNothingClipped(THREE)
        if (shown in 1..5) assertEquals(listOf("+${6 - shown} more"), texts("calendar_more", BUSY))
        if (shown == 0) assertEquals(listOf("6"), texts("calendar_count", BUSY))
        if (fontScale == 1.0f) assertTrue("a normal Month cell fits at least one pill", shown >= 1)
    }

    @Test
    fun twoWeekCellsNeverClip() {
        grid(AgendaCalendarView.TWO_WEEKS, heightDp = 360)
        val shown = assertNothingClipped(BUSY)
        assertNothingClipped(THREE)
        assertTrue("a 2-Week cell has room for a pill", shown >= 1)
        if (shown < 6) assertEquals(listOf("+${6 - shown} more"), texts("calendar_more", BUSY))
    }

    @Test
    fun aCellWithRoomForNoPillShowsItsCount() {
        // Six rows in 230dp leave each cell ~37dp: the day number and padding take most of it.
        grid(AgendaCalendarView.MONTH, heightDp = 230)
        assertNothingClipped(THREE)
        assertEquals(listOf("3"), texts("calendar_count", THREE))
        assertEquals(emptyList<String>(), texts("calendar_more", THREE))
    }
}
