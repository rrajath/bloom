package com.rrajath.grove.ui.agenda

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.LayoutDirection
import com.rrajath.grove.settings.AgendaCalendarView
import com.rrajath.grove.settings.AgendaCalendarWeekColumns
import com.rrajath.grove.settings.WeekStart
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.support.waitUntilRealTime
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/**
 * The Calendar tab inside the real Agenda screen and ViewModel, with today
 * pinned to Wed Dec 9, 2026: toolbar, week start, paging, header count and
 * cell taps (sections 5 and 6 of the agenda-calendar-view change).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class AgendaCalendarScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var env: RobolectricScreenTestEnv
    private val today: LocalDate = LocalDate.of(2026, 12, 9)
    private val vm by lazy { env.agendaViewModel(clock = { today }) }

    /** December holds 3 entries (two on Dec 4, one on Dec 15); Nov 30 holds 2 more. */
    private val vault = """
        #+TITLE: Calendar fixture

        * TODO Ship the release
        SCHEDULED: <2026-12-04 Fri>
        * TODO Pay rent
        DEADLINE: <2026-12-04 Fri>
        * TODO Book flights
        SCHEDULED: <2026-12-15 Tue>
        * TODO November errand
        SCHEDULED: <2026-11-30 Mon>
        * Team call
        <2026-11-30 Mon 10:00>
    """.trimIndent() + "\n"

    @Before
    fun setUp() {
        env = RobolectricScreenTestEnv(vaultFiles = mapOf("cal.org" to vault))
        settings { setWeekStart(WeekStart.SUNDAY) }
    }

    @After
    fun tearDown() {
        env.close()
    }

    private fun settings(block: suspend com.rrajath.grove.settings.SettingsRepository.() -> Unit) =
        runBlocking { env.settingsRepository.block() }

    private fun openCalendar(direction: LayoutDirection = LayoutDirection.Ltr) {
        composeRule.setGroveContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                AgendaScreen(onBack = {}, onOpenNote = {}, viewModel = vm)
            }
        }
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTag("agenda_tab_calendar").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithTag("agenda_tab_calendar").performClick()
        awaitTitle(null)
    }

    /** Waits until the toolbar title exists, and reads [expected] when given. */
    private fun awaitTitle(expected: String?) {
        composeRule.waitUntil(10_000) {
            val nodes = composeRule.onAllNodesWithTag("calendar_title").fetchSemanticsNodes()
            nodes.isNotEmpty() && (expected == null || nodes.first().text() == expected)
        }
    }

    private fun awaitCell(day: String, present: Boolean = true) {
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithTag("calendar_cell_$day").fetchSemanticsNodes().isNotEmpty() == present
        }
    }

    private fun androidx.compose.ui.semantics.SemanticsNode.text(): String =
        config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty()

    private fun todayHighlighted(expected: Boolean) =
        SemanticsMatcher.expectValue(TodayHighlighted, expected)

    // ---------------------------------------------------------------- 5.2 toolbar

    @Test
    fun todayButtonHighlightsAwayFromTodayAndJumpsBack() {
        openCalendar()
        awaitTitle("December 2026")
        composeRule.onNodeWithTag("calendar_today").assert(todayHighlighted(false))

        composeRule.onNodeWithTag("calendar_next").performClick()
        awaitTitle("January 2027")
        composeRule.onNodeWithTag("calendar_today").assert(todayHighlighted(true))

        composeRule.onNodeWithTag("calendar_today").performClick()
        awaitTitle("December 2026")
        composeRule.onNodeWithTag("calendar_today").assert(todayHighlighted(false))
    }

    @Test
    fun switchingViewPersistsTheSetting() {
        openCalendar()
        composeRule.onNodeWithText("Week").performClick()

        awaitTitle("Dec 6 – Dec 12")
        composeRule.waitUntilRealTime(5_000) { runBlocking { env.settingsRepository.current().agendaCalendarView } == AgendaCalendarView.WEEK }

        composeRule.onNodeWithText("2 Weeks").performClick()
        awaitTitle("Dec 6 – Dec 19")
        composeRule.waitUntilRealTime(5_000) { runBlocking { env.settingsRepository.current().agendaCalendarView } == AgendaCalendarView.TWO_WEEKS }
    }

    @Test
    fun previousAndNextMirrorInRtl() {
        openCalendar(LayoutDirection.Rtl)
        val previous = composeRule.onNodeWithTag("calendar_previous").fetchSemanticsNode().boundsInRoot
        val next = composeRule.onNodeWithTag("calendar_next").fetchSemanticsNode().boundsInRoot
        assertTrue("previous sits right of next in RTL: $previous vs $next", previous.left > next.left)

        composeRule.onNodeWithTag("calendar_previous").performClick()
        awaitTitle("November 2026")
    }

    // ---------------------------------------------------------------- 5.3 week start

    @Test
    fun changingStartOfWeekReordersAnOpenCalendar() {
        settings { setAgendaCalendarView(AgendaCalendarView.TWO_WEEKS) }
        openCalendar()
        awaitTitle("Dec 6 – Dec 19")
        awaitCell("2026-12-06")
        assertTrue(headerX("Sunday") < headerX("Monday"))

        settings { setWeekStart(WeekStart.MONDAY) }

        awaitTitle("Dec 7 – Dec 20")
        awaitCell("2026-12-06", present = false)
        awaitCell("2026-12-07")
        awaitCell("2026-12-09")
        assertTrue("Monday leads the header after the change", headerX("Monday") < headerX("Sunday"))
        val firstCell = cellX("2026-12-07")
        listOf("2026-12-08", "2026-12-09", "2026-12-13").forEach { assertTrue(cellX(it) > firstCell) }
    }

    private fun headerX(day: String): Float = composeRule.onAllNodes(
        SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(day)),
    ).fetchSemanticsNodes().single().boundsInRoot.left

    private fun cellX(day: String): Float = composeRule.onNodeWithTag("calendar_cell_$day").fetchSemanticsNode().boundsInRoot.left

    // ---------------------------------------------------------------- 5.4 paging

    @Test
    fun swipeAdvancesOneMonth() {
        openCalendar()
        awaitTitle("December 2026")
        composeRule.onNodeWithTag("calendar_pager").performTouchInput { swipeLeft() }

        awaitTitle("January 2027")
        assertEquals(java.time.YearMonth.of(2027, 1), vm.calendarState.value?.range?.month)
    }

    @Test
    fun sevenColumnWeekSwipeAdvancesOneWeek() {
        settings {
            setAgendaCalendarView(AgendaCalendarView.WEEK)
            setAgendaCalendarWeekColumns(AgendaCalendarWeekColumns.SEVEN)
        }
        openCalendar()
        awaitTitle("Dec 6 – Dec 12")
        composeRule.onNodeWithTag("calendar_pager").performTouchInput { swipeLeft() }

        awaitTitle("Dec 13 – Dec 19")
    }

    @Test
    fun fiveColumnWeekDragLeavesTheAnchor() {
        settings { setAgendaCalendarView(AgendaCalendarView.WEEK) }
        openCalendar()
        awaitTitle("Dec 6 – Dec 12")
        val before = vm.calendarState.value?.anchor

        composeRule.onNodeWithTag("calendar_pager").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("calendar_title").assertTextEquals("Dec 6 – Dec 12")
        assertEquals(before, vm.calendarState.value?.anchor)
    }

    // ---------------------------------------------------------------- 5.5 header count

    @Test
    fun monthHeaderCountExcludesDimmedDays() {
        settings { setWeekStart(WeekStart.MONDAY) }
        openCalendar()
        awaitTitle("December 2026")
        awaitCell("2026-11-30")

        // Nov 30's two entries are drawn (dimmed) but only December's three count.
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText("3 items").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, composeRule.onAllNodesWithText("5 items").fetchSemanticsNodes().size)
    }

    // ---------------------------------------------------------------- 6.2 grid

    @Test
    fun pagingFromAFiveWeekToASixWeekMonthKeepsCellHeight() {
        openCalendar()
        awaitTitle("December 2026") // Sunday start: Nov 29 to Jan 2 is five weeks of December.
        awaitCell("2026-12-15")
        val december = composeRule.onNodeWithTag("calendar_cell_2026-12-15").fetchSemanticsNode().size.height

        composeRule.onNodeWithTag("calendar_next").performClick()
        awaitTitle("January 2027") // Dec 27 to Feb 6: January needs all six weeks.
        awaitCell("2027-01-31")
        val january = composeRule.onNodeWithTag("calendar_cell_2027-01-15").fetchSemanticsNode().size.height

        assertEquals(december, january)
    }

    // ---------------------------------------------------------------- 6.4 taps and semantics

    @Test
    fun tappingACellOpensTheSheetForThatDay() {
        openCalendar()
        awaitCell("2026-12-04")
        composeRule.onNodeWithTag("calendar_cell_2026-12-04").performClick()

        composeRule.waitUntilRealTime(5_000) { vm.sheetDay.value == LocalDate.of(2026, 12, 4) }
    }

    @Test
    fun cellDescribesItsDateAndEntriesInOrder() {
        openCalendar()
        awaitCell("2026-12-04")
        composeRule.waitUntil(5_000) {
            composeRule.onNodeWithTag("calendar_cell_2026-12-04").fetchSemanticsNode()
                .config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { "Pay rent" in it }
        }
        val node = composeRule.onNodeWithTag("calendar_cell_2026-12-04").fetchSemanticsNode()
        assertEquals(
            listOf("Friday, December 4, 2026, 2 items, Deadline: Pay rent, Scheduled: Ship the release"),
            node.config[SemanticsProperties.ContentDescription],
        )
        assertTrue("a cell is one tappable node", node.config.contains(SemanticsActions.OnClick))

        awaitCell("2026-12-09")
        assertEquals(
            listOf("Wednesday, December 9, 2026, today"),
            composeRule.onNodeWithTag("calendar_cell_2026-12-09").fetchSemanticsNode().config[SemanticsProperties.ContentDescription],
        )
    }
}
