package com.rrajath.grove.ui.editor

import com.rrajath.grove.settings.LinkedNotesSystem
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performTextInput
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.support.waitUntilRealTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Roam link suggestions in the intro editor (Edit mode on a file's heading-less
 * content). Typing a word that matches a note's title must offer that note as a
 * chip, as the heading and whole-file editors do. The intro editor used to show
 * the suggestion slot but never ran the link suggester.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class IntroEditorLinkSuggestionsRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val vault = mapOf(
        "entropy.org" to ":PROPERTIES:\n:ID: entropy-id\n:END:\n#+title: Entropy\n\nBody.\n",
        "note.org" to ":PROPERTIES:\n:ID: note-id\n:END:\n#+title: Note\n\nIntro body text.\n* Heading\n",
    )

    private val roamOn = GroveSettings(linkedNotesSystem = LinkedNotesSystem.ORG_ROAM, orgRoamFolder = "", linkedNotesShowSuggestions = true)

    private var env: RobolectricScreenTestEnv? = null

    @After
    fun tearDown() {
        env?.close()
    }

    private fun openIntroEditor(roamSuggestionsEnabled: Boolean, settings: GroveSettings): EditorViewModel {
        val env = RobolectricScreenTestEnv(vaultFiles = vault).also { this.env = it }
        env.fakeSettings.set(settings)
        val vm = env.editorViewModel()
        composeRule.runOnUiThread { WindowCompat.setDecorFitsSystemWindows(composeRule.activity.window, false) }
        composeRule.setGroveContent {
            EditIntroScreen(
                fileName = "note.org",
                onBack = {},
                roamSuggestionsEnabled = roamSuggestionsEnabled,
                viewModel = vm,
            )
        }
        composeRule.waitUntilRealTime { vm.state.value.let { !it.loading && it.buffer.isNotEmpty() } }
        showKeyboard()
        composeRule.waitForIdle()
        return vm
    }

    /** Robolectric has no IME; report one through the window insets, as a real keyboard does. */
    private fun showKeyboard() {
        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 900))
                .setVisible(WindowInsetsCompat.Type.ime(), true)
                .build()
            ViewCompat.dispatchApplyWindowInsets(composeRule.activity.window.decorView, insets)
        }
    }

    private fun type(text: String) {
        composeRule.onNode(hasSetTextAction()).performTextInput(text)
        composeRule.waitForIdle()
    }

    private fun entropyChipCount() = composeRule.onAllNodesWithText("Entropy").fetchSemanticsNodes().size

    @Test
    fun typingANoteTitleOffersItAsALink() {
        openIntroEditor(roamSuggestionsEnabled = true, settings = roamOn)
        type("Ent")
        composeRule.waitUntilRealTime { entropyChipCount() > 0 }
        assertEquals(1, entropyChipCount())
    }

    @Test
    fun noLinkChipsWhenRoamSuggestionsAreOff() {
        val vm = openIntroEditor(roamSuggestionsEnabled = false, settings = GroveSettings())
        type("Ent")
        assertEquals(0, entropyChipCount())
        assertEquals(null, vm.autoLinkIndex.value)
    }
}
