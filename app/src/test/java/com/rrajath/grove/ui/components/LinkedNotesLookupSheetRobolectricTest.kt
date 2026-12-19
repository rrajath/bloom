package com.rrajath.grove.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.espresso.Espresso
import com.rrajath.grove.AppDispatchers
import com.rrajath.grove.linkednotes.DataStoreLinkedNotesLookupStore
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import com.rrajath.grove.ui.lookupTargetRoute
import com.rrajath.grove.ui.nav.Routes
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.support.waitUntilRealTime
import com.rrajath.grove.ui.vault.LinkedNotesLookupViewModel
import com.rrajath.grove.ui.vault.LookupTestRig
import com.rrajath.grove.ui.vault.NoteRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Task 5.3: the sheet's pick and dismiss paths end to end, through the real
 * sheet, ViewModel, DataStore store and route mapping GroveApp uses.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class LinkedNotesLookupSheetRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val prefs = IsolatedPreferencesDataStore()
    private val lookupStore = DataStoreLinkedNotesLookupStore(prefs.store)
    private val rig = LookupTestRig(Dispatchers.IO, AppDispatchers())

    @After
    fun tearDown() {
        rig.close()
        prefs.close()
    }

    private var showing by mutableStateOf(true)
    private var route: String? = null

    private fun showSheet(): LinkedNotesLookupViewModel {
        runBlocking { rig.index() }
        val vm = rig.vm(lookupStore)
        composeRule.setGroveContent {
            if (showing) {
                LinkedNotesLookupSheet(
                    // What NotebooksScreen + GroveApp do: close the sheet, then navigate.
                    onOpen = { target ->
                        showing = false
                        route = lookupTargetRoute(target)
                    },
                    onDismiss = { showing = false },
                    viewModel = vm,
                )
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Priors").fetchSemanticsNodes().isNotEmpty()
        }
        return vm
    }

    private fun recent() = runBlocking { lookupStore.prefs.first().recent }

    @Test
    fun pickingAHeadingRecordsItAndOpensItAsANote() {
        showSheet()
        composeRule.onAllNodesWithText("Priors")[0].performClick()
        composeRule.waitUntilRealTime { !showing }

        assertEquals(listOf("h-priors"), recent())
        // "Open small files as one note" is on in the rig: Read mode, at the heading's line (5).
        assertEquals(Routes.note(NoteRef(LookupTestRig.BAYES, 5, "h-priors").encode(), mode = "read"), route)
    }

    @Test
    fun pickingAFileNodeTakesTheNotebookTapRoute() {
        showSheet()
        composeRule.onAllNodesWithText("Other")[0].performClick()
        composeRule.waitUntilRealTime { !showing }

        assertEquals(listOf("f-other"), recent())
        assertEquals(Routes.outline("roam/other.org", autoOpen = true), route)
    }

    @Test
    fun dismissingWithAQueryTypedLeavesRecentUnchanged() {
        runBlocking { lookupStore.recordPick("f-other") }
        showSheet()
        composeRule.onNode(hasSetTextAction()).performTextInput("pri")
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasText("Other")).fetchSemanticsNodes().isEmpty()
        }

        Espresso.pressBack()
        composeRule.waitUntilRealTime { !showing }

        assertFalse(showing)
        assertNull(route)
        assertEquals(listOf("f-other"), recent())
    }
}
