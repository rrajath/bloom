package com.rrajath.grove.ui.screens

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.rrajath.grove.sync.OrphanResolution
import com.rrajath.grove.sync.OrphanedConflictCopy
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.vault.ConflictViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
        val vm = ConflictViewModel(database = env.database, sync = sync)
        compose.setGroveContent { ConflictScreen(note, onBack = {}, viewModel = vm) }
    }

    private fun openConflict(copy: String) {
        runBlocking { env.database.indexDao().setConflict(note, copy) }
        open(FakeSyncTrigger(onConflictTexts = { "mine\n" to "theirs\n" }))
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
        compose.waitUntil(5_000) { chosen.isNotEmpty() }
        assertEquals(listOf(OrphanResolution.DISCARD), chosen)
    }
}
