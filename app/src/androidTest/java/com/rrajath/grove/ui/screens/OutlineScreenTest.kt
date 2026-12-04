package com.rrajath.grove.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rrajath.grove.ui.support.ScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device-only rendering & large-list scroll check for [OutlineScreen] on API 23
 * and API 36. Outline interactions (expand, FAB, swipe Narrow, double-tap file
 * view, event chips) live in `OutlineScreenRobolectricTest`.
 */
@RunWith(AndroidJUnit4::class)
class OutlineScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var env: ScreenTestEnv
    private val vm by lazy { env.documentViewModel() }

    @Before
    fun setUp() {
        env = ScreenTestEnv()
    }

    @After
    fun tearDown() {
        env.close()
    }

    @Test
    fun largeOutlineExpandsAndScrollsOnDevice() {
        composeRule.setGroveContent {
            OutlineScreen(
                notebookId = "large-subtree.org",
                onBack = {},
                onOpenNote = {},
                onCreateNote = {},
                viewModel = vm,
            )
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("outline_toggle").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithTag("outline_toggle")[0].performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("Section 01", substring = true).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("outline_list")
            .performScrollToNode(hasText("Section 72", substring = true))
        val target = composeRule.onNodeWithText("Section 72", substring = true)
        target.assertIsDisplayed()
        val bounds = target.getUnclippedBoundsInRoot()
        assertTrue("Section 72 width > 0", bounds.width.value > 0f)
        assertTrue("Section 72 height > 0", bounds.height.value > 0f)
    }
}
