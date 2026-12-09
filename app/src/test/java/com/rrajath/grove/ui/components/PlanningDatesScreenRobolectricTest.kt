package com.rrajath.grove.ui.components

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.rrajath.grove.org.OrgTimestamp
import com.rrajath.grove.org.PlanningKind
import com.rrajath.grove.org.Repeater
import com.rrajath.grove.org.RepeaterType
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.setGroveContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class PlanningDatesScreenRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val event = LocalDate.now().plusDays(9)

    @Test
    fun rendersTheThreeTabs() {
        composeRule.setGroveContent {
            PlanningDatesScreen(
                title = "Pay rent",
                scheduled = null,
                deadline = null,
                active = emptyList(),
                focus = PlanningKind.SCHEDULED,
                onDismiss = {},
                onConfirm = { _, _, _ -> },
            )
        }
        composeRule.onNodeWithText("SCHEDULED").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("DEADLINE").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("ACTIVE").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun activeTabListsAPrefilledEventAndAppliesIt() {
        var applied: List<OrgTimestamp>? = null
        composeRule.setGroveContent {
            PlanningDatesScreen(
                title = "Team offsite",
                scheduled = null,
                deadline = null,
                active = listOf(OrgTimestamp(event)),
                focus = PlanningKind.ACTIVE,
                onDismiss = {},
                onConfirm = { _, _, active -> applied = active },
            )
        }

        composeRule.onNodeWithText("1 timestamp", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("Apply dates").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Apply dates").performClick()

        assertEquals(listOf(event), applied?.map { it.date })
    }

    @Test
    fun presetChipsShowOnLoadWithNothingSetAndApply() {
        var applied: OrgTimestamp? = null
        composeRule.setGroveContent {
            PlanningDatesScreen(
                title = "Pay rent",
                scheduled = null,
                deadline = null,
                active = emptyList(),
                focus = PlanningKind.SCHEDULED,
                onDismiss = {},
                onConfirm = { scheduled, _, _ -> applied = scheduled },
            )
        }

        composeRule.onNodeWithText("Today ·", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Today ·", substring = true).performScrollTo().performClick()

        composeRule.onNodeWithText("Apply dates").performClick()
        assertEquals(LocalDate.now(), applied?.date)
    }

    @Test
    fun switchingTabsMovesTheAccent() {
        composeRule.setGroveContent {
            PlanningDatesScreen(
                title = "Pay rent",
                scheduled = OrgTimestamp(LocalDate.now().plusDays(2)),
                deadline = null,
                active = emptyList(),
                focus = PlanningKind.SCHEDULED,
                onDismiss = {},
                onConfirm = { _, _, _ -> },
            )
        }
        composeRule.onNodeWithText("One day only", substring = true).performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithText("ACTIVE").performScrollTo().performClick()

        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("Long-press and drag", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    // --- Delay (SCHEDULED) and Warn before (DEADLINE) cookies ---

    private val day = LocalDate.now().plusDays(4)

    private fun screen(
        scheduled: OrgTimestamp? = null,
        deadline: OrgTimestamp? = null,
        focus: PlanningKind = PlanningKind.SCHEDULED,
        onConfirm: (OrgTimestamp?, OrgTimestamp?) -> Unit = { _, _ -> },
    ) = composeRule.setGroveContent {
        PlanningDatesScreen(
            title = "Pay rent",
            scheduled = scheduled,
            deadline = deadline,
            active = emptyList(),
            focus = focus,
            onDismiss = {},
            onConfirm = { s, d, _ -> onConfirm(s, d) },
        )
    }

    private fun apply() = composeRule.onNodeWithText("Apply dates").performClick()

    @Test
    fun scheduledDelayStepsAndChangesUnitTouchingOnlyTheCookie() {
        val start = OrgTimestamp(day, time = java.time.LocalTime.of(9, 30), warning = "-2d")
        var applied: OrgTimestamp? = null
        screen(scheduled = start, onConfirm = { s, _ -> applied = s })

        composeRule.onNodeWithText("Held back until 2 days after this date.").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("+").performScrollTo().performClick()
        composeRule.onNodeWithText("w").performScrollTo().performClick()
        composeRule.onNodeWithText("-3w").performScrollTo().assertIsDisplayed()
        apply()

        assertEquals(start.copy(warning = "-3w"), applied)
    }

    @Test
    fun scheduledDelaySwitchAddsAndRemovesTheCookie() {
        var applied: OrgTimestamp? = OrgTimestamp(day)
        screen(scheduled = OrgTimestamp(day), onConfirm = { s, _ -> applied = s })

        composeRule.onNodeWithContentDescription("Delay").performScrollTo().performClick()
        composeRule.onNodeWithText("-1d").performScrollTo().assertIsDisplayed()
        apply()
        assertEquals("-1d", applied?.warning)

        composeRule.onNodeWithContentDescription("Delay").performScrollTo().performClick()
        apply()
        assertNull(applied?.warning)
    }

    @Test
    fun deadlineTabEditsOnlyTheWarningAndLeavesScheduledAlone() {
        val sched = OrgTimestamp(day, warning = "-2d")
        var applied: Pair<OrgTimestamp?, OrgTimestamp?>? = null
        screen(
            scheduled = sched, deadline = OrgTimestamp(day.plusDays(3)), focus = PlanningKind.DEADLINE,
            onConfirm = { s, d -> applied = s to d },
        )

        composeRule.onNodeWithContentDescription("Delay").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Warn before").performScrollTo().performClick()
        composeRule.onNodeWithText("Warns you 1 day before the deadline.").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("h").performScrollTo().performClick()
        apply()

        assertEquals(sched, applied?.first)
        assertEquals("-1h", applied?.second?.warning)
    }

    @Test
    fun activeTabShowsNeitherCookieRow() {
        composeRule.setGroveContent {
            PlanningDatesScreen(
                title = "Offsite", scheduled = null, deadline = null,
                active = listOf(OrgTimestamp(day)), focus = PlanningKind.ACTIVE,
                onDismiss = {}, onConfirm = { _, _, _ -> },
            )
        }
        composeRule.onNodeWithContentDescription("Delay").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Warn before").assertDoesNotExist()
    }

    @Test
    fun firstOnlySwitchShowsOnlyOnARepeatingScheduledAndWritesADoubleDash() {
        val weekly = OrgTimestamp(day, repeater = Repeater(RepeaterType.CUMULATIVE, 1, 'w'), warning = "-2d")
        var applied: OrgTimestamp? = null
        screen(scheduled = weekly, onConfirm = { s, _ -> applied = s })

        composeRule.onNodeWithContentDescription("Only the first occurrence").performScrollTo().performClick()
        composeRule.onNodeWithText("--2d").performScrollTo().assertIsDisplayed()
        apply()
        assertEquals(weekly.copy(warning = "--2d"), applied)
    }

    /** Issue #135: on a narrow phone the Year unit chip ran off the card's edge. */
    @Test
    @Config(qualifiers = "w320dp-h1600dp") // tall, so the card is on screen without vertical scrolling
    fun yearUnitChipIsReachableOnANarrowScreen() {
        val daily = OrgTimestamp(day, repeater = Repeater(RepeaterType.CUMULATIVE, 1, 'd'))
        var applied: OrgTimestamp? = null
        screen(scheduled = daily, onConfirm = { s, _ -> applied = s })

        val year = composeRule.onNodeWithText("Year").performScrollTo()
        // boundsInRoot is clipped, so a chip squeezed or pushed off the card reports a
        // narrower visible width than its own size.
        val node = year.fetchSemanticsNode()
        val screenWidth = with(composeRule.density) { 320.dp.toPx() }
        assertTrue(
            "Year chip not fully visible: ${node.boundsInRoot} vs size ${node.size}",
            node.boundsInRoot.width == node.size.width.toFloat() && node.size.width > 0 &&
                node.boundsInRoot.right <= screenWidth,
        )
        year.performClick()
        apply()

        assertEquals(daily.copy(repeater = Repeater(RepeaterType.CUMULATIVE, 1, 'y')), applied)
    }

    @Test
    fun firstOnlySwitchIsHiddenOnAOneOffScheduled() {
        screen(scheduled = OrgTimestamp(day, warning = "-2d"))
        composeRule.onNodeWithText("-2d").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Only the first occurrence").assertDoesNotExist()
    }
}
