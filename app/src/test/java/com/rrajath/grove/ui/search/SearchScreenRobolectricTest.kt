package com.rrajath.grove.ui.search

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.linkednotes.LinkedNotesState
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.support.waitUntilRealTime
import com.rrajath.grove.ui.vault.NoteRef
import org.junit.After
import org.junit.Assert.assertEquals
import kotlinx.coroutines.flow.MutableStateFlow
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
class SearchScreenRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var env: RobolectricScreenTestEnv
    /** Read once, when [vm] is first built: set it through [content]. */
    private var linkedScope: LinkedNotesScope = LinkedNotesScope.Off
    private val vm by lazy { env.searchViewModel(MutableStateFlow(linkedScope)) }

    @Before
    fun setUp() {
        env = RobolectricScreenTestEnv()
    }

    @After
    fun tearDown() {
        env.close()
    }

    private fun content(
        initialQuery: String? = null,
        onOpenNote: (NoteRef) -> Unit = {},
        onOpenTextMatch: (NoteRef, Int) -> Unit = { ref, _ -> onOpenNote(ref) },
        linkedNotes: LinkedNotesScope = LinkedNotesScope.Off,
    ) {
        linkedScope = linkedNotes
        composeRule.setGroveContent {
            SearchScreen(
                initialQuery = initialQuery,
                onBack = {},
                onOpenNote = onOpenNote,
                onOpenTextMatch = onOpenTextMatch,
                viewModel = vm,
            )
        }
    }

    @Test
    fun blankQueryShowsQuickStart() {
        content()
        composeRule.onNodeWithText("QUICK START").assertIsDisplayed()
    }

    @Test
    fun typingATermRendersMatchingResultRows() {
        content()
        composeRule.onNodeWithTag("search_field").performTextInput("photosynthesis")

        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("search_result_row", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("search_results_list").assertIsDisplayed()
        composeRule.onNodeWithText("converts light into chemical energy", substring = true).assertIsDisplayed()
    }

    @Test
    fun aTermWithNoMatchShowsTheEmptyState() {
        content()
        composeRule.onNodeWithTag("search_field").performTextInput("zzzznotawordzzzz")

        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("search_empty").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun tappingAResultOpensThatNote() {
        var opened: NoteRef? = null
        content(initialQuery = "photosynthesis", onOpenNote = { opened = it })

        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("search_result_row", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("converts light into chemical energy", substring = true).performClick()

        composeRule.waitUntilRealTime(timeoutMillis = 3_000) { opened != null }
        assertEquals("reading-list.org", opened?.fileName)
    }

    // --- search scopes ---

    private fun waitForRows() = composeRule.waitUntil(timeoutMillis = 10_000) {
        composeRule.onAllNodesWithTag("search_result_row", useUnmergedTree = true)
            .fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun scopeRowShowsOnlyWhileTheFieldIsFocused() {
        // A saved-search launch does not focus the field: no scope row.
        content(initialQuery = "photosynthesis")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("search_scope_row").assertDoesNotExist()

        composeRule.onNodeWithTag("search_field").performClick()
        composeRule.onNodeWithTag("search_scope_row").assertIsDisplayed()
        composeRule.onNodeWithText("Search scope:").assertIsDisplayed()
    }

    @Test
    fun tappingAPillKeepsTheFieldFocusedAndSelectsTheScope() {
        content()
        composeRule.onNodeWithTag("search_field").assertIsFocused()

        composeRule.onNodeWithText("Headings").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("search_field").assertIsFocused()
        composeRule.onNodeWithTag("search_scope_row").assertIsDisplayed()
        assertEquals(setOf(SearchScope.HEADINGS), vm.state.value.scopes)
    }

    @Test
    fun scrollingResultsHidesTheScopeRowAndTheMetaRowNamesTheScope() {
        content()
        composeRule.onNodeWithText("Headings").performClick()
        composeRule.onNodeWithTag("search_field").performTextInput("leaves")
        waitForRows()

        composeRule.onNodeWithTag("search_results_list").performTouchInput { swipeUp() }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("search_scope_row").assertDoesNotExist()
        composeRule.onNodeWithText("· Headings", substring = true).assertIsDisplayed()
    }

    @Test
    fun linkedNotesChipHiddenWhileOff() {
        content()
        composeRule.onNodeWithTag("search_field").performClick()
        composeRule.onNodeWithTag("search_scope_row").assertIsDisplayed()
        composeRule.onNodeWithText("Linked Notes").assertDoesNotExist()
    }

    @Test
    fun linkedNotesChipHiddenWithNoFolder() {
        content(linkedNotes = LinkedNotesScope(LinkedNotesState.NoFolder, attach = null))
        composeRule.onNodeWithTag("search_field").performClick()
        composeRule.onNodeWithTag("search_scope_row").assertIsDisplayed()
        composeRule.onNodeWithText("Linked Notes").assertDoesNotExist()
    }

    @Test
    fun linkedNotesChipShownWhenActive() {
        content(linkedNotes = LinkedNotesScope(LinkedNotesState.Active(""), attach = null))
        composeRule.onNodeWithTag("search_field").performClick()
        composeRule.onNodeWithText("Linked Notes").assertIsDisplayed()

        composeRule.onNodeWithText("Linked Notes").performClick()
        composeRule.waitForIdle()
        assertEquals(setOf(SearchScope.LINKED_NOTES), vm.state.value.scopes)
    }

    @Test
    fun summaryNamesEverySelectedScope() {
        content(linkedNotes = LinkedNotesScope(LinkedNotesState.Active(""), attach = null))
        composeRule.onNodeWithText("Headings").performClick()
        composeRule.onNodeWithText("Filenames").performClick()
        composeRule.onNodeWithText("Linked Notes").performClick()
        composeRule.onNodeWithTag("search_field").performTextInput("leaves")
        waitForRows()

        composeRule.onNodeWithTag("search_results_list").performTouchInput { swipeUp() }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("search_scope_row").assertDoesNotExist()
        composeRule.onNodeWithText("· Headings, Filenames, Linked Notes", substring = true).assertIsDisplayed()
    }

    @Test
    fun tappingATextMatchPassesItsBodyLineIndex() {
        var opened: Pair<NoteRef, Int>? = null
        content(
            initialQuery = "photosynthesis",
            onOpenTextMatch = { ref, bodyLine -> opened = ref to bodyLine },
        )
        waitForRows()
        composeRule.onNodeWithText("converts light into chemical energy", substring = true).performClick()

        composeRule.waitUntilRealTime(timeoutMillis = 3_000) { opened != null }
        assertEquals("reading-list.org", opened?.first?.fileName)
        assertEquals(0, opened?.second)
    }
}
