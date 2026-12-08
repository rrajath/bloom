package com.rrajath.grove.ui.agenda

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.click
import androidx.compose.ui.unit.LayoutDirection
import com.rrajath.grove.settings.AgendaCalendarView
import com.rrajath.grove.settings.AgendaCalendarWeekColumns
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.agenda.calendar.AllDayLabel
import com.rrajath.grove.ui.agenda.calendar.CalendarEntry
import com.rrajath.grove.ui.agenda.calendar.CalendarKind
import com.rrajath.grove.ui.agenda.calendar.CalendarRange
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.vault.NoteRef
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.abs

/**
 * The Week time grid (section 7 of the agenda-calendar-view change): scroll
 * skeleton and column count, all-day tray and blocks, initial position and
 * now line, tap targets and traversal order.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class CalendarWeekGridTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val wednesday: LocalDate = LocalDate.of(2026, 12, 9)
    private val opened = mutableListOf<NoteRef>()
    private val days = mutableListOf<LocalDate>()

    private fun entry(
        line: Int,
        title: String,
        kind: CalendarKind = CalendarKind.SCHEDULED,
        start: LocalTime? = null,
        end: LocalTime? = null,
        allDay: AllDayLabel = AllDayLabel.None,
    ) = CalendarEntry("cal.org", line, title, kind, isDone = false, isRepeat = false, start = start, end = end, allDayLabel = allDay)

    private fun at(h: Int, m: Int = 0): LocalTime = LocalTime.of(h, m)

    private fun show(
        entries: Map<LocalDate, List<CalendarEntry>> = emptyMap(),
        today: LocalDate = wednesday,
        anchor: LocalDate = wednesday,
        firstDay: DayOfWeek = DayOfWeek.SUNDAY,
        columns: Int = 5,
        now: LocalTime = at(8),
        direction: LayoutDirection = LayoutDirection.Ltr,
    ) {
        val range = CalendarRange(AgendaCalendarView.WEEK, anchor, firstDay)
        composeRule.setGroveContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                CalendarWeekGrid(
                    range = range,
                    entries = entries.mapValues { (_, l) -> l.sortedWith(CalendarEntry.ORDER) },
                    today = today,
                    is24Hour = true,
                    columns = columns,
                    onOpenDay = { days += it },
                    onOpenNote = { opened += it },
                    now = { now },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun bounds(tag: String): Rect = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun rootWidth(): Float = composeRule.onRoot().fetchSemanticsNode().boundsInRoot.width

    private fun near(a: Float, b: Float, tolerance: Float = 2f) = abs(a - b) <= tolerance

    // ---------------------------------------------------------------- 7.1 skeleton

    @Test
    fun headerTrayAndGridStayAlignedAfterAHorizontalScroll() {
        // Today outside the week, so the grid opens unscrolled.
        show(today = LocalDate.of(2027, 1, 20))
        val width = rootWidth()
        assertTrue("Saturday starts off screen", bounds("calendar_week_column_2026-12-12").right > width + 1f ||
            bounds("calendar_week_column_2026-12-12").width < 1f)

        composeRule.onNodeWithTag("calendar_week_grid").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()

        val header = bounds("calendar_week_header_2026-12-12")
        assertTrue("the drag scrolled Saturday into view: $header in $width", header.width > 1f && near(header.right, width))
        listOf("calendar_week_column_2026-12-12", "calendar_allday_2026-12-12").forEach { tag ->
            val other = bounds(tag)
            assertTrue("$tag follows the header: ${other.left} vs ${header.left}", near(other.left, header.left))
        }
    }

    @Test
    fun fiveColumnsShowFiveDaysWithThePinnedGutter() {
        show(today = LocalDate.of(2027, 1, 20))
        val width = rootWidth()
        val gutter = bounds("calendar_hours")
        val column = bounds("calendar_week_column_2026-12-06")
        assertTrue("five columns fill the width beside the gutter", near(column.width * 5 + gutter.width, width))
        assertTrue("Friday starts past the right edge", bounds("calendar_week_column_2026-12-11").left >= width - 2f)
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp")
    fun wideWindowFitsAllSevenColumnsWhateverTheSetting() {
        val state = CalendarUiState(
            range = CalendarRange(AgendaCalendarView.WEEK, wednesday, DayOfWeek.SUNDAY),
            today = wednesday,
            weekColumns = AgendaCalendarWeekColumns.FIVE,
            showDone = false,
            entries = emptyMap<LocalDate, kotlinx.collections.immutable.ImmutableList<CalendarEntry>>().toImmutableMap(),
        )
        composeRule.setGroveContent { AgendaCalendar(state, { _, _ -> }, {}, {}) }
        composeRule.waitForIdle()

        val width = rootWidth()
        val saturday = bounds("calendar_week_column_2026-12-12")
        assertTrue("Saturday fits on screen: $saturday in $width", saturday.right <= width + 1f)
        // Sunday follows the gutter directly: no column is scrolled out of view.
        val sunday = bounds("calendar_week_column_2026-12-06")
        assertTrue("Sunday at the gutter: $sunday", near(sunday.left, bounds("calendar_hours").right))
        assertTrue("equal columns", near(sunday.width, saturday.width))
    }

    @Test
    fun cornerShowsTheIsoWeekNumber() {
        show()
        val node = composeRule.onNodeWithTag("calendar_week_number").fetchSemanticsNode()
        assertEquals(listOf("Week 50"), node.config[SemanticsProperties.ContentDescription])
    }

    // ---------------------------------------------------------------- 7.2 tray and blocks

    @Test
    fun allDayTrayShowsThreePillsAndMoreWithMultiDayTimes() {
        show(
            entries = mapOf(
                wednesday to listOf(entry(1, "A"), entry(2, "B"), entry(3, "C"), entry(4, "D"), entry(5, "Timed", start = at(9))),
                LocalDate.of(2026, 12, 7) to listOf(entry(6, "Conference", CalendarKind.ACTIVE, allDay = AllDayLabel.StartOnly(at(9)))),
            ),
            columns = 7,
        )
        val pills = composeRule.onAllNodes(
            hasTestTag("calendar_pill") and hasAncestorTag("calendar_allday_$wednesday"),
            useUnmergedTree = true,
        ).fetchSemanticsNodes()
        assertEquals("three pills, the timed entry is on the grid", 3, pills.size)
        composeRule.onNodeWithTag("calendar_allday_more_$wednesday", useUnmergedTree = true).fetchSemanticsNode()
        val conference = composeRule.onAllNodes(
            hasTestTag("calendar_pill") and hasAncestorTag("calendar_allday_2026-12-07"),
            useUnmergedTree = true,
        ).fetchSemanticsNodes().single()
        assertEquals(listOf("Event: Conference, 09:00"), conference.config[SemanticsProperties.ContentDescription])
    }

    @Test
    fun rangedBlockSpansItsDurationAndSingleTimeTakesAnHour() {
        show(
            entries = mapOf(
                wednesday to listOf(
                    entry(1, "Ranged", start = at(9), end = at(10, 30)),
                    entry(2, "Pin", start = at(14)),
                ),
            ),
            columns = 7,
        )
        val blocks = composeRule.onAllNodesWithTag("calendar_block", useUnmergedTree = true).fetchSemanticsNodes()
            .associateBy { it.config[SemanticsProperties.ContentDescription].single() }
        val hour = blocks.getValue("Scheduled: Pin, 14:00").boundsInRoot.height + 2f.dpPx()
        val ranged = blocks.getValue("Scheduled: Ranged, 09:00–10:30").boundsInRoot
        assertTrue("1.5h block is 1.5x a 1h block: ${ranged.height} vs $hour", near(ranged.height + 2f.dpPx(), hour * 1.5f, 3f))
    }

    @Test
    fun fiveOverlappingEventsShowThreeLanesAndAPlusTwo() {
        show(entries = mapOf(wednesday to (1..5).map { entry(it, "E$it", CalendarKind.ACTIVE, at(9), at(10)) }), columns = 7)
        val blocks = composeRule.onAllNodesWithTag("calendar_block", useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(3, blocks.size)
        val overflow = composeRule.onNodeWithTag("calendar_block_overflow", useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(listOf("+2 more"), overflow.config[SemanticsProperties.ContentDescription])
        val lefts = (blocks.map { it.boundsInRoot.left } + overflow.boundsInRoot.left).sorted()
        assertTrue("four side-by-side lanes: $lefts", lefts.zipWithNext().all { (a, b) -> b > a + 5f })
    }

    // ---------------------------------------------------------------- 7.3 initial position and now line

    @Test
    fun saturdayTodayInAFiveColumnMondayWeekIsVisible() {
        val saturday = LocalDate.of(2026, 12, 12)
        show(today = saturday, anchor = saturday, firstDay = DayOfWeek.MONDAY)
        val column = bounds("calendar_week_header_$saturday")
        val width = rootWidth()
        val gutter = bounds("calendar_hours").width
        assertTrue("Saturday in view without scrolling: $column in $gutter..$width", column.left >= gutter - 1f && column.right <= width + 1f)
    }

    @Test
    fun rtlOpensWithTodayInTheSecondColumnFromTheStartEdge() {
        // Sunday week, today Wednesday (index 3): scrolled two columns from the start (right) edge.
        show(direction = LayoutDirection.Rtl)
        val width = rootWidth()
        val gutter = bounds("calendar_hours")
        assertTrue("the gutter sits on the right in RTL", near(gutter.right, width))
        val wednesdayHeader = bounds("calendar_week_header_$wednesday")
        val columnWidth = wednesdayHeader.width
        assertTrue(
            "Wednesday is the second column from the gutter: ${wednesdayHeader.right} vs ${gutter.left - columnWidth}",
            near(wednesdayHeader.right, gutter.left - columnWidth),
        )
    }

    @Test
    fun opensAnHourBeforeNowOnTheCurrentWeekAndAtSevenOtherwise() {
        val hourPx = 48f
        val days = CalendarRange(AgendaCalendarView.WEEK, wednesday, DayOfWeek.SUNDAY).days
        assertEquals(
            (hourPx * 9.5f).toInt() to (100f * 2).toInt(),
            weekInitialScroll(days, wednesday, at(10, 30), columns = 5, hourPx = hourPx, columnPx = 100f),
        )
        assertEquals(
            (hourPx * 7).toInt() to 0,
            weekInitialScroll(days, LocalDate.of(2027, 1, 20), at(10, 30), columns = 5, hourPx = hourPx, columnPx = 100f),
        )
        // Just after midnight clamps to the top; 7 columns never scroll sideways.
        assertEquals(0 to 0, weekInitialScroll(days, wednesday, at(0, 20), columns = 7, hourPx = hourPx, columnPx = 100f))
        // A Saturday in a Monday week scrolls as far as it can (two columns).
        val monday = CalendarRange(AgendaCalendarView.WEEK, wednesday, DayOfWeek.MONDAY).days
        assertEquals(200, weekInitialScroll(monday, LocalDate.of(2026, 12, 12), at(8), 5, hourPx, 100f).second)
    }

    @Test
    fun gridOpensScrolledToAnHourBeforeNow() {
        show(now = at(8), columns = 7)
        val scroll = bounds("calendar_week_scroll")
        // 07:00 sits at the top edge, so 08:00's label is one hour (48dp) below it, lifted 6dp.
        val eight = bounds("calendar_hour_8")
        assertTrue("${eight.top} vs ${scroll.top}", near(eight.top + 6f.dpPx(), scroll.top + 48f.dpPx(), 3f))
    }

    @Test
    fun nowLineSitsOnTodaysColumnOnly() {
        show(now = at(10, 30), columns = 7)
        val line = bounds("calendar_now_line")
        val today = bounds("calendar_week_column_$wednesday")
        assertTrue(near(line.left, today.left) && near(line.right, today.right))
    }

    @Test
    fun noNowLineOffTheCurrentWeek() {
        show(today = LocalDate.of(2027, 1, 20), columns = 7)
        assertEquals(0, composeRule.onAllNodesWithTag("calendar_now_line", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    // ---------------------------------------------------------------- 7.4 taps and traversal

    private fun busyWeek() = mapOf(
        wednesday to listOf(
            entry(1, "Late", start = at(14)),
            entry(2, "Early", start = at(9), end = at(10)),
            entry(3, "Mid", CalendarKind.ACTIVE, start = at(11)),
            entry(4, "Untimed"),
        ),
        LocalDate.of(2026, 12, 10) to (1..5).map { entry(10 + it, "Sync $it", CalendarKind.ACTIVE, at(9), at(10)) } +
            listOf(entry(20, "U1"), entry(21, "U2"), entry(22, "U3"), entry(23, "U4")),
    )

    private fun hasAncestorTag(tag: String) = androidx.compose.ui.test.hasAnyAncestor(hasTestTag(tag))

    @Test
    fun tappingABlockOpensItsNote() {
        show(busyWeek(), columns = 7)
        composeRule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Scheduled: Early, 09:00–10:00")))
            .performClick()
        assertEquals(listOf(NoteRef("cal.org", 2)), opened)
        assertTrue(days.isEmpty())
    }

    @Test
    fun tappingAnAllDayPillOpensItsNote() {
        show(busyWeek(), columns = 7)
        composeRule.onNode(hasTestTag("calendar_pill") and hasAncestorTag("calendar_allday_$wednesday"), useUnmergedTree = true)
            .performClick()
        assertEquals(listOf(NoteRef("cal.org", 4)), opened)
        assertTrue(days.isEmpty())
    }

    @Test
    fun tappingADayHeaderOpensTheDay() {
        show(busyWeek(), columns = 7)
        composeRule.onNodeWithTag("calendar_week_header_2026-12-11").performClick()
        assertEquals(listOf(LocalDate.of(2026, 12, 11)), days)
    }

    @Test
    fun tappingTheEmptyAllDayAreaOpensTheDay() {
        show(busyWeek(), columns = 7)
        composeRule.onNodeWithTag("calendar_allday_2026-12-07").performClick()
        assertEquals(listOf(LocalDate.of(2026, 12, 7)), days)
        assertTrue(opened.isEmpty())
    }

    @Test
    fun tappingMoreAndPlusNOpenTheDay() {
        show(busyWeek(), columns = 7)
        val thursday = LocalDate.of(2026, 12, 10)
        composeRule.onNodeWithTag("calendar_allday_more_$thursday", useUnmergedTree = true).performClick()
        composeRule.onNodeWithTag("calendar_block_overflow", useUnmergedTree = true).performClick()
        assertEquals(listOf(thursday, thursday), days)
        assertTrue(opened.isEmpty())
    }

    @Test
    fun tappingAnEmptySlotDoesNothing() {
        show(busyWeek(), columns = 7)
        // 12:30 on Monday: no block anywhere near.
        composeRule.onNodeWithTag("calendar_week_column_2026-12-07").performTouchInput {
            click(androidx.compose.ui.geometry.Offset(centerX, 12.5f * 48f.dpPx()))
        }
        composeRule.waitForIdle()
        assertTrue(opened.isEmpty())
        assertTrue(days.isEmpty())
    }

    @Test
    fun blocksAreReadInTimeOrderWithinTheirDay() {
        show(busyWeek(), columns = 7)
        val column = composeRule.onNodeWithTag("calendar_week_column_$wednesday", useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(true, column.config.getOrNull(SemanticsProperties.IsTraversalGroup))
        val blocks = column.descendants().filter { it.config.getOrNull(SemanticsProperties.TestTag) == "calendar_block" }
        val byTraversal = blocks.sortedBy { it.traversalIndex() }.map { it.config[SemanticsProperties.ContentDescription].single() }
        assertEquals(
            listOf("Scheduled: Early, 09:00–10:00", "Event: Mid, 11:00", "Scheduled: Late, 14:00"),
            byTraversal,
        )
    }

    private fun SemanticsNode.descendants(): List<SemanticsNode> = children.flatMap { listOf(it) + it.descendants() }

    /** A block's traversal index sits on its placement node, the block itself or a wrapper around it. */
    private fun SemanticsNode.traversalIndex(): Float {
        var node: SemanticsNode? = this
        while (node != null) {
            node.config.getOrNull(SemanticsProperties.TraversalIndex)?.let { return it }
            node = node.parent
        }
        error("no traversal index on $this")
    }

    private fun Float.dpPx(): Float = this * composeRule.density.density
}
