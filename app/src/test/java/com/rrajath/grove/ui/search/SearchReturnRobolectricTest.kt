package com.rrajath.grove.ui.search

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.support.waitUntilRealTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Opening a result and coming back (RR-343): the search screen leaves the
 * composition while the note is up, so everything that decides which rows are
 * on screen has to survive that round trip.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class SearchReturnRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var env: RobolectricScreenTestEnv
    private lateinit var nav: NavHostController
    private val vm by lazy { env.searchViewModel() }

    @Before
    fun setUp() {
        env = RobolectricScreenTestEnv(
            vaultFiles = (1..6).associate { f ->
                "book$f.org" to (1..10).joinToString("\n", postfix = "\n") { "* TODO Chore $f-$it" }
            },
        )
    }

    @After
    fun tearDown() {
        env.close()
    }

    private fun content(initialQuery: String? = null, initialNotebook: String? = null) {
        composeRule.setGroveContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = "search") {
                composable("search") {
                    SearchScreen(
                        initialQuery = initialQuery,
                        initialNotebook = initialNotebook,
                        onBack = {},
                        onOpenNote = { nav.navigate("note") },
                        viewModel = vm,
                    )
                }
                composable("note") {}
            }
        }
    }

    private fun waitForResults(count: Int) = composeRule.waitUntilRealTime(10_000) {
        // Runs the query's debounce, which the wall-clock wait alone never reaches.
        composeRule.waitForIdle()
        vm.state.value.run { !isBlank && !countsPending && resultCount == count }
    }

    private fun scrollTo(title: String) {
        composeRule.onNodeWithTag("search_results_list").performScrollToNode(hasText(title))
        composeRule.waitForIdle()
    }

    private fun top(title: String) = composeRule.onNodeWithText(title).getUnclippedBoundsInRoot().top

    private fun openAndReturn(title: String) {
        composeRule.onNodeWithText(title).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("search_results_list").assertDoesNotExist()
        composeRule.runOnUiThread { nav.popBackStack() }
        composeRule.waitForIdle()
    }

    @Test
    fun returningFromANoteKeepsTheScrollPosition() {
        content()
        composeRule.onNodeWithText("Unscheduled").performClick()
        waitForResults(60)
        scrollTo("Chore 4-5")
        val before = top("Chore 4-5")

        openAndReturn("Chore 4-5")

        composeRule.onNodeWithText("Chore 4-5").assertIsDisplayed()
        assertEquals(before, top("Chore 4-5"))
        // The keyboard would cover the rows the user came back to.
        composeRule.onNodeWithTag("search_field").assertIsNotFocused()
    }

    @Test
    fun returningKeepsCollapsedNotebooksCollapsedSoTheRowsStayPut() {
        content(initialQuery = "i.todo")
        waitForResults(60)
        composeRule.onNodeWithText("book1", substring = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Chore 1-1").assertDoesNotExist()
        scrollTo("Chore 4-5")
        val before = top("Chore 4-5")

        openAndReturn("Chore 4-5")

        composeRule.onNodeWithText("Chore 4-5").assertIsDisplayed()
        assertEquals(before, top("Chore 4-5"))
    }

    @Test
    fun returningDoesNotReplayTheQueryAndNotebookTheScreenWasOpenedWith() {
        content(initialQuery = "i.todo", initialNotebook = "book1.org")
        waitForResults(10)
        composeRule.runOnUiThread { vm.clearNotebooks() }
        composeRule.onNodeWithTag("search_field").performTextReplacement("i.todo .t.zzz")
        waitForResults(60)
        scrollTo("Chore 4-5")
        val before = top("Chore 4-5")

        openAndReturn("Chore 4-5")

        composeRule.onNodeWithTag("search_field").assertTextContains("i.todo .t.zzz")
        assertEquals(emptySet<String>(), vm.state.value.filters.notebooks)
        assertEquals(before, top("Chore 4-5"))
    }

    @Test
    fun editingTheQueryAfterReturningStillStartsTheNewResultsAtTheTop() {
        content(initialQuery = "i.todo")
        waitForResults(60)
        scrollTo("Chore 4-5")
        openAndReturn("Chore 4-5")

        composeRule.onNodeWithTag("search_field").performTextReplacement("i.todo .b.book6")
        waitForResults(50)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Chore 1-1").assertIsDisplayed()
    }
}
