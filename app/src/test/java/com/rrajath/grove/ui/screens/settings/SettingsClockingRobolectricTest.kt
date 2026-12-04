package com.rrajath.grove.ui.screens.settings

import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithText
import com.rrajath.grove.settings.ClockCardPlacement
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.newbadge.LocalNewBadges
import com.rrajath.grove.ui.newbadge.NewAnchors
import com.rrajath.grove.ui.newbadge.NewBadgeState
import com.rrajath.grove.ui.newbadge.NewBadges
import com.rrajath.grove.ui.theme.GroveTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Settings › Clocking: its NEW dot trail and its own toggle. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h2000dp")
class SettingsClockingRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    /** An install updated from the release before clocking shipped. */
    private val updated = GroveSettings(newBadgeBaseline = 11700)

    @Test
    fun `the hub row is badged and leaving the page retires the clocking feature`() {
        val state = NewBadgeState.from(updated)
        assertTrue(state.isNew(NewAnchors.SETTINGS_CLOCKING))
        assertTrue(state.isNew(NewAnchors.DRAWER_SETTINGS))

        val seen = mutableListOf<String>()
        var showPage by mutableStateOf(true)
        composeRule.setContent {
            CompositionLocalProvider(LocalNewBadges provides NewBadges(state) { seen += it }) {
                GroveTheme {
                    if (showPage) SettingsClockingScreen(updated, {}, {}, {}, {}, {}, {}, {})
                }
            }
        }
        composeRule.waitForIdle()
        showPage = false
        composeRule.waitForIdle()
        assertEquals(listOf("org-clocking"), seen)
    }

    @Test
    fun `the card placement dropdown writes through its setter`() {
        val writes = mutableListOf<ClockCardPlacement>()
        composeRule.setContent {
            GroveTheme {
                SettingsClockingScreen(GroveSettings(), {}, {}, {}, {}, {}, {}, onSetClockCardPlacement = { writes += it })
            }
        }
        composeRule.onNodeWithTag("settings_clock_card_placement").performScrollTo().performClick()
        composeRule.onNodeWithText("Sidebar").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(ClockCardPlacement.SIDEBAR), writes)
    }
}
