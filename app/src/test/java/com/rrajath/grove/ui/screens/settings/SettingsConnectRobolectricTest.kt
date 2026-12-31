package com.rrajath.grove.ui.screens.settings

import android.content.Intent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.newbadge.LocalNewBadges
import com.rrajath.grove.ui.newbadge.NewBadgeState
import com.rrajath.grove.ui.newbadge.NewBadges
import com.rrajath.grove.ui.screens.SettingsScreen
import com.rrajath.grove.ui.theme.GroveTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Settings hub's CONNECT section and ABOUT § Website row: each control opens the exact
 * web address it promises, and leaving the hub retires both NEW dots (the links leave the
 * app, so the hub is the only place the user can "reach" them).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h4000dp")
class SettingsConnectRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var showHub by mutableStateOf(true)
    private val seen = mutableListOf<String>()

    private fun setUp(badges: NewBadgeState = NewBadgeState.EMPTY) {
        composeRule.setContent {
            GroveTheme {
                CompositionLocalProvider(LocalNewBadges provides NewBadges(badges) { seen += it }) {
                    if (showHub) {
                        SettingsScreen(
                            onBack = {}, onOpenAppearance = {}, onOpenNotebooks = {}, onOpenCaptureTemplates = {},
                            onOpenSync = {}, onOpenNotes = {}, onOpenAgenda = {}, onOpenClocking = {}, onOpenWidget = {},
                            onOpenReminders = {}, onOpenLinkedNotes = {}, onOpenAttachments = {}, onOpenSharing = {}, onOpenBackup = {},
                            onOpenBugReport = {}, onOpenTips = {}, onOpenWhatsNew = {}, onOpenDeveloper = {},
                        )
                    }
                }
            }
        }
    }

    private fun lastOpenedUrl(): String? {
        val intent = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity ?: return null
        assertEquals(Intent.ACTION_VIEW, intent.action)
        return intent.dataString
    }

    @Test
    fun eachLinkOpensItsAddress() {
        setUp()
        val cases = listOf(
            composeRule.onNodeWithTag("settings_connect_star") to "https://github.com/rrajath/bloom",
            composeRule.onNodeWithContentDescription("Follow rrajath on GitHub") to "https://github.com/rrajath",
            composeRule.onNodeWithContentDescription("Follow @rrajath@social.lol on Mastodon") to "https://social.lol/@rrajath",
            composeRule.onNodeWithTag("settings_website_row") to "https://bloom.rrajath.com",
            composeRule.onNodeWithTag("setting:about.privacyPolicy") to "https://bloom.rrajath.com/privacy-policy",
        )
        cases.forEach { (node, url) ->
            node.performScrollTo().performClick()
            assertEquals(url, lastOpenedUrl())
        }
    }

    @Test
    fun tappingTheFollowRowOutsideItsButtonsOpensNothing() {
        setUp()
        composeRule.onNodeWithText("Follow me").performScrollTo().performClick()
        assertEquals(null, lastOpenedUrl())
    }

    @Test
    fun leavingTheHubRetiresTheConnectAndWebsiteDots() {
        // An update from 1.18.0 (versionCode 11800): every feature shipped after it is NEW.
        setUp(NewBadgeState.from(GroveSettings(newBadgeBaseline = 11800)))
        composeRule.onNodeWithText("Website").performScrollTo()
        assertTrue(seen.isEmpty())

        showHub = false
        composeRule.waitForIdle()

        assertTrue("settings-connect" in seen)
        assertTrue("settings-about-website" in seen)
    }
}
