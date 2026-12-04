package com.rrajath.grove.ui.components

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.theme.GroveTheme
import com.rrajath.grove.ui.util.UiText
import com.rrajath.grove.ui.vault.OutlineToast
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * [ProvideSheetToast]: a screen's toast shows inside an open
 * [GroveModalBottomSheet], both the one present when the sheet opens and one
 * raised while it is open.
 */
@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class)
class SheetToastRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun shown(text: String) = composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `the sheet shows the screen's toast, then the next one raised while it is open`() {
        var toast by mutableStateOf<OutlineToast?>(OutlineToast(UiText.raw("First toast"), 1))
        composeRule.setContent {
            GroveTheme {
                ProvideSheetToast(toast) {
                    GroveModalBottomSheet(onDismissRequest = {}) { Text("Sheet body") }
                }
            }
        }
        composeRule.waitUntil(5_000) { shown("Sheet body") }
        assertTrue("the toast present when the sheet opened", shown("First toast"))

        toast = OutlineToast(UiText.raw("Second toast"), 2)
        composeRule.waitUntil(5_000) { shown("Second toast") }
    }
}
