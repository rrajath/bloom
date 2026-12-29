package com.rrajath.grove.ui.editor

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextRange
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.capture.TemplateKind
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.testing.localVaults
import com.rrajath.grove.ui.capture.CaptureEditorScreen
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.support.waitUntilRealTime
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Long-pressing the toolbar's `[[]]` button opens the file/heading link picker in
 * every editor [EditRegionScreen] hosts: the whole-file editor (where roam notes are
 * edited), the Intro, and the scoped preface editor. These editors used to leave
 * the long-press unwired, so it did nothing, while the heading editor and Dailies
 * opened the picker. The capture editor had the same gap (RR-333).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class RegionEditorLinkPickerRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val vault = mapOf(
        // A roam note: file-level :ID: drawer, edited in the whole-file editor.
        "note.org" to ":PROPERTIES:\n:ID: note-id\n:END:\n#+title: Note\n\nIntro body text.\n* Heading\n",
        // The link target: no :ID:, so confirming splices a plain file link directly.
        "target.org" to "#+title: Target\n\n* Alpha\n",
    )

    private var env: RobolectricScreenTestEnv? = null

    @After
    fun tearDown() {
        env?.close()
    }

    private fun open(region: EditRegion): EditorViewModel {
        val env = RobolectricScreenTestEnv(vaultFiles = vault).also { this.env = it }
        val vm = env.editorViewModel()
        composeRule.runOnUiThread { WindowCompat.setDecorFitsSystemWindows(composeRule.activity.window, false) }
        composeRule.setGroveContent {
            when (region) {
                EditRegion.INTRO -> EditIntroScreen(fileName = "note.org", onBack = {}, viewModel = vm)
                EditRegion.PREFACE -> EditPrefaceScreen(fileName = "note.org", onBack = {}, viewModel = vm)
                else -> EditRegionScreen(fileName = "note.org", region = region, noteId = null, onBack = {}, viewModel = vm)
            }
        }
        composeRule.waitUntilRealTime { vm.state.value.let { !it.loading && it.buffer.isNotEmpty() } }
        showKeyboard()
        composeRule.waitForIdle()
        return vm
    }

    /** Robolectric has no IME; report one through the window insets, as a real keyboard does. Kept short so the toolbar above it still gets laid out on the test screen. */
    private fun showKeyboard() {
        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 300))
                .setVisible(WindowInsetsCompat.Type.ime(), true)
                .build()
            ViewCompat.dispatchApplyWindowInsets(composeRule.activity.window.decorView, insets)
        }
    }

    /** Long-press `[[]]`, pick target.org's top level, and return the editor buffer afterwards. */
    private fun linkTargetViaPicker(vm: EditorViewModel, cursor: Int): String {
        composeRule.onNode(hasSetTextAction()).performTextInputSelection(TextRange(cursor))
        composeRule.onNodeWithText("[[]]").performTouchInput { longClick() }
        composeRule.waitForIdle()
        assertNotNull("long-press on [[]] must open the link picker", vm.linkPicker.state.value)
        composeRule.waitUntilRealTime { composeRule.onAllNodesWithText("target").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithText("target").performClick()
        composeRule.waitUntilRealTime { composeRule.onAllNodesWithText("Link to this file").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithText("Link to this file").performClick()
        composeRule.waitUntilRealTime { vm.state.value.buffer.contains("[[file:target.org][Target]]") }
        return vm.state.value.buffer
    }

    @Test
    fun wholeFileRoamNoteLongPressInsertsPickedLinkAtCursor() {
        val vm = open(EditRegion.WHOLE_FILE)
        val before = vm.state.value.buffer
        val cursor = before.indexOf("Intro body text.") + "Intro ".length
        val after = linkTargetViaPicker(vm, cursor)
        // Only the cursor position changed: the link is spliced in, nothing else moved.
        assertTrue(after, after == before.substring(0, cursor) + "[[file:target.org][Target]]" + before.substring(cursor))
    }

    @Test
    fun introEditorLongPressInsertsPickedLink() {
        val vm = open(EditRegion.INTRO)
        val before = vm.state.value.buffer
        val after = linkTargetViaPicker(vm, before.length)
        assertTrue(after, after == before + "[[file:target.org][Target]]")
    }

    @Test
    fun prefaceEditorLongPressOpensPicker() {
        val vm = open(EditRegion.PREFACE)
        val before = vm.state.value.buffer
        val after = linkTargetViaPicker(vm, before.length)
        assertTrue(after, after == before + "[[file:target.org][Target]]")
    }

    /** Open the capture editor on [template], which targets `trips/`, and return its body text reader. */
    private fun openCapture(template: CaptureTemplate): () -> String {
        val env = RobolectricScreenTestEnv(vaultFiles = vault).also { this.env = it }
        env.fakeSettings.update { it.copy(vaults = localVaults("content://grove-test-vault"), orgRoamFolder = "") }
        runBlocking { env.templatesRepository.save(listOf(template)) }
        val vm = env.captureViewModel()
        composeRule.runOnUiThread { WindowCompat.setDecorFitsSystemWindows(composeRule.activity.window, false) }
        composeRule.setGroveContent {
            CaptureEditorScreen(templateId = template.id, onClose = {}, onSaved = {}, viewModel = vm)
        }
        composeRule.waitUntilRealTime { composeRule.onAllNodesWithTag("capture_body_field").fetchSemanticsNodes().isNotEmpty() }
        showKeyboard()
        composeRule.waitForIdle()
        return {
            composeRule.onNodeWithTag("capture_body_field").fetchSemanticsNode().config[SemanticsProperties.EditableText].text
        }
    }

    private fun captureInsertsPickedLink(template: CaptureTemplate, cursorAfter: String) {
        val body = openCapture(template)
        val before = body()
        val cursor = before.indexOf(cursorAfter) + cursorAfter.length
        composeRule.onNodeWithTag("capture_body_field").performTextInputSelection(TextRange(cursor))
        composeRule.onNodeWithText("[[]]").performTouchInput { longClick() }
        composeRule.waitUntilRealTime { composeRule.onAllNodesWithText("target").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithText("target").performClick()
        composeRule.waitUntilRealTime { composeRule.onAllNodesWithText("Link to this file").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithText("Link to this file").performClick()
        composeRule.waitUntilRealTime { body() != before }
        // Relative to the file the entry is saved in, not to the vault root.
        assertEquals(before.substring(0, cursor) + "[[file:../target.org][Target]]" + before.substring(cursor), body())
    }

    @Test
    fun captureEditorLongPressInsertsLinkRelativeToTheTargetFile() = captureInsertsPickedLink(
        CaptureTemplate(
            id = "plain", name = "Trip", targetFile = "trips/log.org", location = TargetLocation.TopOfFile,
            template = "* See  today%?",
        ),
        cursorAfter = "See ",
    )

    @Test
    fun roamCaptureLongPressInsertsLinkRelativeToTheNodeFolder() = captureInsertsPickedLink(
        CaptureTemplate(
            id = "node", name = "Node", targetFile = "", location = TargetLocation.TopOfFile, template = "",
            kind = TemplateKind.ROAM_NODE, roamDirectory = "trips", newFileTemplate = "#+title: %?\n\nSee  today",
        ),
        cursorAfter = "See ",
    )
}
