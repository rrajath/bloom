package com.rrajath.grove.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.unit.sp
import com.rrajath.grove.ui.theme.PlexSans
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.theme.GroveTheme
import com.rrajath.grove.ui.theme.PlexMono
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
 * RR-264: the Outline top bar's file name shrinks to stay on one line, and only
 * past the 13sp floor wraps (at delimiters, onto at most 2 lines). Real text
 * measurement needs NATIVE graphics. In a 200dp slot, Plex Mono fits about 19
 * characters at 17sp and 25 at 13sp.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class FitOrWrapTitleRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun layout(name: String): TextLayoutResult {
        var result: TextLayoutResult? = null
        composeRule.setContent {
            GroveTheme {
                Box(Modifier.width(200.dp)) {
                    FitOrWrapTitle(
                        name,
                        fontFamily = PlexMono, fontWeight = FontWeight.SemiBold, color = Color.Black,
                        modifier = Modifier.testTag("title"),
                        onTextLayout = { result = it },
                    )
                }
            }
        }
        composeRule.waitForIdle()
        return result!!
    }

    private fun TextLayoutResult.line(i: Int) =
        layoutInput.text.text.substring(getLineStart(i), getLineEnd(i, visibleEnd = true)).replace("​", "")

    private val TextLayoutResult.sp get() = layoutInput.style.fontSize.value

    @Test
    fun shortNameKeepsFullSizeOnOneLine() {
        val r = layout("inbox.org")
        assertEquals(17f, r.sp)
        assertEquals(1, r.lineCount)
    }

    @Test
    fun nameTooWideAt17spShrinksAndStaysOnOneLine() {
        val r = layout("quarterly-planning.org")
        // Only as far as needed: ~15sp fits 22 chars in 200dp, so it must stay above the floor.
        assertTrue("shrunk to ${r.sp}", r.sp < 17f && r.sp > 13f)
        assertEquals(1, r.lineCount)
        assertFalse(r.hasVisualOverflow)
        assertEquals("quarterly-planning.org", r.line(0))
    }

    @Test
    fun nameTooWideAtFloorWrapsAtADelimiter() {
        val r = layout("2026-quarterly-planning-notes.org")
        assertEquals(13f, r.sp)
        assertEquals(2, r.lineCount)
        assertEquals("2026-quarterly-planning-", r.line(0))
        assertEquals("notes.org", r.line(1))
    }

    @Test
    fun extensionMovesDownWholeRatherThanSplittingAtTheDot() {
        val r = layout("quarterlyplanningnotes26.org")
        assertEquals(2, r.lineCount)
        assertEquals("quarterlyplanningnotes26", r.line(0))
        assertEquals(".org", r.line(1))
    }

    @Test
    fun nameWithoutDelimitersStillWrapsAtTheFloor() {
        val name = "abcdefghijklmnopqrstuvwxyzabcdefghij"
        val r = layout(name)
        assertEquals(13f, r.sp)
        assertEquals(2, r.lineCount)
        assertEquals(name, r.line(0) + r.line(1))
    }

    @Test
    fun veryLongNameIsCappedAtTwoLines() {
        val r = layout("a-very-long-file-name-that-keeps-going-and-going-well-past-two-lines.org")
        assertEquals(2, r.lineCount)
    }

    @Test
    fun accessibilityTextIsTheOriginalNameWithoutBreakMarks() {
        layout("2026-quarterly-planning-notes.org")
        composeRule.onNodeWithTag("title").assertTextEquals("2026-quarterly-planning-notes.org")
    }

    /**
     * The Outline bar is a fixed 56dp row holding the title and the note-count
     * line under it. Two wrapped title lines plus that count must fit inside it,
     * or the count is clipped at the bar's bottom edge.
     */
    @Test
    fun twoWrappedLinesAndTheCountLineFitTheFixedBar() {
        var lines = 0
        var countLayout: TextLayoutResult? = null
        composeRule.setContent {
            GroveTheme {
                Box(Modifier.width(411.dp)) {
                    GroveTopBar(
                        modifier = Modifier.testTag("bar"),
                        // Back arrow plus search and overflow, as on the Outline screen.
                        leading = { Box(Modifier.size(44.dp)) },
                        actions = { Box(Modifier.size(88.dp, 44.dp)) },
                        title = {
                            // Mirrors OutlineScreen's title column.
                            Column {
                                FitOrWrapTitle(
                                    "2026-quarterly-planning-meeting-notes_team-sync.org",
                                    fontFamily = PlexMono, fontWeight = FontWeight.SemiBold, color = Color.Black,
                                    onTextLayout = { lines = it.lineCount },
                                )
                                Text(
                                    "2 notes", fontFamily = PlexSans, fontSize = 11.5.sp, color = Color.Black,
                                    modifier = Modifier.testTag("count"),
                                    onTextLayout = { countLayout = it },
                                )
                            }
                        },
                    )
                }
            }
        }
        assertEquals("title should wrap", 2, lines)
        // A squeezed Column hands the count less height than its line needs,
        // which shows up as vertical overflow (the clipped "2 notes").
        assertFalse("count line is clipped", countLayout!!.didOverflowHeight)
        val bar = composeRule.onNodeWithTag("bar").getBoundsInRoot()
        val count = composeRule.onNodeWithTag("count").getBoundsInRoot()
        assertTrue("count bottom ${count.bottom - bar.top} exceeds 56dp", count.bottom - bar.top <= 56.dp)
    }
}
