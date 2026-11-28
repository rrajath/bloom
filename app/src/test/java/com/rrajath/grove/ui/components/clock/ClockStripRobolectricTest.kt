package com.rrajath.grove.ui.components.clock

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.theme.GroveTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDateTime

/** The metadata sheet's clock strip and the shared clock pieces behind it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class)
class ClockStripRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val keywords = OrgKeywords.parse("TODO | DONE")

    @Test
    fun `of is idle without a running clock, running with one, hidden with no heading`() {
        val idle = OrgParser.parse("* TODO Write\n:LOGBOOK:\nCLOCK: [2026-10-30 Fri 08:00]--[2026-10-30 Fri 09:40] =>  1:40\n:END:\n", keywords)
        assertTrue(ClockControl.of(idle, idle.headlines.first(), {}, {}, {}) is ClockControl.Idle)
        assertTrue(ClockControl.of(idle, null, {}, {}, {}) is ClockControl.Hidden)

        val running = OrgParser.parse(
            "* TODO Write\n:LOGBOOK:\nCLOCK: [2026-10-30 Fri 10:00]\n" +
                "CLOCK: [2026-10-30 Fri 08:00]--[2026-10-30 Fri 09:40] =>  1:40\n:END:\n",
            keywords,
        )
        val control = ClockControl.of(running, running.headlines.first(), {}, {}, {}, now = LocalDateTime.parse("2026-10-30T10:25"))
        control as ClockControl.Running
        assertEquals(LocalDateTime.parse("2026-10-30T10:00"), control.start)
        assertEquals(100, control.closedMinutes)
    }

    @Test
    fun `idle strip offers Clock in`() {
        var clockedIn = 0
        composeRule.setContent { GroveTheme { ClockStrip(ClockControl.Idle { clockedIn++ }) } }
        composeRule.onNodeWithText("Time tracking").assertIsDisplayed()
        composeRule.onNodeWithText("Not clocked in").assertIsDisplayed()
        composeRule.onNodeWithTag("metadata_clock_in").performClick()
        assertEquals(1, clockedIn)
    }

    @Test
    fun `running strip shows session and total, with Out and Cancel`() {
        var out = 0
        var cancel = 0
        val start = LocalDateTime.now().withNano(0).minusMinutes(25)
        composeRule.setContent {
            GroveTheme { ClockStrip(ClockControl.Running(start, closedMinutes = 75, onOut = { out++ }, onCancel = { cancel++ })) }
        }
        // 25 minutes in: the session reads 0:25:ss and the total 75 + 25 = 1:40.
        composeRule.onNodeWithText("0:25:", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("· 1:40 total", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("metadata_clock_out").performClick()
        composeRule.onNodeWithTag("metadata_clock_cancel").performClick()
        assertEquals(1, out)
        assertEquals(1, cancel)
    }

    @Test
    fun `a ticker stops when its figure leaves composition`() {
        val before = ClockTickers.active
        var shown by mutableStateOf(true)
        composeRule.setContent {
            GroveTheme {
                if (shown) ClockFigure(LocalDateTime.now(), closedMinutes = null, color = androidx.compose.ui.graphics.Color.Black)
            }
        }
        composeRule.waitForIdle()
        assertEquals(before + 1, ClockTickers.active)
        shown = false
        composeRule.waitForIdle()
        assertEquals(before, ClockTickers.active)
    }
}
