package com.rrajath.grove.ui.capture

import androidx.activity.ComponentActivity
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.capture.TemplateKind
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.support.waitUntilRealTime
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class CaptureScreenRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var env: RobolectricScreenTestEnv
    private val vm by lazy { env.captureViewModel() }

    @Before
    fun setUp() {
        env = RobolectricScreenTestEnv()
        env.fakeSettings.update { it.copy(vaultTreeUri = "content://grove-test-vault") }
    }

    @After
    fun tearDown() {
        env.close()
    }

    private fun picker(
        onPickTemplate: (CaptureTemplate) -> Unit = {},
        onDismiss: () -> Unit = {},
        onOpenAiCapture: () -> Unit = {},
    ) {
        composeRule.setGroveContent {
            CapturePickerSheet(
                onDismiss = onDismiss,
                onPickTemplate = onPickTemplate,
                onManage = {},
                onOpenAiCapture = onOpenAiCapture,
                viewModel = vm,
            )
        }
    }

    private fun editor(
        templateId: String,
        onClose: () -> Unit = {},
        onSaved: (String?) -> Unit = {},
    ) {
        composeRule.setGroveContent {
            CaptureEditorScreen(
                templateId = templateId,
                onClose = onClose,
                onSaved = onSaved,
                viewModel = vm,
            )
        }
    }

    @Test
    fun pickerListsOneRowPerTemplate() {
        picker()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("capture_template_row").fetchSemanticsNodes().size == 3
        }
        composeRule.onNodeWithText("Quick Note").assertIsDisplayed()
        composeRule.onNodeWithText("Journal Entry").assertIsDisplayed()
    }

    @Test
    fun tappingATemplateSelectsIt() {
        var picked: CaptureTemplate? = null
        picker(onPickTemplate = { picked = it })

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("capture_template_row").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Quick Note").performClick()

        composeRule.waitUntil(timeoutMillis = 3_000) { picked != null }
        assertEquals("Quick Note", picked?.name)
    }

    @Test
    fun tappingAiRowRequestsAiCapture() {
        var opened = false
        picker(onOpenAiCapture = { opened = true })

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("capture_ai_row").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("capture_ai_row").performClick()

        composeRule.waitUntil(timeoutMillis = 3_000) { opened }
    }

    @Test
    fun editorOpensWithTheExpandedTemplateBody() {
        editor("builtin-quick-note")
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("capture_body_field").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("capture_body_field").assertIsDisplayed()
        composeRule.onNodeWithTag("capture_save").assertIsDisplayed()
        composeRule.onNodeWithText("Quick Note").assertIsDisplayed()
    }

    @Test
    fun typingAHeadingAndSavingWritesToTheTargetFile() {
        var saved = false
        editor("builtin-quick-note", onSaved = { saved = true })

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("capture_body_field").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("capture_body_field").performTextInput("Buy milk")
        composeRule.onNodeWithTag("capture_save").performClick()

        composeRule.waitUntilRealTime(timeoutMillis = 5_000) { saved }
        composeRule.waitUntilRealTime(timeoutMillis = 5_000) {
            runBlocking { env.store.read("inbox.org") }.contains("Buy milk")
        }
    }

    @Test
    fun systemBackWithUnsavedTextSavesAndCloses() {
        var saved = false
        var closed = false
        editor("builtin-quick-note", onClose = { closed = true }, onSaved = { saved = true })
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("capture_body_field").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("capture_body_field").performTextInput("Buy milk")

        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }

        composeRule.waitUntilRealTime(timeoutMillis = 5_000) { saved }
        assertFalse(closed)
        assertEquals(0, composeRule.onAllNodesWithText("Discard note?").fetchSemanticsNodes().size)
        composeRule.waitUntilRealTime(timeoutMillis = 5_000) {
            runBlocking { env.store.read("inbox.org") }.contains("Buy milk")
        }
    }

    @Test
    fun systemBackAfterAutosaveClosesWithoutAsking() {
        var saved = false
        var closed = false
        editor("builtin-quick-note", onClose = { closed = true }, onSaved = { saved = true })
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("capture_body_field").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("capture_body_field").performTextInput("Buy milk")
        // The idle autosave fires after a 5s pause.
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runBlocking { env.store.read("inbox.org") }.contains("Buy milk")
        }
        composeRule.waitForIdle()

        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }

        composeRule.waitUntil(timeoutMillis = 3_000) { closed }
        assertFalse(saved)
        assertEquals(0, composeRule.onAllNodesWithText("Discard note?").fetchSemanticsNodes().size)
        assert(runBlocking { env.store.read("inbox.org") }.contains("Buy milk"))
    }

    @Test
    fun systemBackWithNoChangesClosesStraightAway() {
        var closed = false
        editor("builtin-quick-note", onClose = { closed = true })
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("capture_body_field").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitUntil(timeoutMillis = 3_000) { closed }
    }

    @Test
    fun savingABlankHeadingIsBlocked() {
        var saved = false
        editor("builtin-quick-note", onSaved = { saved = true })

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("capture_save").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("capture_save").performClick()

        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithTag("capture_body_field").fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithText("Add a heading").fetchSemanticsNodes().isNotEmpty()
        }
        assertFalse(saved)
    }

    @Test
    fun roamCaptureReadModeRendersHeadlinelessDraftAndHidesHamburger() {
        val roamTemplateId = "test-roam-node"
        runBlocking {
            env.templatesRepository.upsert(
                CaptureTemplate(
                    id = roamTemplateId,
                    name = "Roam Node",
                    targetFile = "",
                    location = TargetLocation.BottomOfFile,
                    template = "",
                    kind = TemplateKind.ROAM_NODE,
                ),
            )
        }
        editor(roamTemplateId)

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("capture_body_field").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithText("☰").assertCountEquals(0)

        composeRule.onNodeWithTag("capture_body_field").performTextInput("My roam title")
        composeRule.onNodeWithTag("read_edit_toggle").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("My roam title", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
