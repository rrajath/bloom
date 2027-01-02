package com.rrajath.grove.ui.screens

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.testing.OrgFixtures
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.support.waitUntilRealTime
import com.rrajath.grove.ui.vault.NoteRef
import com.rrajath.grove.vault.RemoteVaultStore
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class OutlineScreenRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var env: RobolectricScreenTestEnv
    private val vm by lazy { env.documentViewModel() }

    @Before
    fun setUp() {
        env = RobolectricScreenTestEnv()
    }

    @After
    fun tearDown() {
        env.close()
    }

    private fun content(
        notebookId: String = "projects.org",
        onOpenNote: (NoteRef) -> Unit = {},
        onCreateNote: (NoteRef) -> Unit = {},
        narrowLineIndex: Int? = null,
        onNarrow: (Int) -> Unit = {},
        onViewFile: (String) -> Unit = {},
        onResolveConflict: () -> Unit = {},
        wholeFileLineLimit: Int = com.rrajath.grove.ui.vault.WHOLE_FILE_LINE_LIMIT,
    ) {
        composeRule.setGroveContent {
            OutlineScreen(
                notebookId = notebookId,
                onBack = {},
                onOpenNote = onOpenNote,
                onCreateNote = onCreateNote,
                narrowLineIndex = narrowLineIndex,
                onNarrow = onNarrow,
                onViewFile = onViewFile,
                wholeFileLineLimit = wholeFileLineLimit,
                onResolveConflict = onResolveConflict,
                viewModel = vm,
            )
        }
    }

    @Test
    fun rendersTopLevelHeadings() {
        content()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Ship v2 release", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Backlog", substring = true).assertIsDisplayed()
    }

    /** The banner follows the index: there with the conflict, gone once it is resolved. */
    @Test
    fun aConflictInAServerVaultIsMarkedAboveTheOutline() {
        env.vaultFlow.value = Vault(RemoteVaultStore("v", env.store) {})
        val dao = env.database.indexDao()
        runBlocking { dao.setConflict("projects.org", "projects (conflicted copy 2026-12-20 101500).org") }
        var opened = 0
        content(onResolveConflict = { opened++ })
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("outline_conflict_banner").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Nextcloud saved a second version of this file.").assertIsDisplayed()
        composeRule.onNodeWithTag("outline_conflict_resolve").performClick()
        assertEquals(1, opened)

        runBlocking { dao.setConflict("projects.org", null) }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("outline_conflict_banner").fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun aLocalFolderVaultShowsNoConflictBanner() {
        runBlocking {
            env.database.indexDao().setConflict("projects.org", "projects.sync-conflict-20261220-101500-ABCDEFG.org")
        }
        content()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("outline_toggle").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithTag("outline_conflict_banner").assertCountEquals(0)
    }

    @Test
    fun expandingASubtreeRevealsItsChildren() {
        content()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("outline_toggle").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(
            0,
            composeRule.onAllNodesWithText("Cut the changelog", substring = true)
                .fetchSemanticsNodes().size,
        )

        composeRule.onAllNodesWithTag("outline_toggle")[0].performClick()

        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("Cut the changelog", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun scrollingReachesAFarHeadingInALargeOutline() {
        content(notebookId = "large-subtree.org")
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("outline_toggle").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithTag("outline_toggle")[0].performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("Section 01", substring = true).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("outline_list")
            .performScrollToNode(hasText("Section 72", substring = true))
        composeRule.onNodeWithText("Section 72", substring = true).assertIsDisplayed()
    }

    @Test
    fun bareActiveTimestampRendersAsAnEventChip() {
        runBlocking {
            env.store.write(
                "events.org",
                """
                #+TITLE: Events

                * Team offsite
                  <2099-01-15 Fri>
                  Annual planning session.
                """.trimIndent() + "\n",
            )
        }
        content(notebookId = "events.org")

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Jan 15, 2099", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Jan 15, 2099", substring = true).assertIsDisplayed()
    }

    @Test
    fun fabIsHiddenUntilTheFileLoads() {
        // A tap during Loading used to be silently dropped (mutate() needs a Loaded
        // state), so the FAB must not be offered until the document is there.
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        env.store.readGate = gate
        content()
        composeRule.waitForIdle()
        assertTrue(vm.state.value is com.rrajath.grove.ui.vault.DocumentUiState.Loading)
        composeRule.onAllNodesWithTag("outline_fab").assertCountEquals(0)

        gate.complete(Unit)
        composeRule.waitUntilRealTime(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("outline_fab").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(vm.state.value is com.rrajath.grove.ui.vault.DocumentUiState.Loaded)
    }

    @Test
    fun tappingTheFabCreatesANote() {
        var created: NoteRef? = null
        content(onCreateNote = { created = it })
        // The FAB shows while the document is still Loading, but a tap is dropped until
        // it's Loaded (mutate() needs a Loaded state). Wait for real content, on the wall
        // clock since loading runs on Dispatchers.IO, so a slow run can't tap too early.
        composeRule.waitUntilRealTime(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Backlog", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithTag("outline_fab")[0].performClick()

        composeRule.waitUntilRealTime(timeoutMillis = 5_000) { created != null }
        assertEquals("projects.org", created?.fileName)
    }

    @Test
    fun swipeNarrowNarrowsToThatHeading() {
        var narrowedTo: Int? = null
        content(onNarrow = { narrowedTo = it })
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Backlog", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Backlog", substring = true).performTouchInput { swipeLeft() }
        composeRule.onNodeWithText("Narrow").performClick()

        composeRule.waitUntilRealTime(timeoutMillis = 3_000) { narrowedTo != null }
        val backlog = OrgParser.parse(OrgFixtures.PROJECTS).headlines.first { it.title.startsWith("Backlog") }
        assertEquals(backlog.lineIndex, narrowedTo)
    }

    @Test
    fun narrowedRootRowHasNoNarrowAction() {
        val backlog = OrgParser.parse(OrgFixtures.PROJECTS).headlines.first { it.title.startsWith("Backlog") }
        content(narrowLineIndex = backlog.lineIndex)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Backlog", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithText("Backlog", substring = true)[0].performTouchInput { swipeLeft() }
        composeRule.onNodeWithText("Above").assertIsDisplayed()
        composeRule.onNodeWithText("Narrow").assertDoesNotExist()
    }

    private fun doubleTapBelowLastRow() {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("outline_toggle").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("outline_list").performTouchInput {
            doubleClick(Offset(centerX, bottom - 20f))
        }
        composeRule.waitForIdle()
    }

    @Test
    fun doubleTapBelowLastRowOpensFileView() {
        var opened: String? = null
        content(onViewFile = { opened = it })
        doubleTapBelowLastRow()
        assertEquals("projects.org", opened)
    }

    @Test
    fun doubleTapBelowLastRowOnTooLargeFileToastsInstead() {
        var opened: String? = null
        content(onViewFile = { opened = it }, wholeFileLineLimit = 1)
        doubleTapBelowLastRow()
        assertEquals(null, opened)
        composeRule.onNodeWithText("Too large to open whole", substring = true).assertIsDisplayed()
    }

    @Test
    fun doubleTapOnARowDoesNotOpenFileView() {
        var opened: String? = null
        content(onViewFile = { opened = it })
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Ship v2 release", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Ship v2 release", substring = true).performTouchInput { doubleClick() }
        composeRule.waitForIdle()
        assertEquals(null, opened)
    }
}
