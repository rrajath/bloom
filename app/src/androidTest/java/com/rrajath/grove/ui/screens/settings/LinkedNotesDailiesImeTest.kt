package com.rrajath.grove.ui.screens.settings

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rrajath.grove.attach.AttachConfig
import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.LinkedNotesSystem
import com.rrajath.grove.ui.support.setGroveContent
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device-only: after a confirmed folder change the cleared Dailies field takes focus, so the
 * real keyboard opens. The settings page keeps its scroll viewport under the keyboard
 * (imePadding sits inside the scrolled content), so a JVM test can't see whether the field
 * ends up behind the keyboard. Runs edge-to-edge with adjustResize, like MainActivity.
 */
@RunWith(AndroidJUnit4::class)
class LinkedNotesDailiesImeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    // Enough subfolders that the opened list reaches its full height, like a real vault.
    private val directories = listOf(
        "journal", "journal/2024", "journal/2025", "journal/daily", "journal/weekly", "journal/work",
        "org-roam", "org-roam/daily",
    )

    @Before
    fun edgeToEdge() {
        composeRule.runOnUiThread {
            composeRule.activity.enableEdgeToEdge()
            @Suppress("DEPRECATION")
            composeRule.activity.window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }

    private fun imeTopPx(): Int? {
        val view = composeRule.activity.window.decorView
        val insets = ViewCompat.getRootWindowInsets(view) ?: return null
        if (!insets.isVisible(WindowInsetsCompat.Type.ime())) return null
        return view.height - insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
    }

    @Test
    fun confirmedFolderChangeKeepsTheDailiesFieldAboveTheKeyboard() {
        var settings by mutableStateOf(
            GroveSettings(
                linkedNotesSystem = LinkedNotesSystem.ORG_ROAM,
                orgRoamFolder = "org-roam",
                orgRoamDailiesDirectory = "daily",
            ),
        )
        var pendingFolder: String? = null
        composeRule.setGroveContent {
            SettingsLinkedNotesScreen(
                settings = settings,
                state = LinkedNotesScope.of(settings, folderExists = { true }, attach = AttachConfig.Default).state,
                directories = directories,
                onBack = {},
                onSetSystem = {},
                onSetFolder = { settings = settings.copy(orgRoamFolder = it) },
                // In the app the settings write (DataStore) lands after the click; held here
                // and released once the keyboard is up, like on a device.
                onChangeFolder = { pendingFolder = it },
                onSetShowBacklinks = {},
                onSetShowSuggestions = {},
                onSetOpenWholeFile = {},
                onSetDailiesDirectory = { settings = settings.copy(orgRoamDailiesDirectory = it) },
            )
        }

        val inFolderField = { text: String -> hasText(text) and hasAnyAncestor(hasTestTag("linked_notes_folder")) }
        composeRule.onNode(inFolderField("▾")).performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNode(
            inFolderField("journal") and hasClickAction() and SemanticsMatcher.keyNotDefined(SemanticsActions.SetText),
        ).performClick()
        composeRule.onNodeWithText("Change folder").performClick()

        // The keyboard opens for the focused Dailies field.
        composeRule.waitUntil(timeoutMillis = 5_000) { imeTopPx() != null }
        val newFolder = checkNotNull(pendingFolder) { "Change folder never reached onChangeFolder" }
        composeRule.runOnUiThread {
            settings = settings.copy(orgRoamFolder = newFolder, orgRoamDailiesDirectory = null)
        }
        // Give the page time to settle after the keyboard animation, then the error text
        // under the field (its lowest part) must sit above the keyboard.
        val error = "The Dailies location was cleared. Pick one inside journal."
        val settled = runCatching {
            composeRule.waitUntil(timeoutMillis = 3_000) {
                val top = imeTopPx() ?: return@waitUntil false
                val bottom = composeRule.onNodeWithText(error).fetchSemanticsNode().boundsInWindow.bottom
                bottom <= top
            }
        }.isSuccess
        val top = imeTopPx()
        val bottom = composeRule.onNodeWithText(error).fetchSemanticsNode().boundsInWindow.bottom
        assertTrue("Dailies field (error text bottom $bottom px) is hidden behind the keyboard (top $top px)", settled)
        composeRule.onNodeWithTag("linked_notes_dailies_location").assertExists()
    }
}
