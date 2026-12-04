package com.rrajath.grove.ui.components.clock

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.rrajath.grove.clock.ClockId
import com.rrajath.grove.clock.RunningClock
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.theme.GroveTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDateTime

/** The sidebar card, the Notebooks banner and the notebook row's live pill. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class)
class LiveClockRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val start = LocalDateTime.of(2026, 6, 15, 10, 0, 0)
    private val now = LocalDateTime.of(2026, 6, 15, 10, 5, 23)
    private val live = LiveClock(RunningClock(ClockId("work/tasks.org", start), 3, "Write *the* report", "TODO"), 100)

    private var opened = 0
    private var out = 0
    private var canceled = 0

    private fun setClockContent(content: @Composable () -> Unit) {
        composeRule.setContent {
            CompositionLocalProvider(LocalClockNow provides now) {
                GroveTheme(content = content)
            }
        }
    }

    @Test
    fun `sidebar card shows the heading and file, and each control calls back`() {
        setClockContent {
            SidebarClockCard(live, onOpen = { opened++ }, onClockOut = { out++ }, onCancel = { canceled++ })
        }
        composeRule.onNodeWithText("CLOCKED IN").assertIsDisplayed()
        // Inline markup is stripped; the file shows by its last path segment.
        composeRule.onNodeWithText("Write the report").assertIsDisplayed()
        composeRule.onNodeWithText("tasks.org · since", substring = true).assertIsDisplayed()

        composeRule.onNodeWithTag("drawer_clock_out").performClick()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.onNodeWithText("Write the report").performClick()
        assertEquals(Triple(1, 1, 1), Triple(out, canceled, opened))
    }

    @Test
    fun `sidebar card's Clock out and Cancel are labeled and equally wide`() {
        setClockContent {
            Box(Modifier.width(280.dp)) { SidebarClockCard(live, onOpen = {}, onClockOut = {}, onCancel = {}) }
        }
        val outBounds = composeRule.onNodeWithTag("drawer_clock_out").getUnclippedBoundsInRoot()
        val cancelBounds = composeRule.onNodeWithTag("drawer_clock_cancel").getUnclippedBoundsInRoot()
        assertEquals(outBounds.right - outBounds.left, cancelBounds.right - cancelBounds.left)
        assertEquals(outBounds.bottom - outBounds.top, cancelBounds.bottom - cancelBounds.top)
        composeRule.onNodeWithText("Clock out").assertIsDisplayed()
    }

    @Test
    fun `banner shows the session and total, and each control calls back`() {
        setClockContent {
            NotebooksClockBanner(live, onOpen = { opened++ }, onClockOut = { out++ }, onCancel = { canceled++ })
        }
        // 5 minutes in, on top of 1:40 closed.
        composeRule.onNodeWithText("· 1:45", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("tasks.org · started", substring = true).assertIsDisplayed()

        composeRule.onNodeWithText("Clock out").performClick()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.onNodeWithText("Open").performClick()
        composeRule.onNodeWithText("Write the report").performClick()
        assertEquals(Triple(1, 1, 2), Triple(out, canceled, opened))
    }

    @Test
    fun `pill shows the short session`() {
        setClockContent { LiveClockPill(start) }
        composeRule.onNodeWithContentDescription("Clock running").assertIsDisplayed()
        composeRule.onNodeWithText("05:23").assertIsDisplayed()
    }

    @Test
    fun `shortElapsed is mm_ss under an hour and h_mm_ss past it`() {
        assertEquals("00:00", shortElapsed(-4))
        assertEquals("04:07", shortElapsed(247))
        assertEquals("59:59", shortElapsed(3599))
        assertEquals("1:00:00", shortElapsed(3600))
        assertEquals("12:03:09", shortElapsed(12 * 3600 + 189))
    }
}
