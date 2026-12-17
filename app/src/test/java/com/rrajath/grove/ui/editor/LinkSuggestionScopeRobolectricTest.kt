package com.rrajath.grove.ui.editor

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
import com.rrajath.grove.settings.LinkedNotesSystem
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.support.waitUntilRealTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Link suggestions follow the linked notes folder (`org-roam`): only nodes are offered
 * (in the folder, with an `:ID:`, not `ROAM_EXCLUDE`, not a Syncthing conflict copy),
 * and the strip appears only while editing a file inside the folder. The editor is
 * driven through the app's own scope over the settings ([RobolectricScreenTestEnv]).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class LinkSuggestionScopeRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val vault = mapOf(
        "org-roam/entropy.org" to ":PROPERTIES:\n:ID: entropy-id\n:END:\n#+title: Entropy\n\nBody.\n" +
            "* Enthalpy\n:PROPERTIES:\n:ID: enthalpy-id\n:ROAM_EXCLUDE: t\n:END:\n",
        // Syncthing's copy carries the same :ID:; the node must still be offered once.
        "org-roam/entropy.sync-conflict-20261201-120000-ABC.org" to
            ":PROPERTIES:\n:ID: entropy-id\n:END:\n#+title: Entropy\n\nBody.\n",
        "org-roam/note.org" to ":PROPERTIES:\n:ID: note-id\n:END:\n#+title: Note\n\nIntro body text.\n* Heading\n",
        // At the vault root: IDs added by org-id / org-attach, not nodes.
        "projects.org" to ":PROPERTIES:\n:ID: projects-id\n:END:\n#+title: Projects\n\nPlans.\n" +
            "* Entanglement\n:PROPERTIES:\n:ID: entanglement-id\n:END:\n",
    )

    private val linkedNotes = GroveSettings(
        linkedNotesSystem = LinkedNotesSystem.ORG_ROAM,
        orgRoamFolder = "org-roam",
        linkedNotesShowSuggestions = true,
    )

    private var env: RobolectricScreenTestEnv? = null

    @After
    fun tearDown() {
        env?.close()
    }

    private fun openIntroEditor(fileName: String): EditorViewModel {
        val env = RobolectricScreenTestEnv(vaultFiles = vault).also { this.env = it }
        env.fakeSettings.set(linkedNotes)
        val vm = env.editorViewModel()
        composeRule.runOnUiThread { WindowCompat.setDecorFitsSystemWindows(composeRule.activity.window, false) }
        composeRule.setGroveContent {
            EditIntroScreen(
                fileName = fileName,
                onBack = {},
                // What GroveApp passes: LinkedNotesFeatures.suggestions is on for this scope.
                roamSuggestionsEnabled = true,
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

    private fun chipCount(title: String) = composeRule.onAllNodesWithText(title).fetchSemanticsNodes().size

    @Test
    fun `only nodes inside the folder are offered, each once`() {
        val vm = openIntroEditor("org-roam/note.org")
        composeRule.waitUntilRealTime { vm.autoLinkIndex.value != null }
        // Invariant: the index is exactly the folder's nodes; the vault-root IDs, the
        // excluded heading and the conflict copy never enter it.
        assertEquals(
            listOf("entropy-id", "note-id"),
            vm.autoLinkIndex.value!!.map { it.id }.sorted(),
        )
        assertEquals(1, vm.autoLinkIndex.value!!.count { it.id == "entropy-id" })

        type(" Ent")
        composeRule.waitUntilRealTime { chipCount("Entropy") > 0 }
        assertEquals(1, chipCount("Entropy"))
        assertEquals("a heading with an :ID: outside the folder", 0, chipCount("Entanglement"))
    }

    @Test
    fun `an excluded heading inside the folder is not offered`() {
        val vm = openIntroEditor("org-roam/note.org")
        composeRule.waitUntilRealTime { vm.autoLinkIndex.value != null }
        type(" Enthalpy")
        composeRule.waitForIdle()
        assertEquals(0, chipCount("Enthalpy"))
    }

    @Test
    fun `no suggestion strip while editing a file outside the folder`() {
        val vm = openIntroEditor("projects.org")
        type(" Ent")
        composeRule.waitForIdle()
        assertEquals(0, chipCount("Entropy"))
        assertNull(vm.autoLinkIndex.value)
    }
}
