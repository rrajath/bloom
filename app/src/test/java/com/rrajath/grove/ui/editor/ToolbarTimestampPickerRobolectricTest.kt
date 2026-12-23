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
import com.rrajath.grove.org.OrgTimestamp
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.testing.localVaults
import com.rrajath.grove.ui.capture.CaptureEditorScreen
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.support.waitUntilRealTime
import java.time.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * RR-327: long-pressing the toolbar clock button opens the Insert Timestamp picker
 * in every editor, not only the heading editor and Dailies. Capture and the
 * [EditRegionScreen] editors (whole file, Intro, preface) used to leave the
 * long-press unwired, so it inserted a date+time stamp with no picker.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class ToolbarTimestampPickerRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val vault = mapOf(
        "note.org" to ":PROPERTIES:\n:ID: note-id\n:END:\n#+title: Note\n\nIntro body text.\n* Heading\n",
    )

    private var env: RobolectricScreenTestEnv? = null

    @After
    fun tearDown() {
        env?.close()
    }

    /** Robolectric has no IME; report one through the window insets so the toolbar shows. */
    private fun showKeyboard() {
        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 300))
                .setVisible(WindowInsetsCompat.Type.ime(), true)
                .build()
            ViewCompat.dispatchApplyWindowInsets(composeRule.activity.window.decorView, insets)
        }
        composeRule.waitForIdle()
    }

    private fun openRegion(region: EditRegion): EditorViewModel {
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
        return vm
    }

    /** Long-press the clock, confirm the picker's default (today, inactive), and wait for it to close. */
    private fun insertViaPicker() {
        composeRule.onNodeWithText("◷").performTouchInput { longClick() }
        composeRule.waitForIdle()
        assertTrue(
            "long-press on the clock must open the Insert Timestamp picker",
            composeRule.onAllNodesWithText("Apply date").fetchSemanticsNodes().isNotEmpty(),
        )
        composeRule.onNodeWithText("Apply date").performClick()
        composeRule.waitUntilRealTime { composeRule.onAllNodesWithText("Apply date").fetchSemanticsNodes().isEmpty() }
    }

    /** The picker's stamp for today, minus the time (which depends on the clock). */
    private val todayPrefix = OrgTimestamp(LocalDate.now(), active = false).format().removeSuffix("]")

    /** Only the cursor position changed: one stamp for today was spliced in, nothing else moved. */
    private fun assertStampSplicedAt(before: String, after: String, cursor: Int) {
        assertEquals(after, before.substring(0, cursor), after.substring(0, cursor))
        val tail = before.substring(cursor)
        assertTrue(after, after.endsWith(tail))
        val inserted = after.substring(cursor, after.length - tail.length)
        assertTrue(inserted, inserted.startsWith(todayPrefix) && inserted.endsWith("]"))
    }

    private fun regionInsertsPickedStamp(region: EditRegion) {
        val vm = openRegion(region)
        val before = vm.state.value.buffer
        val cursor = before.length
        composeRule.onNode(hasSetTextAction()).performTextInputSelection(TextRange(cursor))
        insertViaPicker()
        composeRule.waitUntilRealTime { vm.state.value.buffer != before }
        assertStampSplicedAt(before, vm.state.value.buffer, cursor)
    }

    @Test
    fun wholeFileEditorLongPressOpensPicker() = regionInsertsPickedStamp(EditRegion.WHOLE_FILE)

    @Test
    fun introEditorLongPressOpensPicker() = regionInsertsPickedStamp(EditRegion.INTRO)

    @Test
    fun prefaceEditorLongPressOpensPicker() = regionInsertsPickedStamp(EditRegion.PREFACE)

    @Test
    fun captureEditorLongPressOpensPicker() {
        val env = RobolectricScreenTestEnv().also { this.env = it }
        env.fakeSettings.update { it.copy(vaults = localVaults("content://grove-test-vault")) }
        val vm = env.captureViewModel()
        composeRule.runOnUiThread { WindowCompat.setDecorFitsSystemWindows(composeRule.activity.window, false) }
        composeRule.setGroveContent {
            CaptureEditorScreen(templateId = "builtin-quick-note", onClose = {}, onSaved = {}, viewModel = vm)
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("capture_body_field").fetchSemanticsNodes().isNotEmpty()
        }
        showKeyboard()
        fun body() = composeRule.onNodeWithTag("capture_body_field").fetchSemanticsNode()
            .config[SemanticsProperties.EditableText].text
        val before = body()
        // The stamp lands at the field's cursor: the template's %? position.
        val cursor = composeRule.onNodeWithTag("capture_body_field").fetchSemanticsNode()
            .config[SemanticsProperties.TextSelectionRange].start
        insertViaPicker()
        assertStampSplicedAt(before, body(), cursor)
    }
}
