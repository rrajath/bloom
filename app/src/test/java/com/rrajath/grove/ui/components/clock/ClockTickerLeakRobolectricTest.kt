package com.rrajath.grove.ui.components.clock

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.NavHostController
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

/**
 * The M7 perf gate's leak check: the live clocks Read, Outline and Agenda add
 * (`ReadClockChip`, `LiveClockPill`) run a ticker only while on screen and
 * started. `ClockTickers.active` counts live tickers in debug builds.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class)
class ClockTickerLeakRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val start = LocalDateTime.now().withNano(0).minusMinutes(25)

    @Test
    fun `navigating away from a screen with live clocks stops every ticker`() {
        val before = ClockTickers.active
        lateinit var nav: NavHostController
        composeRule.setContent {
            GroveTheme {
                nav = rememberNavController()
                NavHost(nav, startDestination = "clocked") {
                    composable("clocked") {
                        ReadClockChip(runningStart = start, closedMinutes = 75, loggedMinutes = 0, onClockIn = {}, onClockOut = {}, onCancel = {})
                        LiveClockPill(start)
                    }
                    composable("other") { Text("Other") }
                }
            }
        }
        composeRule.waitForIdle()
        assertEquals(before + 2, ClockTickers.active)

        composeRule.runOnUiThread { nav.navigate("other") }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Other").assertIsDisplayed()
        assertEquals(before, ClockTickers.active)
    }

    @Test
    fun `backgrounding stops the tickers and returning restarts them`() {
        val before = ClockTickers.active
        val owner = FakeLifecycleOwner()
        composeRule.runOnUiThread { owner.registry.currentState = Lifecycle.State.RESUMED }
        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                GroveTheme {
                    ReadClockChip(runningStart = start, closedMinutes = 0, loggedMinutes = 0, onClockIn = {}, onClockOut = {}, onCancel = {})
                    LiveClockPill(start)
                }
            }
        }
        composeRule.waitForIdle()
        assertEquals(before + 2, ClockTickers.active)

        composeRule.runOnUiThread { owner.registry.currentState = Lifecycle.State.CREATED }
        composeRule.waitForIdle()
        assertEquals(before, ClockTickers.active)

        composeRule.runOnUiThread { owner.registry.currentState = Lifecycle.State.RESUMED }
        composeRule.waitForIdle()
        assertEquals(before + 2, ClockTickers.active)
    }

    @Test
    fun `an idle chip runs no ticker`() {
        val before = ClockTickers.active
        composeRule.setContent {
            GroveTheme { ReadClockChip(runningStart = null, closedMinutes = 0, loggedMinutes = 80, onClockIn = {}, onClockOut = {}, onCancel = {}) }
        }
        composeRule.waitForIdle()
        assertEquals(before, ClockTickers.active)
    }

    @Test
    fun `the chip reads session and total running, and a tap clocks out`() {
        var ins = 0
        var outs = 0
        composeRule.setContent {
            GroveTheme {
                ReadClockChip(
                    runningStart = start, closedMinutes = 75, loggedMinutes = 0,
                    onClockIn = { ins++ }, onClockOut = { outs++ }, onCancel = {},
                )
            }
        }
        // 25 minutes in: the session reads 0:25:ss and the total 75 + 25 = 1:40.
        composeRule.onNodeWithText("0:25:", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("· 1:40 total").assertIsDisplayed()
        composeRule.onNodeWithTag("read_clock_chip").performClick()
        assertEquals(0, ins)
        assertEquals(1, outs)
    }

    @Test
    fun `an idle chip clocks in on tap and ignores a long-press`() {
        var ins = 0
        composeRule.setContent {
            GroveTheme {
                ReadClockChip(
                    runningStart = null, closedMinutes = 0, loggedMinutes = 80,
                    onClockIn = { ins++ }, onClockOut = {}, onCancel = {},
                )
            }
        }
        composeRule.onNodeWithTag("read_clock_chip").performClick()
        assertEquals(1, ins)
        composeRule.onNodeWithTag("read_clock_chip").performTouchInput { longClick() }
        composeRule.onNodeWithTag("clock_cancel_dialog").assertDoesNotExist()
        assertEquals(1, ins)
    }

    @Test
    fun `a long-press inside Read mode's SelectionContainer opens the dialog without crashing`() {
        var cancels = 0
        composeRule.setContent {
            GroveTheme {
                SelectionContainer {
                    Column {
                        Text("Body text the reader can select")
                        ReadClockChip(
                            runningStart = start, closedMinutes = 0, loggedMinutes = 0,
                            onClockIn = {}, onClockOut = {}, onCancel = { cancels++ },
                        )
                    }
                }
            }
        }
        composeRule.onNodeWithTag("read_clock_chip").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Cancel this clock?").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel it").performClick()
        assertEquals(1, cancels)
    }

    @Test
    fun `a long-press on a running chip asks first, and Leave it on keeps the clock`() {
        var cancels = 0
        composeRule.setContent {
            GroveTheme {
                ReadClockChip(
                    runningStart = start, closedMinutes = 0, loggedMinutes = 0,
                    onClockIn = {}, onClockOut = {}, onCancel = { cancels++ },
                )
            }
        }
        composeRule.onNodeWithTag("read_clock_chip").performTouchInput { longClick() }
        composeRule.onNodeWithText("Cancel this clock?").assertIsDisplayed()
        composeRule.onNodeWithText("Leave it on").performClick()
        composeRule.onNodeWithTag("clock_cancel_dialog").assertDoesNotExist()
        assertEquals(0, cancels)

        composeRule.onNodeWithTag("read_clock_chip").performTouchInput { longClick() }
        composeRule.onNodeWithText("Cancel it").performClick()
        assertEquals(1, cancels)
        composeRule.onNodeWithTag("clock_cancel_dialog").assertDoesNotExist()
    }

    @Test
    fun `a running chip with no logged time shows the session alone`() {
        composeRule.setContent {
            GroveTheme { ReadClockChip(runningStart = start, closedMinutes = 0, loggedMinutes = 0, onClockIn = {}, onClockOut = {}, onCancel = {}) }
        }
        composeRule.onNodeWithText("0:25:", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("total", substring = true).assertDoesNotExist()
    }

    @Test
    fun `an idle chip shows the logged total`() {
        composeRule.setContent {
            GroveTheme { ReadClockChip(runningStart = null, closedMinutes = 0, loggedMinutes = 80, onClockIn = {}, onClockOut = {}, onCancel = {}) }
        }
        composeRule.onNodeWithText("1:20 logged").assertIsDisplayed()
    }

    @Test
    fun `an idle chip with nothing logged offers Clock in`() {
        composeRule.setContent {
            GroveTheme { ReadClockChip(runningStart = null, closedMinutes = 0, loggedMinutes = 0, onClockIn = {}, onClockOut = {}, onCancel = {}) }
        }
        composeRule.onNodeWithText("Clock in").assertIsDisplayed()
    }

    private class FakeLifecycleOwner : LifecycleOwner {
        val registry: LifecycleRegistry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = registry
    }
}
