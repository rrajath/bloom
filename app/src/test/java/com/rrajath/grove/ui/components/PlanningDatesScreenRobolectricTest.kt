package com.rrajath.grove.ui.components

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.rrajath.grove.org.OrgTimestamp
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
}
