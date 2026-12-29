package com.rrajath.grove.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import com.rrajath.grove.settings.AgendaSwipeAction
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.testing.localVaults
import com.rrajath.grove.ui.agenda.AgendaScreen
import com.rrajath.grove.ui.capture.CaptureEditorScreen
import com.rrajath.grove.ui.editor.EditNoteScreen
import com.rrajath.grove.ui.screens.OutlineScreen
import com.rrajath.grove.ui.screens.ReadNoteScreen
import com.rrajath.grove.ui.search.SearchScreen
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.assertAllThreeDatesSaved
import com.rrajath.grove.ui.support.hasAllThreeDates
import com.rrajath.grove.ui.support.pickAllThreeDates
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.support.waitUntilRealTime
import com.rrajath.grove.ui.vault.NoteRef
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/**
 * Every in-app screen that opens the Dates screen, from tap to file: open it the
 * way a user does, pick a SCHEDULED, a DEADLINE and an ACTIVE date, apply, and
 * check that all three are in the saved `.org` text. RR-337 got through because
 * the Dates screen and the file writers each had tests, but nothing covered a
 * host that threw part of the result away in between. `PlanningDatesHosts` lists
 * the hosts; its guard test fails when a new one appears.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class PlanningDatesHostsTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var env: RobolectricScreenTestEnv

    private val seed = """
        #+TITLE: Work

        * TODO Alpha
        Alpha body.
        * TODO Beta
        Beta body.
    """.trimIndent() + "\n"

    @Before
    fun setUp() {
        env = RobolectricScreenTestEnv(
            vaultFiles = mapOf(
                FILE to seed,
                "intro.org" to "Words with no heading yet.\n",
                "today.org" to "* TODO Gamma\nSCHEDULED: <${LocalDate.now().minusDays(1)}>\n",
            ),
        )
        env.fakeSettings.update { it.copy(vaults = localVaults("content://grove-test-vault"), autoSaveNotes = false) }
    }

    @After
    fun tearDown() {
        env.close()
    }

    private fun show(waitFor: String, content: @Composable () -> Unit) {
        compose.setGroveContent(content)
        compose.waitUntilRealTime(10_000) {
            compose.onAllNodesWithText(waitFor, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun read(file: String): String? = runBlocking { runCatching { env.store.read(file) }.getOrNull() }

    /** Waits for the host's write, then names whichever kinds never made it. */
    private fun assertSaved(file: String = FILE, section: (String) -> String = { it }) {
        runCatching { compose.waitUntilRealTime(3_000) { hasAllThreeDates(read(file)?.let(section)) } }
        assertAllThreeDatesSaved(section(read(file).orEmpty()))
    }

    /** The text of the heading titled [title], up to the next heading. */
    private fun headingSection(title: String): (String) -> String = { text ->
        text.substringAfter("* TODO $title", "").substringBefore("\n* ")
    }

    private fun openDatesFromTheMetadataSheet() {
        compose.waitForIdle()
        compose.onNodeWithText("set date…").performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun outline() = env.documentViewModel().let { vm ->
        show("Alpha") {
            OutlineScreen(notebookId = FILE, onBack = {}, onOpenNote = {}, onCreateNote = {}, viewModel = vm)
        }
    }

    @Test
    fun outlineSwipe() {
        outline()
        compose.onNodeWithText("Alpha", substring = true).performTouchInput { swipeRight() }
        compose.onNodeWithText("Schedule").performClick()
        compose.waitForIdle()
        compose.pickAllThreeDates()
        assertSaved(section = headingSection("Alpha"))
    }

    @Test
    fun outlineMetadataSheetForOneHeading() {
        outline()
        compose.onNodeWithText("Alpha", substring = true).performTouchInput { longClick() }
        compose.onNodeWithContentDescription("Metadata").performClick()
        openDatesFromTheMetadataSheet()
        compose.pickAllThreeDates()
        assertSaved(section = headingSection("Alpha"))
    }

    @Test
    fun outlineMetadataSheetForSeveralHeadings() {
        outline()
        compose.onNodeWithText("Alpha", substring = true).performTouchInput { longClick() }
        compose.onNodeWithText("Beta", substring = true).performClick()
        compose.onNodeWithContentDescription("Metadata").performClick()
        openDatesFromTheMetadataSheet()
        compose.pickAllThreeDates()
        assertSaved(section = headingSection("Alpha"))
        assertSaved(section = headingSection("Beta"))
    }

    @Test
    fun agendaSwipe() {
        runBlocking { env.settingsRepository.setAgendaSwipeLeftAction(AgendaSwipeAction.SET_SCHEDULED) }
        val vm = env.agendaViewModel()
        show("Gamma") { AgendaScreen(onBack = {}, onOpenNote = {}, viewModel = vm) }
        compose.onNodeWithText("Gamma").performTouchInput { swipeLeft(startX = right - 20f, endX = right - 260f) }
        compose.waitForIdle()
        compose.onNodeWithText("Sched").performClick()
        compose.waitForIdle()
        compose.pickAllThreeDates()
        assertSaved("today.org")
    }

    @Test
    fun searchSwipe() {
        val vm = env.searchViewModel()
        show("Alpha body") {
            SearchScreen(initialQuery = "Alpha", onBack = {}, onOpenNote = {}, onOpenTextMatch = { _, _ -> }, viewModel = vm)
        }
        compose.onAllNodesWithTag("search_result_row", useUnmergedTree = true).onFirst()
            .performTouchInput { swipeLeft(startX = right - 20f, endX = right - 260f) }
        compose.waitForIdle()
        compose.onNodeWithText("Schedule").performClick()
        compose.waitForIdle()
        compose.pickAllThreeDates()
        assertSaved(section = headingSection("Alpha"))
    }

    private fun read(noteRef: NoteRef, waitFor: String) = env.documentViewModel().let { vm ->
        show(waitFor) {
            ReadNoteScreen(noteRef = noteRef, onBack = {}, onOpenNote = {}, onEdit = {}, viewModel = vm)
        }
    }

    private fun openMenu() = compose.onNode(hasText("☰") and hasClickAction()).performClick()

    @Test
    fun readModeHeading() {
        read(NoteRef(FILE, ALPHA_LINE), waitFor = "Alpha body")
        openMenu()
        openDatesFromTheMetadataSheet()
        compose.pickAllThreeDates()
        assertSaved(section = headingSection("Alpha"))
    }

    @Test
    fun readModeIntro() {
        read(NoteRef.intro("intro.org"), waitFor = "Words with no heading")
        openMenu()
        openDatesFromTheMetadataSheet()
        compose.pickAllThreeDates()
        assertSaved("intro.org")
    }

    @Test
    fun editor() {
        val editorVm = env.editorViewModel()
        val refileVm = env.documentViewModel()
        show("Alpha body") {
            EditNoteScreen(
                noteRef = NoteRef(FILE, ALPHA_LINE), onBack = {}, onSwitchToRead = {},
                viewModel = editorVm, refileViewModel = refileVm,
            )
        }
        openMenu()
        openDatesFromTheMetadataSheet()
        compose.pickAllThreeDates()
        assertEquals("the buffer must not be saved before the tap below", seed, read(FILE))
        editorVm.save()
        assertSaved(section = headingSection("Alpha"))
    }

    @Test
    fun captureEditor() {
        val vm = env.captureViewModel()
        compose.setGroveContent {
            CaptureEditorScreen(templateId = "builtin-quick-note", onClose = {}, onSaved = {}, viewModel = vm)
        }
        compose.waitUntilRealTime(10_000) {
            compose.onAllNodesWithTag("capture_body_field").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("capture_body_field").performTextInput("Buy milk")
        openMenu()
        openDatesFromTheMetadataSheet()
        compose.pickAllThreeDates()
        compose.onNodeWithTag("capture_save").performClick()
        assertSaved("inbox.org")
    }

    private companion object {
        const val FILE = "work.org"
        const val ALPHA_LINE = 2
    }
}
