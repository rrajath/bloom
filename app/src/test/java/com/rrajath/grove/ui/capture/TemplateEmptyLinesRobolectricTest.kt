package com.rrajath.grove.ui.capture

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.theme.GroveTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The template editor's Spacing steppers: what a tap stores, and the 0..9 bounds. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class TemplateEmptyLinesRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var before by mutableIntStateOf(0)
    private var after by mutableIntStateOf(9)

    private fun show() = composeRule.setContent {
        GroveTheme {
            EmptyLinesSection(
                before = before, after = after,
                onBeforeChange = { before = it }, onAfterChange = { after = it },
            )
        }
    }

    @Test
    fun `plus raises the stored value and the bounds disable the buttons`() {
        show()
        composeRule.onNodeWithTag("template_empty_before_minus").assertIsNotEnabled()
        composeRule.onNodeWithTag("template_empty_before_plus").performClick()
        composeRule.onNodeWithTag("template_empty_before_plus").performClick()
        assertEquals(2, before)
        composeRule.onNodeWithTag("template_empty_before_value").assertTextEquals("2")
        composeRule.onNodeWithTag("template_empty_before_minus").assertIsEnabled()

        composeRule.onNodeWithTag("template_empty_after_plus").assertIsNotEnabled()
        composeRule.onNodeWithTag("template_empty_after_minus").performClick()
        assertEquals(8, after)
    }
}
