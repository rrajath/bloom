package com.rrajath.grove.ui.screens

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.rrajath.grove.sync.SyncProblem
import com.rrajath.grove.sync.SyncState
import com.rrajath.grove.testing.OrgFixtures
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.support.waitUntilRealTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class NotebooksScreenRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var env: RobolectricScreenTestEnv
    private val vm by lazy { env.notebooksViewModel() }

    @Before
    fun setUp() {
        env = RobolectricScreenTestEnv()
    }

    @After
    fun tearDown() {
        env.close()
    }

    private fun content(
        onOpenNotebook: (String) -> Unit = {},
        onOpenSearch: () -> Unit = {},
        onOpenCapture: () -> Unit = {},
    ) {
        composeRule.setGroveContent {
            NotebooksScreen(
                onOpenDrawer = {},
                onOpenSearch = onOpenSearch,
                onOpenCapture = onOpenCapture,
                onOpenNotebook = onOpenNotebook,
                onOpenConflict = {},
                viewModel = vm,
            )
        }
    }

    @Test
    fun populatedVaultRendersOneRowPerNotebook() {
        content()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("notebook_row").fetchSemanticsNodes().size ==
                OrgFixtures.all.size
        }
    }

    @Test
    fun tappingARowOpensThatNotebook() {
        var opened: String? = null
        content(onOpenNotebook = { opened = it })

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("notebook_row").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithTag("notebook_row")[0].performClick()

        composeRule.waitUntilRealTime(timeoutMillis = 3_000) { opened != null }
        assertNotNull(opened)
        assertEquals(true, opened!!.endsWith(".org"))
    }

    @Test
    fun theDockAffordancesFireTheirCallbacks() {
        var captureOpened = false
        var searchOpened = false
        content(onOpenCapture = { captureOpened = true }, onOpenSearch = { searchOpened = true })

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("notebooks_capture").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("notebooks_capture").performClick()
        composeRule.waitUntilRealTime(timeoutMillis = 3_000) { captureOpened }

        composeRule.onNodeWithContentDescription("Search").performClick()
        composeRule.waitUntilRealTime(timeoutMillis = 3_000) { searchOpened }
    }

    @Test
    fun noVaultShowsTheEmptyState() {
        env.vaultFlow.value = null
        content()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("notebooks_empty_state").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("notebooks_empty_state").assertIsDisplayed()
    }

    /** A provider problem must never fall through to the "Synced" check mark. */
    @Test
    fun aSyncProblemShowsAsAnIssueNotAsSynced() {
        env.sync.emitState(SyncState.Problem(SyncProblem.OFFLINE))
        content()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithContentDescription("Sync issue").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithContentDescription("Synced").assertCountEquals(0)
    }

    @Test
    fun theSyncIconAndBarFollowAPassWhileTheListIsShown() {
        content()
        fun shows(description: String) =
            composeRule.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()
        composeRule.waitUntil(timeoutMillis = 5_000) { shows("Synced") }

        env.sync.emitState(SyncState.Pulling("a.org", 1, 2))
        composeRule.waitUntil(timeoutMillis = 5_000) { shows("Syncing") }
        composeRule.waitUntil(timeoutMillis = 5_000) { shows("Indexing notebooks") }

        env.sync.emitState(SyncState.Idle)
        composeRule.waitUntil(timeoutMillis = 5_000) { shows("Synced") && !shows("Indexing notebooks") }
    }

    /** In Manual mode this pull is the only way to get the first files of a remote vault. */
    @Test
    fun pullingDownAnEmptyVaultSyncs() {
        env.close()
        env = RobolectricScreenTestEnv(vaultFiles = emptyMap())
        content()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("No .org files here yet").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onRoot().performTouchInput { swipe(Offset(centerX, height * 0.3f), Offset(centerX, height * 0.8f), 400) }
        composeRule.waitForIdle()
        assertEquals(listOf("manual"), env.sync.syncRequests)
    }
}
