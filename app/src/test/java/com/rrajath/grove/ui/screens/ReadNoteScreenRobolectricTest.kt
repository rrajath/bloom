package com.rrajath.grove.ui.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.testing.OrgFixtures
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.vault.NoteRef
import kotlinx.coroutines.runBlocking
import org.junit.After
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
class ReadNoteScreenRobolectricTest {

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

    private fun lineOf(fixture: String, titlePrefix: String): Int =
        OrgParser.parse(fixture).headlines.first { it.title.startsWith(titlePrefix) }.lineIndex

    private fun content(
        noteRef: NoteRef,
        onOpenNote: (NoteRef) -> Unit = {},
    ) {
        composeRule.setGroveContent {
            ReadNoteScreen(
                noteRef = noteRef,
                onBack = {},
                onOpenNote = onOpenNote,
                onEdit = {},
                viewModel = vm,
            )
        }
    }

    @Test
    fun rendersTheHeadingAndBodyText() {
        content(NoteRef("reading-list.org", lineOf(OrgFixtures.READING_LIST, "How leaves work")))

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("read_note_title").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("read_note_title").assertIsDisplayed()
        composeRule.onNodeWithText("photosynthesis", substring = true).assertIsDisplayed()
    }

    @Test
    fun inlineMarkupAndCodeBlocksRender() {
        runBlocking {
            env.store.write(
                "markup.org",
                """
                #+TITLE: Markup

                * Styling
                  This has *bold text* and /italic text/ and a [[https://example.com][labelled link]].

                  #+BEGIN_SRC kotlin
                  val answer = 42
                  #+END_SRC
                """.trimIndent() + "\n",
            )
        }
        content(NoteRef("markup.org", lineOf(runBlocking { env.store.read("markup.org") }, "Styling")))

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("bold text", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("italic text", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("labelled link", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("val answer = 42", substring = true).assertIsDisplayed()
    }

    @Test
    fun orgTableRendersAsAGrid() {
        content(NoteRef("table.org", lineOf(OrgFixtures.TABLE, "Quarterly numbers")))

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("org_table").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("org_table").assertIsDisplayed()
        composeRule.onNodeWithText("Revenue", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("135", substring = true).assertIsDisplayed()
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
        content(NoteRef("events.org", lineOf(runBlocking { env.store.read("events.org") }, "Team offsite")))

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Jan 15, 2099", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Jan 15, 2099", substring = true).assertIsDisplayed()
    }

    @Test
    fun aLargeSubtreeScrollsWithoutCrashing() {
        content(NoteRef("large-subtree.org", lineOf(OrgFixtures.LARGE_SUBTREE, "Everything")))

        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("read_note_scroll").fetchSemanticsNodes().isNotEmpty()
        }
        repeat(3) {
            composeRule.onNodeWithTag("read_note_scroll").performTouchInput { swipeUp() }
            composeRule.waitForIdle()
        }
        composeRule.onNodeWithTag("read_note_screen").assertIsDisplayed()
    }
}
