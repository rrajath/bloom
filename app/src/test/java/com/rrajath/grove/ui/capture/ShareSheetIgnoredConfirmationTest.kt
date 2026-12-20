package com.rrajath.grove.ui.capture

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.R
import com.rrajath.grove.capture.ShareIntake
import com.rrajath.grove.capture.SharedPayload
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.setGroveContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The one-tap confirmation for a file the ignore rules hide: it says the file won't show
 * in the app and offers only Done, since "Open in Editor" would open a file the app
 * doesn't list.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, sdk = [34])
class ShareSheetIgnoredConfirmationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context get() = ApplicationProvider.getApplicationContext<TestGroveApplication>()

    private fun show(ignored: Boolean) = composeRule.setGroveContent {
        ShareSheetContent(
            ShareSheetModel(
                SharedPayload(text = "A good read", url = "https://example.com/a"),
                ShareSheetState.SavedTemplate(
                    "bookmark",
                    "Bookmark",
                    ShareIntake.SavedEntry("bookmarks.org", 1, "A good read", null, "* A good read", ignored = ignored),
                ),
                "inbox",
                emptyList(),
            ),
            ShareSheetActions({}, {}, {}, {}, {}, {}),
        )
    }

    private val ignoredLine
        get() = context.getString(R.string.share_sheet_saved_ignored, context.getString(R.string.app_name))

    @Test
    fun `an ignored target shows the ignored line and only Done`() {
        show(ignored = true)

        composeRule.onNodeWithText(ignoredLine).assertIsDisplayed()
        composeRule.onNodeWithTag("share_open_in_editor").assertDoesNotExist()
        composeRule.onNodeWithTag("share_done").assertIsDisplayed()
    }

    @Test
    fun `a listed target keeps Open in Editor and no ignored line`() {
        show(ignored = false)

        composeRule.onNodeWithText(ignoredLine).assertDoesNotExist()
        composeRule.onNodeWithTag("share_open_in_editor").assertIsDisplayed()
    }
}
