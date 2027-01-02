package com.rrajath.grove.ui.screens

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performFirstLinkClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.testing.OrgFixtures
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.support.waitUntilRealTime
import com.rrajath.grove.ui.vault.NoteRef
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
        onEdit: (NoteRef) -> Unit = {},
        revealBodyLine: Int? = null,
    ) {
        composeRule.setGroveContent {
            ReadNoteScreen(
                noteRef = noteRef,
                onBack = {},
                onOpenNote = onOpenNote,
                onEdit = { onEdit(noteRef) },
                revealBodyLine = revealBodyLine,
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
    fun orgTableCellsRenderInlineMarkup() {
        val opened = mutableListOf<NoteRef>()
        val edited = mutableListOf<NoteRef>()
        content(
            NoteRef("table.org", lineOf(OrgFixtures.TABLE, "Formatted cells")),
            onOpenNote = { opened += it },
            onEdit = { edited += it },
        )
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("org_table").fetchSemanticsNodes().isNotEmpty()
        }

        // Markers are gone in header and body cells, and a link shows its label.
        listOf("Key", "C-c C-c", "org-mode", "Align the current table", "Old new major mode", "manual")
            .forEach { composeRule.onNodeWithText(it).assertIsDisplayed() }
        val verbatim = composeRule.onNodeWithText("C-c C-c")
            .fetchSemanticsNode().config[SemanticsProperties.Text].single()
        assertTrue("verbatim is styled", verbatim.spanStyles.any { it.item.background != Color.Unspecified })

        composeRule.onNodeWithText("C-c C-c").performTouchInput { doubleClick() }
        composeRule.waitUntilRealTime(timeoutMillis = 5_000) { edited.isNotEmpty() }

        composeRule.onNodeWithText("figures").performFirstLinkClick()
        composeRule.waitUntilRealTime(timeoutMillis = 5_000) { opened.isNotEmpty() }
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

    @Test
    fun revealBodyLineScrollsToAndTagsTargetLineInLongNote() {
        val filler = (0 until 45).joinToString("\n\n") { i -> "Filler paragraph number $i with enough text to push the target offscreen." }
        val docText = "#+TITLE: Long Note\n\n* Long Body\n$filler\n\nTarget matched line at the bottom.\n"
        runBlocking { env.store.write("long-reveal.org", docText) }
        val parsed = OrgParser.parse(docText)
        val heading = parsed.headlines.single()
        val targetBodyLine = parsed.bodyOf(heading).indexOfFirst { it.contains("Target matched line") }

        content(NoteRef("long-reveal.org", heading.lineIndex), revealBodyLine = targetBodyLine)

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("revealed_body_line").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("revealed_body_line").assertIsDisplayed()
        composeRule.onNodeWithText("Target matched line at the bottom.", substring = true).assertIsDisplayed()
    }

    @Test
    fun revealBodyLineAccountsForDedicatedActiveTimestampLine() {
        val docText = """
            #+TITLE: Events

            * Team offsite
              :PROPERTIES:
              :ID: offsite-1
              :END:
              <2099-01-15 Fri>
              First visible body line.
              Second visible body line.
        """.trimIndent() + "\n"
        runBlocking { env.store.write("events-reveal.org", docText) }
        val parsed = OrgParser.parse(docText)
        val heading = parsed.headlines.single()
        val targetBodyLine = parsed.bodyOf(heading).indexOfFirst { it.contains("Second visible body line") }

        content(NoteRef("events-reveal.org", heading.lineIndex), revealBodyLine = targetBodyLine)

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("revealed_body_line").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("revealed_body_line").assertIsDisplayed()
        composeRule.onNodeWithText("Second visible body line.", substring = true).assertIsDisplayed()
    }

    @Test
    fun revealBodyLineAutoExpandsCollapsedKeywordBlock() {
        val docText = """
            #+TITLE: Keywords

            * Notes
              Intro paragraph.

              #+CAPTION: Secret keyword target
        """.trimIndent() + "\n"
        runBlocking { env.store.write("kw-reveal.org", docText) }
        val parsed = OrgParser.parse(docText)
        val heading = parsed.headlines.single()
        val targetBodyLine = parsed.bodyOf(heading).indexOfFirst { it.contains("Secret keyword target") }

        content(NoteRef("kw-reveal.org", heading.lineIndex), revealBodyLine = targetBodyLine)

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("revealed_body_line").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("revealed_body_line").assertIsDisplayed()
        composeRule.onNodeWithText("Secret keyword target", substring = true).assertIsDisplayed()
    }

    @Test
    fun revealBodyLineWorksForIntroNotes() {
        val docText = """
            #+TITLE: Intro Reveal
            First intro line.
            Matched intro line here.

            * First heading
              Heading body.
        """.trimIndent() + "\n"
        runBlocking { env.store.write("intro-reveal.org", docText) }

        content(NoteRef("intro-reveal.org", com.rrajath.grove.org.INTRO_LINE_INDEX), revealBodyLine = 1)

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("revealed_body_line").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("revealed_body_line").assertIsDisplayed()
        composeRule.onNodeWithText("Matched intro line here.", substring = true).assertIsDisplayed()
    }

    @Test
    fun revealBodyLineOutOfBoundsAfterExternalEditDoesNotCrash() {
        val docText = """
            #+TITLE: Shortened

            * Short Note
              Only one line left.
        """.trimIndent() + "\n"
        runBlocking { env.store.write("short-reveal.org", docText) }
        val parsed = OrgParser.parse(docText)
        val heading = parsed.headlines.single()

        content(NoteRef("short-reveal.org", heading.lineIndex), revealBodyLine = 99)

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("read_note_title").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Only one line left.", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("revealed_body_line").assertDoesNotExist()
    }

    private val checklist = "* List\n- [ ] plain item\n- [ ] see [[https://example.com][the docs]]\n- [-] half item\n"

    /** Writes [checklist], shows it, and returns the edits requested so far. */
    private fun showChecklist(): List<NoteRef> {
        runBlocking { env.store.write("checks.org", checklist) }
        val edited = mutableListOf<NoteRef>()
        content(NoteRef("checks.org", 0), onEdit = { edited += it })
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("plain item").fetchSemanticsNodes().isNotEmpty()
        }
        return edited
    }

    private fun stored() = runBlocking { env.store.read("checks.org") }

    private fun awaitStored(expected: String) {
        composeRule.waitUntilRealTime { stored() == expected }
    }

    /** Past the double-tap window, with wall-clock time for a (wrongly) started write to land. */
    private fun assertFileStays(expected: String) {
        composeRule.mainClock.advanceTimeBy(1_000)
        val deadline = System.currentTimeMillis() + 500
        composeRule.waitUntilRealTime { System.currentTimeMillis() > deadline }
        assertEquals(expected, stored())
    }

    @Test
    fun tappingAChecklistItemsTextTogglesOnlyThatBox() {
        showChecklist()

        composeRule.onNodeWithText("plain item").performClick()

        awaitStored(checklist.replace("[ ] plain", "[X] plain"))
    }

    // SDK 27: the text selection this starts has no magnifier there; Robolectric can't dismiss one.
    @Config(sdk = [27])
    @Test
    fun longPressingAChecklistItemsTextLeavesTheBoxAlone() {
        showChecklist()

        composeRule.onNodeWithText("plain item").performTouchInput { longClick() }

        assertFileStays(checklist)
    }

    @Test
    fun doubleTappingAChecklistItemsTextEditsWithoutToggling() {
        val edited = showChecklist()

        // [-] on purpose: two stray toggles would leave [ ], not the box it started as.
        composeRule.onNodeWithText("half item").performTouchInput { doubleClick() }

        composeRule.waitUntilRealTime(timeoutMillis = 5_000) { edited.isNotEmpty() }
        assertFileStays(checklist)
    }

    @Test
    fun tappingALinkInAChecklistItemDoesNotToggleTheBox() {
        showChecklist()

        composeRule.onNodeWithText("the docs", substring = true).performTouchInput {
            // Inside "the docs", which follows "see " at the start of the line.
            click(Offset(50.dp.toPx(), centerY))
        }

        assertFileStays(checklist)
    }

    @Test
    fun longPressingTheBoxStillMarksItInProgressOnly() {
        showChecklist()

        composeRule.onNodeWithText("plain item").performTouchInput {
            // The box's centre: half its 20dp slot plus the 8dp gap, before the text.
            longClick(Offset(-18.dp.toPx(), centerY))
        }

        awaitStored(checklist.replace("[ ] plain", "[-] plain"))
        assertFileStays(checklist.replace("[ ] plain", "[-] plain"))
    }
}
