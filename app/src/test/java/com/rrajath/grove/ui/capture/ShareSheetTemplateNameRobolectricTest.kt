package com.rrajath.grove.ui.capture

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.SharedPayload
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.theme.GroveTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Spec share-intake, "Template tiles show long names on up to three lines":
 * a long template name wraps instead of ellipsizing on its first line, a name
 * past three lines ellipsizes on the third, and tiles in a row stay top-aligned.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp-xxhdpi")
class ShareSheetTemplateNameRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val payload = SharedPayload(
        text = "How to take smart notes https://example.com/smart-notes",
        url = "https://example.com/smart-notes",
        subject = "How to take smart notes",
    )

    private fun template(id: String, name: String) = CaptureTemplate(
        id = id,
        name = name,
        targetFile = "reading.org",
        location = TargetLocation.BottomOfFile,
        template = "* [[%shared_url][%shared_text]]",
    )

    private val twoLine = "Reading list for later"
    private val tooLong = "A template name so long that it cannot fit in three lines on a tile"

    private fun render() {
        val templates = listOf(
            template("short", "Idea"),
            template("two", twoLine),
            template("long", tooLong),
        )
        composeRule.setContent {
            GroveTheme {
                ShareSheetContent(
                    ShareSheetModel(payload, ShareSheetState.Open, "inbox", templates),
                    ShareSheetActions({}, {}, {}, {}, {}, {}),
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun layoutOf(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        // Unmerged: the clickable tile merges its children, and the merged node's
        // layout action is the monogram letter's, not the name's.
        composeRule.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.single()
    }

    @Test
    fun longNameWrapsInFullWithoutEllipsis() {
        render()
        val layout = layoutOf(twoLine)
        assertTrue("expected the name to wrap, got ${layout.lineCount} line(s)", layout.lineCount > 1)
        assertFalse("the whole name must be visible", layout.hasVisualOverflow)
    }

    @Test
    fun nameLongerThanThreeLinesEllipsizesOnTheThird() {
        render()
        val layout = layoutOf(tooLong)
        assertEquals(TEMPLATE_NAME_MAX_LINES, layout.lineCount)
        assertTrue("the name must be cut with an ellipsis", layout.hasVisualOverflow)
        assertTrue(layout.isLineEllipsized(TEMPLATE_NAME_MAX_LINES - 1))
    }

    @Test
    fun tilesInARowStayTopAligned() {
        render()
        val tops = listOf("short", "two", "long").map {
            composeRule.onNodeWithTag("share_template_$it").getBoundsInRoot().top
        }
        assertEquals("tiles in one row share a top edge: $tops", 1, tops.distinct().size)
    }
}
