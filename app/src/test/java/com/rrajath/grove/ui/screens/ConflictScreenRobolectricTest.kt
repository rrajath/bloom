package com.rrajath.grove.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.rrajath.grove.AppDispatchers
import com.rrajath.grove.sync.ConflictResolution
import com.rrajath.grove.sync.FileConflict
import com.rrajath.grove.sync.FileVersion
import com.rrajath.grove.sync.OrphanResolution
import com.rrajath.grove.sync.OrphanedConflictCopy
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.support.waitUntilRealTime
import com.rrajath.grove.ui.vault.ConflictViewModel
import com.rrajath.grove.ui.vault.DiffRow
import com.rrajath.grove.ui.vault.computeUnifiedDiff
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the conflict screen says about each kind of copy: only Syncthing's copies mention Syncthing. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class ConflictScreenRobolectricTest {

    @get:Rule
    val compose = createComposeRule()

    private val env = RobolectricScreenTestEnv()
    private val note = "projects.org"

    @After
    fun tearDown() = env.close()

    private fun open(sync: FakeSyncTrigger) {
        val vm = ConflictViewModel(database = env.database, sync = sync, dispatchers = AppDispatchers())
        compose.setGroveContent { ConflictScreen(note, onBack = {}, viewModel = vm) }
    }

    private fun openConflict(copy: String) {
        runBlocking { env.database.indexDao().setConflict(note, copy) }
        openTexts("mine\n", "theirs\n")
    }

    private fun openTexts(current: String, copy: String) =
        open(FakeSyncTrigger(onConflictTexts = { current to copy }))

    private fun composedLines(text: String) =
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size

    /** Few enough to be the rows in view, and the last one is still reachable. */
    private fun assertLongTextIsLazy(line: String, last: String) {
        val composed = composedLines(line)
        assertTrue("$composed lines composed", composed in 1..60)
        compose.onNodeWithTag("conflict_source_lines").performScrollToNode(hasText(last)).assertExists()
        compose.onNodeWithText(last).assertExists()
    }

    private fun waitFor(text: String) = compose.waitUntil(5_000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun assertNoSyncthing() =
        compose.onAllNodesWithText("sync", substring = true, ignoreCase = true).assertCountEquals(0)

    @Test
    fun `a conflict with the server speaks of this device and the server`() {
        openConflict("projects.bloom-conflict-20261222-101500.org")
        waitFor("Changed here and on the server")
        compose.onNodeWithText("THIS DEVICE", substring = true).assertExists()
        compose.onNodeWithText("SERVER VERSION", substring = true).assertExists()
        // When sync noticed says nothing about when the server's text was written.
        compose.onAllNodesWithText("2026-12-22", substring = true).assertCountEquals(0)
        assertNoSyncthing()
    }

    @Test
    fun `a long diff composes only the rows in view`() {
        runBlocking { env.database.indexDao().setConflict(note, "projects.bloom-conflict-20261222-101500.org") }
        openTexts("same\n", "same\n" + (1..5_000).joinToString("\n") { "added $it." })
        waitFor("added 1.")
        assertLongTextIsLazy("added", last = "added 5000.")
    }

    @Test
    fun `a long orphaned copy composes only the lines in view`() {
        val text = (1..5_000).joinToString("\n") { "kept $it." }
        open(FakeSyncTrigger(onOrphanedConflict = { OrphanedConflictCopy("projects.bloom-conflict-20261222-101500.org", text) }))
        waitFor("kept 1.")
        assertLongTextIsLazy("kept", last = "kept 5000.")
    }

    /** They would move under the finger when the diff arrives, and there is nothing to choose by yet. */
    @Test
    fun `the choices wait for the diff`() {
        val diff = mutableStateOf<ImmutableList<DiffRow>?>(null)
        compose.setGroveContent {
            Column {
                ConflictChoices("Title", "Warning", "Mine", "Theirs", null, diff.value, null) {}
            }
        }
        compose.onNodeWithText("Warning").assertExists()
        compose.onAllNodesWithText("Keep both", substring = true).assertCountEquals(0)

        diff.value = computeUnifiedDiff("mine", "theirs")
        compose.onNodeWithText("Keep both", substring = true).assertExists()
    }

    @Test
    fun `a client's copy is named after the client`() {
        openConflict("projects (SFConflict alex@example.com 2026-12-22-10-15-00).org")
        waitFor("Seafile saved a second version of this file.")
        compose.onNodeWithText("SEAFILE COPY · 2026-12-22 10:15", substring = true).assertExists()
        assertNoSyncthing()
    }

    @Test
    fun `discarding the server's version of a deleted note says that it goes there too`() {
        val chosen = mutableListOf<OrphanResolution>()
        open(
            FakeSyncTrigger(
                onOrphanedConflict = { OrphanedConflictCopy("projects.bloom-conflict-20261222-101500.org", "theirs\n") },
                onResolveOrphanedConflict = { _, choice -> chosen += choice; true },
            ),
        )
        waitFor("it also changed on the server")
        assertNoSyncthing()
        compose.onNodeWithText("Discard").performScrollTo().performClick()
        compose.onNodeWithText("Discard the server version?").assertExists()
        compose.onNodeWithText("deleted on the server too", substring = true).assertExists()
        assertEquals(emptyList<OrphanResolution>(), chosen)
        compose.onAllNodesWithText("Discard")[1].performClick()
        compose.waitUntilRealTime(5_000) { chosen.isNotEmpty() }
        assertEquals(listOf(OrphanResolution.DISCARD), chosen)
    }

    private val server = FileVersion(size = 2_516_582, modifiedAt = null)

    @Test
    fun `an attachment shows size and date of both versions, and keeping both says files`() {
        val chosen = mutableListOf<ConflictResolution>()
        open(
            FakeSyncTrigger(
                onFileConflict = { FileConflict(here = FileVersion(186_368, 1_798_015_488_000), server = server) },
                onResolveConflict = { _, choice -> chosen += choice; true },
            ),
        )
        waitFor("Changed here and on the server")
        compose.onNodeWithText("182 KB").assertExists()
        compose.onNodeWithText("Dec 23, 2026", substring = true).assertExists()
        compose.onNodeWithText("2.4 MB").assertExists()
        compose.onNodeWithText("Keep both files").performScrollTo().performClick()
        compose.waitUntilRealTime(5_000) { chosen.isNotEmpty() }
        assertEquals(listOf(ConflictResolution.KEEP_BOTH), chosen)
    }

    @Test
    fun `an attachment deleted here is restored`() {
        val chosen = mutableListOf<OrphanResolution>()
        open(
            FakeSyncTrigger(
                onFileConflict = { FileConflict(here = null, server = server) },
                onResolveOrphanedConflict = { _, choice -> chosen += choice; true },
            ),
        )
        waitFor("This file was deleted on this device")
        compose.onNodeWithText("Restore file").performScrollTo().performClick()
        compose.waitUntilRealTime(5_000) { chosen.isNotEmpty() }
        assertEquals(listOf(OrphanResolution.RESTORE), chosen)
    }
}
