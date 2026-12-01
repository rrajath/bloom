package com.rrajath.grove.ui.components

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.theme.GroveTheme
import com.rrajath.grove.ui.util.UiText
import com.rrajath.grove.ui.vault.OutlineSnack
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * [GroveUndoSnackbar] offers UNDO only for a snack that has something to undo.
 * A notice ("nothing was applied", "note added") on the same bar showed UNDO
 * too, and a tap reverted whatever undoable action came before it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class GroveUndoSnackbarRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var undos = 0

    private fun show(undoable: Boolean) {
        composeRule.setContent {
            GroveTheme {
                GroveUndoSnackbar(
                    snack = OutlineSnack(UiText.raw("Something happened"), 1, undoable),
                    onUndo = { undos++ },
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `an undoable snack shows UNDO and a tap undoes`() {
        show(undoable = true)

        composeRule.onAllNodesWithText("UNDO").assertCountEquals(1)
        composeRule.onNodeWithText("Something happened").performClick()
        assertEquals(1, undos)
    }

    @Test
    fun `a notice shows no UNDO and a tap does nothing`() {
        show(undoable = false)

        composeRule.onAllNodesWithText("UNDO").assertCountEquals(0)
        composeRule.onNodeWithText("Something happened").performClick()
        assertEquals(0, undos)
    }
}
