package com.rrajath.grove.ui.dailies

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.LayoutDirection
import com.rrajath.grove.org.LocalDates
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
 * The Dailies date picker pages months like the app's other calendars: a swipe follows
 * the finger, the ‹ / › arrows animate the same slide, and RTL mirrors the direction.
 * Each test then taps a day, so it checks the page the user sees is the month the pick
 * lands in, not just the label.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class DailyDatePickerPagingTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val start = YearMonth.of(2026, 6)
    private var picked: LocalDate? = null

    private fun sheet(direction: LayoutDirection = LayoutDirection.Ltr) = composeRule.setGroveContent {
        CompositionLocalProvider(LocalLayoutDirection provides direction) {
            DailyDatePickerSheet(
                initialMonth = start.atDay(10),
                existingDates = emptySet(),
                onPick = { picked = it },
                onDismiss = {},
            )
        }
    }

    private fun pager(): SemanticsNodeInteraction = composeRule.onNodeWithTag("dailies_calendar_pager")

    /** [day]'s cell on the page on screen; a neighbour page can stay composed off to one side. */
    private fun cell(day: Int): SemanticsNodeInteraction {
        composeRule.waitForIdle()
        val visible = pager().fetchSemanticsNode().boundsInRoot
        val nodes = composeRule.onAllNodes(hasText(day.toString()).and(hasAnyAncestor(hasTestTag("dailies_calendar_pager"))))
        val count = nodes.fetchSemanticsNodes().size
        val index = (0 until count).single { visible.contains(nodes[it].fetchSemanticsNode().boundsInRoot.center) }
        return nodes[index]
    }

    private fun assertShows(month: YearMonth) {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("dailies_month_label")
            .assertTextEquals(LocalDates.format(month, "yMMMM", "MMMM yyyy"))
    }

    @Test
    fun swipeLeftPagesToTheNextMonthAndATapPicksThere() {
        sheet()
        assertShows(start)
        pager().performTouchInput { swipeLeft() }
        assertShows(start.plusMonths(1))

        cell(15).performClick()
        assertEquals(start.plusMonths(1).atDay(15), picked)
    }

    @Test
    fun swipeRightPagesToThePreviousMonth() {
        sheet()
        pager().performTouchInput { swipeRight() }
        assertShows(start.minusMonths(1))

        cell(3).performClick()
        assertEquals(start.minusMonths(1).atDay(3), picked)
    }

    @Test
    fun inRtlASwipeRightPagesForward() {
        sheet(LayoutDirection.Rtl)
        pager().performTouchInput { swipeRight() }
        assertShows(start.plusMonths(1))

        cell(15).performClick()
        assertEquals(start.plusMonths(1).atDay(15), picked)
    }

    @Test
    fun arrowsSlideOneMonthPerTap() {
        sheet()
        composeRule.onNodeWithTag("dailies_month_next").performClick()
        assertShows(start.plusMonths(1))
        composeRule.onNodeWithTag("dailies_month_prev").performClick()
        composeRule.onNodeWithTag("dailies_month_prev").performClick()
        assertShows(start.minusMonths(1))

        cell(20).performClick()
        assertEquals(start.minusMonths(1).atDay(20), picked)
    }
}
