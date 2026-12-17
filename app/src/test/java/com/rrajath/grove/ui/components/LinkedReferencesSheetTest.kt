package com.rrajath.grove.ui.components

import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.vault.LinkedReferencesResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Linked tab lists links from outside the linked notes folder under an
 * "Outside <folder>" header after the folder's own groups, counted in the tab;
 * "Whole vault" has no such header.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class LinkedReferencesSheetTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun show(result: LinkedReferencesResult) = composeRule.setGroveContent {
        LinkedReferencesSheet(title = "Spaced repetition", result = result, onOpenReference = { _, _, _ -> }, onDismiss = {})
    }

    @Test
    fun `outside links sit under their own header after the folder's groups and count in the tab`() {
        show(LinkedReferencesSheetFixtures.withOutside)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Backlinks 2").assertExists()
        val header = composeRule.onNodeWithTag("linked_refs_outside_header")
        header.assertExists()
        composeRule.onNodeWithText("Outside org-roam").assertExists()

        val headerTop = header.getUnclippedBoundsInRoot().top
        val inFolderTop = composeRule.onNodeWithText("near.org").getUnclippedBoundsInRoot().top
        val outsideTop = composeRule.onNodeWithText("inbox.org").getUnclippedBoundsInRoot().top
        assertTrue("in-folder group above the header", inFolderTop < headerTop)
        assertTrue("outside group below the header", headerTop < outsideTop)
    }

    @Test
    fun `whole vault shows no outside header`() {
        show(LinkedReferencesSheetFixtures.wholeVault)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Backlinks 2").assertExists()
        assertEquals(0, composeRule.onAllNodesWithTag("linked_refs_outside_header").fetchSemanticsNodes().size)
    }
}
