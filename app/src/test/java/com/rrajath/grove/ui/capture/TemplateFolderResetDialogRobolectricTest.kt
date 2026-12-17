package com.rrajath.grove.ui.capture

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.LayoutDirection
import com.rrajath.grove.capture.TemplateFolderReset
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.theme.GroveTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The one-time notice after the first linked notes folder pick lists each reset template with its old folder. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class)
class TemplateFolderResetDialogRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val resets = listOf(
        TemplateFolderReset("Meeting", "work/meetings", "org-roam"),
        TemplateFolderReset("Reading", "books", "org-roam"),
    )

    private fun show(direction: LayoutDirection, onOk: () -> Unit = {}) {
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                GroveTheme { TemplateFolderResetDialog(resets, onOk) }
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun listsEachResetTemplateWithItsOldFolderAndOkDismisses() {
        var oks = 0
        show(LayoutDirection.Ltr) { oks++ }
        composeRule.onNodeWithText("Meeting").assertExists()
        composeRule.onNodeWithText("Moved from work/meetings to org-roam").assertExists()
        composeRule.onNodeWithText("Reading").assertExists()
        composeRule.onNodeWithText("Moved from books to org-roam").assertExists()
        composeRule.onNodeWithTag("template_folder_reset_ok").performClick()
        assertEquals(1, oks)
    }

    @Test
    fun rendersInRtl() {
        show(LayoutDirection.Rtl)
        composeRule.onNodeWithText("Moved from work/meetings to org-roam").assertExists()
        composeRule.onNodeWithTag("template_folder_reset_ok").assertExists()
    }
}
