package com.rrajath.grove.ui.components

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.theme.GroveTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * RR-352: at 420dpi the 12dp cell padding is 31.5px and rounds up on each side, which
 * left the widest cell of a column 1px short of its text and wrapped its last character.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OrgTableViewCellWrapTest {
    @get:Rule
    val compose = createComposeRule()

    private fun assertWidestCellsStayOnOneLine() {
        // Several lengths, so the measured text width lands on different pixel remainders.
        val cells = (3..24).map { "Revenue".repeat(4).take(it) }
        compose.setContent {
            GroveTheme {
                OrgTableView(lines = listOf("| " + cells.joinToString(" | ") + " |"), onOpenLink = {}, onLinkLongPress = { _, _, _ -> }, onDoubleTap = {})
            }
        }
        val lineCounts = cells.map { cell ->
            val results = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(cell).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            cell to results.single().lineCount
        }
        assertEquals(emptyList<Pair<String, Int>>(), lineCounts.filter { it.second != 1 })
    }

    @Test
    @Config(application = TestGroveApplication::class, qualifiers = "420dpi")
    fun `widest cell does not wrap at 420dpi`() = assertWidestCellsStayOnOneLine()

    @Test
    @Config(application = TestGroveApplication::class, qualifiers = "xxhdpi")
    fun `widest cell does not wrap at 480dpi`() = assertWidestCellsStayOnOneLine()
}
