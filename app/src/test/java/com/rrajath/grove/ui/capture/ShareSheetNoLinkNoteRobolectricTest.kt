package com.rrajath.grove.ui.capture

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.R
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.SharedPayload
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.theme.GroveTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * RR-317: Firefox's text-selection Share sends only the selected text (and the
 * subject "Share via"), never the page URL, so `%shared_url` expands to nothing.
 * The sheet says so in the quote card when a listed template uses `%shared_url`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp-xxhdpi")
class ShareSheetNoLinkNoteRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val note: String
        get() = ApplicationProvider.getApplicationContext<TestGroveApplication>().getString(R.string.share_sheet_no_link)

    /** The extras Firefox sent on device (RR-317), through the parser the share activity uses. */
    private val firefoxSelection = SharedPayload.from(
        subject = "Share via",
        sharedText = "The agent automatically activates skills that are relevant to your task.",
    )

    private val chromeHighlight = SharedPayload.from(
        subject = "Including link: https://example.com/",
        sharedText = "\"The passage\"\nhttps://example.com/a#:~:text=The%20passage",
    )

    private fun template(body: String) = CaptureTemplate(
        id = "t",
        name = "Checklist",
        targetFile = "inbox.org",
        location = TargetLocation.BottomOfFile,
        template = body,
    )

    private fun render(payload: SharedPayload, templates: List<CaptureTemplate>) {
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

    @Test
    fun selectionWithoutALinkShowsTheNoteWhenATemplateUsesSharedUrl() {
        render(firefoxSelection, listOf(template("* [[%shared_url][%shared_text]]")))
        composeRule.onNodeWithText(note).assertIsDisplayed()
    }

    @Test
    fun noNoteWhenNoListedTemplateUsesSharedUrl() {
        render(firefoxSelection, listOf(template("* %shared_text")))
        composeRule.onNodeWithText(note).assertDoesNotExist()
    }

    @Test
    fun noNoteWhenTheShareCarriesALink() {
        render(chromeHighlight, listOf(template("* [[%shared_url][%shared_text]]")))
        composeRule.onNodeWithText(note).assertDoesNotExist()
    }
}
