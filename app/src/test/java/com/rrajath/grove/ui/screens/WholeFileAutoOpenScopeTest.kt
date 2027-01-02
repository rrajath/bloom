package com.rrajath.grove.ui.screens

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import com.rrajath.grove.attach.AttachConfig
import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.linkednotes.LinkedNotesState
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.support.waitUntilRealTime
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * "Open small files as one note" applies only to nodes: a small file with a file-level
 * `:ID:` opens whole when it's inside the linked notes folder, and in the outline when
 * it isn't (org-id and org-attach add IDs to ordinary files too).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class WholeFileAutoOpenScopeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun small(id: String, heading: String) =
        ":PROPERTIES:\n:ID: $id\n:END:\n#+title: $heading\n\n* $heading\nA few lines.\n"

    private val env = RobolectricScreenTestEnv(
        vaultFiles = mapOf(
            "shopping.org" to small("shop-1", "Groceries"),
            "org-roam/idea.org" to small("idea-1", "Spaced repetition"),
            "org-roam/journal.org" to ":PROPERTIES:\n:ID: j-1\n:ROAM_EXCLUDE: t\n:END:\n* Journal entry\n",
        ),
    )
    private val vm by lazy { env.documentViewModel() }

    private val scope = LinkedNotesScope(LinkedNotesState.Active("org-roam"), AttachConfig.Default)

    @After
    fun tearDown() = env.close()

    private fun open(fileName: String): MutableList<String> {
        val opened = mutableListOf<String>()
        composeRule.setGroveContent {
            OutlineScreen(
                notebookId = fileName,
                onBack = {},
                onOpenNote = {},
                onCreateNote = {},
                autoOpenWholeFile = true,
                linkedNotesScope = scope,
                onAutoOpenWholeFile = { opened += it },
                viewModel = vm,
            )
        }
        return opened
    }

    private fun awaitOutline(text: String) {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `a small file with an ID outside the folder opens in the outline`() {
        val opened = open("shopping.org")
        awaitOutline("Groceries")
        composeRule.waitForIdle()
        assertEquals(emptyList<String>(), opened)
    }

    @Test
    fun `a small node file inside the folder opens whole`() {
        // Holds the read until the screen has settled, so the load always finishes late.
        val gate = CompletableDeferred<Unit>()
        env.store.readGate = gate
        val opened = open("org-roam/idea.org")
        composeRule.waitForIdle()
        assertEquals(emptyList<String>(), opened)
        gate.complete(Unit)
        composeRule.waitUntilRealTime { opened.isNotEmpty() }
        assertEquals(listOf("org-roam/idea.org"), opened)
    }

    @Test
    fun `a ROAM_EXCLUDE file inside the folder opens in the outline`() {
        val opened = open("org-roam/journal.org")
        awaitOutline("Journal entry")
        composeRule.waitForIdle()
        assertEquals(emptyList<String>(), opened)
    }
}
