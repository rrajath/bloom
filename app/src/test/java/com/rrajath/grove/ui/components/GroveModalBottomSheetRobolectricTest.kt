package com.rrajath.grove.ui.components

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsPropertiesAndroid
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.theme.GroveTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * [GroveModalBottomSheet] renders inside its own Dialog window, so it does not
 * inherit `testTagsAsResourceId = true` from `MainActivity`. Without setting it
 * on the sheet content, Maestro / UiAutomator cannot match tags inside sheets
 * (such as `metadata_clock_in` in `13-clocking.yaml`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class GroveModalBottomSheetRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `sheet content exposes testTagsAsResourceId inside its own window`() {
        composeRule.setContent {
            GroveTheme {
                GroveModalBottomSheet(
                    onDismissRequest = {},
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                ) {
                    Text("Probe", Modifier.testTag("sheet_probe"))
                }
            }
        }
        composeRule.waitForIdle()

        val probe = composeRule.onNodeWithTag("sheet_probe").fetchSemanticsNode()
        val hasResourceIdAncestor = generateSequence(probe) { it.parent }
            .any { it.config.getOrNull(SemanticsPropertiesAndroid.TestTagsAsResourceId) == true }

        assertTrue(
            "Expected GroveModalBottomSheet to set testTagsAsResourceId = true on its window content",
            hasResourceIdAncestor,
        )
    }
}
