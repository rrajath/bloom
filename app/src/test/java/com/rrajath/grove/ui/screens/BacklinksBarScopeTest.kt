package com.rrajath.grove.ui.screens

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import com.rrajath.grove.attach.AttachConfig
import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.linkednotes.LinkedNotesState
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Backlinks bar shows only for nodes: a file with a file-level `:ID:` gets it
 * inside the linked notes folder, and not outside it or under `ROAM_EXCLUDE`, with
 * "Show backlinks" on in every case. Checked on the outline and the whole-file view.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class BacklinksBarScopeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun withId(id: String, heading: String, extra: String = "") =
        ":PROPERTIES:\n:ID: $id\n$extra:END:\n#+title: $heading\n\n* $heading\nA few lines.\n"

    private val env = RobolectricScreenTestEnv(
        vaultFiles = mapOf(
            "projects.org" to withId("proj-1", "Projects"),
            "org-roam/idea.org" to withId("idea-1", "Spaced repetition"),
            "org-roam/journal.org" to withId("j-1", "Journal entry", extra = ":ROAM_EXCLUDE: t\n"),
        ),
    )
    private val vm by lazy { env.documentViewModel() }

    private val scope = LinkedNotesScope(LinkedNotesState.Active("org-roam"), AttachConfig.Default)

    @After
    fun tearDown() = env.close()

    private fun outline(fileName: String) = composeRule.setGroveContent {
        OutlineScreen(
            notebookId = fileName,
            onBack = {},
            onOpenNote = {},
            onCreateNote = {},
            showBacklinks = true,
            linkedNotesScope = scope,
            viewModel = vm,
        )
    }

    private fun wholeFile(fileName: String) = composeRule.setGroveContent {
        ReadFileScreen(
            fileName = fileName,
            onBack = {},
            onEdit = {},
            onOpenNote = {},
            onOpenOutline = {},
            showBacklinks = true,
            linkedNotesScope = scope,
            viewModel = vm,
        )
    }

    /** Waits for [heading] to render, then counts Backlinks bars. */
    private fun barsOnceLoaded(heading: String): Int {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(heading, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
        return composeRule.onAllNodesWithTag("linked_refs_bar").fetchSemanticsNodes().size
    }

    @Test
    fun `outline shows the bar for a node file`() {
        outline("org-roam/idea.org")
        assertEquals(1, barsOnceLoaded("Spaced repetition"))
    }

    @Test
    fun `outline hides the bar for a file with an ID outside the folder`() {
        outline("projects.org")
        assertEquals(0, barsOnceLoaded("Projects"))
    }

    @Test
    fun `outline hides the bar for a ROAM_EXCLUDE file inside the folder`() {
        outline("org-roam/journal.org")
        assertEquals(0, barsOnceLoaded("Journal entry"))
    }

    @Test
    fun `whole-file view shows the bar for a node file`() {
        wholeFile("org-roam/idea.org")
        assertEquals(1, barsOnceLoaded("Spaced repetition"))
    }

    @Test
    fun `whole-file view hides the bar for a file with an ID outside the folder`() {
        wholeFile("projects.org")
        assertEquals(0, barsOnceLoaded("Projects"))
    }
}
