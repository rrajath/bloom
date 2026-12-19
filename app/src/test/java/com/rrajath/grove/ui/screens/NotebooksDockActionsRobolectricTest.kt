package com.rrajath.grove.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.rrajath.grove.settings.DockAction
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper

/**
 * Task 2.3: tapping a dock slot set to each option does that option's action
 * (`notebooks-dock` spec, "Each option does its action"). Search, Agenda and
 * Dailies go to their navigation callbacks (GroveApp maps them to routes), New
 * Notebook opens the name dialog, and Linked Notes Lookup opens the sheet.
 * Each option runs in both slots, so neither slot is wired differently.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class NotebooksDockActionsRobolectricTest(private val action: DockAction, private val slotIsLeft: Boolean) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} left={1}")
        fun cases(): List<Array<Any>> = DockAction.entries.flatMap { listOf(arrayOf<Any>(it, true), arrayOf<Any>(it, false)) }
    }

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var env: RobolectricScreenTestEnv

    @Before
    fun setUp() {
        env = RobolectricScreenTestEnv()
    }

    @After
    fun tearDown() {
        env.close()
    }

    /** What a tap did, in the terms a user sees: a destination, the dialog, or the sheet. */
    private val opened = mutableListOf<String>()

    @Test
    fun tappingTheSlotOpensItsDestination() {
        // The other slot gets any different option, as the pickers guarantee.
        val other = DockAction.entries.first { it != action }
        val dock = if (slotIsLeft) action to other else other to action
        val vm = env.notebooksViewModel()
        composeRule.setGroveContent {
            NotebooksScreen(
                onOpenDrawer = {},
                onOpenSearch = { opened += "search" },
                onOpenCapture = { opened += "capture" },
                onOpenNotebook = {},
                onOpenConflict = {},
                dock = dock,
                onOpenAgenda = { opened += "agenda" },
                onOpenDailies = { opened += "dailies" },
                lookupSheet = { _, _ -> Box(Modifier.testTag("fake_lookup_sheet")) },
                viewModel = vm,
            )
        }
        val tag = "dock_" + action.storageKey
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
        assertNull("no dialog before the tap", ShadowDialog.getLatestDialog())
        composeRule.onNodeWithTag(tag).performClick()
        // Recompose once without waiting for idle (see the New Notebook branch).
        repeat(3) {
            composeRule.mainClock.advanceTimeByFrame()
            ShadowLooper.idleMainLooper()
        }

        when (action) {
            DockAction.SEARCH -> assertEquals(listOf("search"), opened)
            DockAction.AGENDA -> assertEquals(listOf("agenda"), opened)
            DockAction.DAILIES -> assertEquals(listOf("dailies"), opened)
            DockAction.NEW_NOTEBOOK -> {
                assertEquals(emptyList<String>(), opened)
                // The name dialog's focused field never lets Compose go idle under
                // Robolectric, so check its window rather than its semantics.
                assertTrue("the new notebook dialog is showing", ShadowDialog.getLatestDialog()?.isShowing == true)
            }
            DockAction.LINKED_NOTES_LOOKUP -> {
                assertEquals(emptyList<String>(), opened)
                composeRule.onNodeWithTag("fake_lookup_sheet").assertExists()
            }
        }
        if (action != DockAction.NEW_NOTEBOOK) assertNull("only New Notebook opens the dialog", ShadowDialog.getLatestDialog())
    }
}
