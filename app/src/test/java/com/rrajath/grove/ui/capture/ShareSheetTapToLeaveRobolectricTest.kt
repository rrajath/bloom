package com.rrajath.grove.ui.capture

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpRect
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.R
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.SharedPayload
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.theme.GroveTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Spec share-intake, "Leaving the sheet saves to the default destination": the
 * hint says "Tap anywhere", so a tap on any of the open sheet's blank space
 * leaves it (saving to the default destination), not only a tap on the hero.
 * A tap between template tiles does nothing, so a near miss on a tile never
 * saves somewhere the user didn't pick.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp-xxhdpi")
class ShareSheetTapToLeaveRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val calls = mutableListOf<String>()

    private val payload = SharedPayload.from("Article Title", "https://example.com/a")

    private fun template(id: String, name: String) = CaptureTemplate(
        id = id,
        name = name,
        targetFile = "reading.org",
        location = TargetLocation.BottomOfFile,
        template = "* [[%shared_url][%shared_text]]",
    )

    private fun render() {
        composeRule.setContent {
            GroveTheme {
                ShareSheetContent(
                    ShareSheetModel(
                        payload,
                        ShareSheetState.Open,
                        "inbox",
                        listOf(template("a", "Idea"), template("b", "Read later"), template("c", "Quote")),
                    ),
                    ShareSheetActions(
                        onDontSave = { calls += "dontSave" },
                        onLeave = { calls += "leave" },
                        onTemplate = { calls += "template:${it.id}" },
                        onNoTemplates = { calls += "noTemplates" },
                        onOpenInEditor = { calls += "openInEditor" },
                        onDone = { calls += "done" },
                    ),
                )
            }
        }
        composeRule.waitForIdle()
    }

    private val hintText = ApplicationProvider.getApplicationContext<Context>().getString(R.string.share_sheet_hint, "inbox")

    private fun bounds(text: String): Rect =
        composeRule.onNodeWithText(text, useUnmergedTree = true).getBoundsInRoot().toPx()

    private fun boundsOfTag(tag: String): Rect = composeRule.onNodeWithTag(tag).getBoundsInRoot().toPx()

    private fun DpRect.toPx(): Rect {
        val density = composeRule.density.density
        return Rect(left.value * density, top.value * density, right.value * density, bottom.value * density)
    }

    /** Taps the sheet at [point], given in root coordinates. */
    private fun tapAt(point: Offset) {
        val sheet = boundsOfTag("share_sheet")
        composeRule.onNodeWithTag("share_sheet").performTouchInput { click(point - sheet.topLeft) }
        composeRule.waitForIdle()
    }

    @Test
    fun `a tap in the gap below the link preview leaves the sheet`() {
        render()
        val domain = bounds("example.com")
        val hint = bounds(hintText)
        assertTrue("expected a gap between the preview and the hint", hint.top - domain.bottom > 4f)

        tapAt(Offset(domain.center.x, (domain.bottom + hint.top) / 2))

        assertEquals(listOf("leave"), calls)
    }

    @Test
    fun `a tap on the hint leaves the sheet`() {
        render()
        tapAt(bounds(hintText).center)

        assertEquals(listOf("leave"), calls)
    }

    @Test
    fun `a tap beside Don't Save leaves the sheet`() {
        render()
        val dontSave = boundsOfTag("share_dont_save")

        tapAt(Offset(boundsOfTag("share_sheet").left + 40f, dontSave.center.y))

        assertEquals(listOf("leave"), calls)
    }

    @Test
    fun `a tap between template tiles does nothing`() {
        render()
        val a = boundsOfTag("share_template_a")
        val b = boundsOfTag("share_template_b")

        tapAt(Offset((a.right + b.left) / 2, a.center.y))

        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun `controls still do their own thing and do not also leave`() {
        render()
        tapAt(boundsOfTag("share_dont_save").center)
        tapAt(boundsOfTag("share_template_b").center)

        assertEquals(listOf("dontSave", "template:b"), calls)
    }
}
