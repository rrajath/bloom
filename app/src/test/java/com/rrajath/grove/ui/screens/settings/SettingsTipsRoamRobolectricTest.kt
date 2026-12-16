package com.rrajath.grove.ui.screens.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import com.rrajath.grove.BuildConfig
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.newbadge.LocalNewBadges
import com.rrajath.grove.ui.newbadge.NewAnchors
import com.rrajath.grove.ui.newbadge.NewBadgeState
import com.rrajath.grove.ui.newbadge.NewBadges
import com.rrajath.grove.ui.theme.GroveTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Tips & Tricks › Roam (RR-323): an update from 1.19.0 shows the section with
 * both entries, badges the path to it, and leaving the screen retires the dot.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h4000dp")
class SettingsTipsRoamRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var showTips by mutableStateOf(true)
    private val seen = mutableListOf<String>()

    @Test
    fun roamSectionShowsBothTipsAndLeavingRetiresItsDot() {
        // Roam surfaces only exist where ROAM_FEATURES is on (debug and perf builds).
        assumeTrue(BuildConfig.ROAM_FEATURES)
        // An update from 1.19.0 (versionCode 11900): only features shipped after it are NEW.
        val badges = NewBadgeState.from(GroveSettings(newBadgeBaseline = 11900))
        assertTrue(badges.isNew(NewAnchors.SETTINGS_TIPS))
        assertTrue(badges.isNew(NewAnchors.tipsGroup("roam")))
        assertTrue(badges.isNew(NewAnchors.tipsItem("roam", "node-from-selection")))

        composeRule.setContent {
            GroveTheme {
                CompositionLocalProvider(LocalNewBadges provides NewBadges(badges) { seen += it }) {
                    if (showTips) SettingsTipsScreen(onBack = {})
                }
            }
        }
        composeRule.onNodeWithText("ROAM").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Create a roam node from selected text").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Jump to any day in Dailies").performScrollTo().assertIsDisplayed()
        assertTrue(seen.isEmpty())

        showTips = false
        composeRule.waitForIdle()

        assertEquals(listOf("roam-node-from-selection-tip"), seen.distinct())
    }

    @Test
    fun sectionDotSitsBesideTheLabelNotAtTheRowEnd() {
        assumeTrue(BuildConfig.ROAM_FEATURES)
        val badges = NewBadgeState.from(GroveSettings(newBadgeBaseline = 11900))
        composeRule.setContent {
            GroveTheme {
                CompositionLocalProvider(LocalNewBadges provides NewBadges(badges) {}) {
                    SettingsTipsScreen(onBack = {})
                }
            }
        }
        val label = composeRule.onNodeWithText("ROAM").performScrollTo().getBoundsInRoot()
        val dot = composeRule.onNodeWithTag("tipsGroupDot-roam").assertIsDisplayed().getBoundsInRoot()
        val gap = dot.left - label.right
        // SectionLabel puts an 8dp gap between the label and its trailing badge.
        assertTrue("dot is ${gap} from the label, expected ~8dp", gap >= 0.dp && gap <= 12.dp)
    }
}
