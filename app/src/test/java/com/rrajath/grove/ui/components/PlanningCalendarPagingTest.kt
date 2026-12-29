package com.rrajath.grove.ui.components

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.LayoutDirection
import com.rrajath.grove.org.LocalDates
import com.rrajath.grove.org.OrgTimestamp
import com.rrajath.grove.org.PlanningDates
import com.rrajath.grove.org.PlanningKind
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.setGroveContent
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.YearMonth

/**
 * The Planning Dates calendar pages months: a swipe follows the finger, the ‹ / › arrows
 * animate the same slide, a month set elsewhere (a tab switch) jumps the pager, and an
 * ACTIVE-tab range drag never turns the page. Each test then taps or applies a day, so it
 * checks the page the user sees is the month the action lands in, not just the label.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class PlanningCalendarPagingTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val thisMonth = YearMonth.now()
    private var scheduled: OrgTimestamp? = null
    private var active: List<OrgTimestamp>? = null

    private fun screen(
        focus: PlanningKind = PlanningKind.SCHEDULED,
        initialScheduled: OrgTimestamp? = null,
        initialDeadline: OrgTimestamp? = null,
        direction: LayoutDirection = LayoutDirection.Ltr,
    ) = composeRule.setGroveContent {
        CompositionLocalProvider(LocalLayoutDirection provides direction) {
            PlanningDatesScreen(
                title = "Pay rent",
                dates = PlanningDates(initialScheduled, initialDeadline, emptyList()),
                focus = focus,
                onDismiss = {},
                onConfirm = { scheduled = it.scheduled; active = it.active },
            )
        }
    }

    private fun pager(): SemanticsNodeInteraction =
        composeRule.onNodeWithTag("planning_calendar_pager").performScrollTo()

    private fun cell(day: Int): SemanticsNodeInteraction =
        composeRule.onNode(hasText(day.toString()).and(hasAnyAncestor(hasTestTag("planning_calendar_pager"))))

    private fun assertShows(month: YearMonth) {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("planning_month_label")
            .assertTextEquals(month.format(LocalDates.formatter("yMMM", "MMM yyyy")))
    }

    private fun apply() = composeRule.onNodeWithText("Apply dates").performClick()

    /** Center of [day]'s cell, relative to the pager node. */
    private fun cellCenterInPager(day: Int): Offset {
        val cellBounds = cell(day).fetchSemanticsNode().boundsInRoot
        val pagerBounds = composeRule.onNodeWithTag("planning_calendar_pager").fetchSemanticsNode().boundsInRoot
        return cellBounds.center - pagerBounds.topLeft
    }

    @Test
    fun swipeLeftPagesToTheNextMonthAndATapLandsThere() {
        screen()
        assertShows(thisMonth)
        pager().performTouchInput { swipeLeft() }
        assertShows(thisMonth.plusMonths(1))

        cell(15).performClick()
        apply()
        assertEquals(thisMonth.plusMonths(1).atDay(15), scheduled?.date)
    }

    @Test
    fun swipeRightPagesToThePreviousMonth() {
        screen()
        pager().performTouchInput { swipeRight() }
        assertShows(thisMonth.minusMonths(1))

        cell(3).performClick()
        apply()
        assertEquals(thisMonth.minusMonths(1).atDay(3), scheduled?.date)
    }

    @Test
    fun inRtlASwipeRightPagesForward() {
        screen(direction = LayoutDirection.Rtl)
        pager().performTouchInput { swipeRight() }
        assertShows(thisMonth.plusMonths(1))
    }

    @Test
    fun inRtlATapSetsTheDayUnderTheFinger() {
        screen(direction = LayoutDirection.Rtl)
        pager()
        cell(15).performClick()
        apply()
        assertEquals(thisMonth.atDay(15), scheduled?.date)
    }

    @Test
    fun arrowsSlideOneMonthPerTap() {
        screen()
        pager()
        composeRule.onNodeWithTag("planning_month_next").performClick()
        assertShows(thisMonth.plusMonths(1))
        composeRule.onNodeWithTag("planning_month_prev").performClick()
        composeRule.onNodeWithTag("planning_month_prev").performClick()
        assertShows(thisMonth.minusMonths(1))

        cell(20).performClick()
        apply()
        assertEquals(thisMonth.minusMonths(1).atDay(20), scheduled?.date)
    }

    @Test
    fun switchingTabsJumpsThePagerToThatTabsMonth() {
        val later = thisMonth.plusMonths(3)
        screen(
            focus = PlanningKind.DEADLINE,
            initialScheduled = OrgTimestamp(later.atDay(9)),
            initialDeadline = OrgTimestamp(LocalDate.now()),
        )
        assertShows(thisMonth)
        composeRule.onNodeWithText("SCHEDULED").performScrollTo().performClick()
        assertShows(later)

        pager()
        cell(5).performClick()
        apply()
        assertEquals(later.atDay(5), scheduled?.date)
    }

    @Test
    fun afterASwipeATabSwitchBackToThisMonthStillJumps() {
        // The settled page must reach the screen's month state: otherwise setting it back
        // to the month it already (wrongly) holds is a no-op and the pager stays put.
        screen(
            focus = PlanningKind.SCHEDULED,
            initialScheduled = OrgTimestamp(thisMonth.atDay(9)),
            initialDeadline = OrgTimestamp(thisMonth.atDay(20)),
        )
        pager().performTouchInput { swipeLeft() }
        assertShows(thisMonth.plusMonths(1))
        composeRule.onNodeWithText("DEADLINE").performScrollTo().performClick()
        assertShows(thisMonth)
    }

    @Test
    fun anActiveRangeDragAcrossTheGridDoesNotTurnThePage() {
        screen(focus = PlanningKind.ACTIVE)
        pager()
        // The full week row holding the 15th, dragged from its end edge to its start edge:
        // a page-sized horizontal drag that would turn the page if the pager took it.
        val rowTop = cell(15).fetchSemanticsNode().boundsInRoot.top
        val row = (8..22).filter { cell(it).fetchSemanticsNode().boundsInRoot.top == rowTop }
        val first = row.first()
        val last = row.last()
        val from = cellCenterInPager(last)
        val to = cellCenterInPager(first)
        pager().performTouchInput {
            down(from)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            for (i in 1..12) moveTo(from + (to - from) * (i / 12f))
            up()
        }
        assertShows(thisMonth)

        apply()
        val range = active?.single()
        assertEquals(thisMonth.atDay(first), range?.date)
        assertEquals(thisMonth.atDay(last), range?.rangeEnd)
    }
}
