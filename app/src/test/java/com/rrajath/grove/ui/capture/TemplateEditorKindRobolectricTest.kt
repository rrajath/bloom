package com.rrajath.grove.ui.capture

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.LayoutDirection
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.capture.TemplateKind
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.waitUntilRealTime
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.theme.GroveTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * The template editor for each kind (spec: capture-templates "Add button fixes the template
 * kind", "Dailies template defaults", "Dailies file name pattern rules", "Mismatched Dailies
 * pattern warns"), and the Save button lining up with the content inset in LTR and RTL.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h2400dp")
class TemplateEditorKindRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val env = RobolectricScreenTestEnv(vaultFiles = emptyMap(), index = false)
    private val vm by lazy { env.templatesViewModel() }

    @After
    fun tearDown() = env.close()

    private val journal = CaptureTemplate(
        "journal", "Journal", targetFile = "", location = TargetLocation.BottomOfFile, template = "",
        kind = TemplateKind.DAILY, filenamePattern = "%<%Y-%m-%d>", newFileTemplate = "#+title: %date\n\n* %time %?",
    )

    private val literature = CaptureTemplate(
        "lit", "Literature note", targetFile = "", location = TargetLocation.BottomOfFile, template = "",
        kind = TemplateKind.ROAM_NODE, roamDirectory = "roam", filenamePattern = "%(slug)", newFileTemplate = "#+title: %?",
    )

    private fun open(
        templateId: String = "new",
        kind: TemplateKind = TemplateKind.PLAIN,
        dailiesDirectory: String = "",
    ) {
        // Load the stored list before composing, so an existing template opens filled in.
        val stored = runBlocking { env.templatesRepository.templates.first() }
        composeRule.setContent {
            GroveTheme {
                TemplateEditScreen(
                    templateId = templateId, newKind = kind, dailiesDirectory = dailiesDirectory,
                    onBack = {}, viewModel = vm,
                )
            }
        }
        composeRule.waitForIdle()
        // The ViewModel reads the list again on a real IO thread that waitForIdle doesn't wait
        // for; until then the screen shows a blank new template.
        stored.find { it.id == templateId }?.let { existing ->
            composeRule.waitUntilRealTime {
                composeRule.onAllNodesWithText(existing.name).fetchSemanticsNodes().isNotEmpty()
            }
        }
    }

    @Test
    fun orgAddShowsTargetFieldsAndNoTypeControl() {
        open(kind = TemplateKind.PLAIN)
        composeRule.onNodeWithText("Target file", ignoreCase = true).assertExists()
        composeRule.onNodeWithText("Insert at", ignoreCase = true).assertExists()
        composeRule.onNodeWithText("Type").assertDoesNotExist()
    }

    @Test
    fun editingARoamNodeKeepsTheRoamFieldsWithNoWayToSwitch() {
        runBlocking { env.templatesRepository.upsert(literature) }
        open(templateId = "lit")
        composeRule.onNodeWithTag("template_filename_pattern").assert(hasText("%(slug)"))
        composeRule.onNodeWithText("Target file", ignoreCase = true).assertDoesNotExist()
        composeRule.onNodeWithText("Type").assertDoesNotExist()
    }

    @Test
    fun newDailiesTemplateShowsTheSettingsFolderReadOnlyAndTheDefaultPattern() {
        open(kind = TemplateKind.DAILY, dailiesDirectory = "org-roam/dailies")
        composeRule.onNodeWithTag("template_dailies_folder").assertTextContains("org-roam/dailies").assertIsNotEnabled()
        composeRule.onNodeWithText("Settings › Linked Notes › Dailies location", substring = true).assertExists()
        composeRule.onNodeWithText("first template in the Dailies section", substring = true).assertExists()
        composeRule.onNodeWithTag("template_filename_pattern").assert(hasText("%<%Y-%m-%d>"))
    }

    @Test
    fun eachBrokenDailiesPatternShowsAnErrorAndDisablesSave() {
        open(kind = TemplateKind.DAILY)
        composeRule.onNodeWithTag("template_name").performTextInput("Standup")
        composeRule.onNodeWithTag("template_save").assertIsEnabled()
        for (bad in listOf("%<%Y-%m>", "%<%Y-%m-%d>-%(slug)", "%<%Y-%m-%d-%H>")) {
            composeRule.onNodeWithTag("template_filename_pattern").performTextReplacement(bad)
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("template_save").assertIsNotEnabled()
            // The error is the field's supporting text, merged into the field node.
            val field = composeRule.onNodeWithTag("template_filename_pattern").fetchSemanticsNode()
            val texts = field.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }
            assertEquals("no error under '$bad'", true, texts.size > 1)
        }
        composeRule.onNodeWithTag("template_filename_pattern").performTextReplacement("%<%Y%m%d>")
        composeRule.onNodeWithTag("template_save").assertIsEnabled()
    }

    @Test
    fun secondDailiesTemplateWithAnotherPatternWarnsButStillSaves() {
        runBlocking { env.templatesRepository.upsert(journal) }
        open(kind = TemplateKind.DAILY)
        composeRule.onNodeWithTag("template_name").performTextInput("Log")
        composeRule.onNodeWithTag("template_dailies_mismatch").assertDoesNotExist()
        composeRule.onNodeWithTag("template_filename_pattern").performTextReplacement("%<%Y%m%d>")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("template_dailies_mismatch").assertExists()
        composeRule.onNodeWithTag("template_save").assertIsEnabled()
    }

    /** The file name pattern field's text and cursor, as the screen holds them. */
    private fun patternField(): Pair<String, TextRange> {
        val node = composeRule.onNodeWithTag("template_filename_pattern").fetchSemanticsNode()
        val text = node.config[SemanticsProperties.EditableText].text
        return text to node.config[SemanticsProperties.TextSelectionRange]
    }

    private fun tapChipAtCursor(cursor: Int, chip: String) {
        composeRule.onNodeWithTag("template_filename_pattern").performTextInputSelection(TextRange(cursor))
        composeRule.waitForIdle()
        composeRule.onNodeWithText(chip).performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun roamPatternChipInsertsAtTheCursorAndPutsTheCursorAfterIt() {
        runBlocking { env.templatesRepository.upsert(literature.copy(filenamePattern = "ab")) }
        open(templateId = "lit")
        tapChipAtCursor(1, "%(slug)")
        assertEquals("a%(slug)b" to TextRange(8), patternField())
        // A second tap continues from where the first insert left the cursor.
        composeRule.onNodeWithText("%<%Y-%m-%d>").performClick()
        composeRule.waitForIdle()
        assertEquals("a%(slug)%<%Y-%m-%d>b" to TextRange(19), patternField())
    }

    @Test
    fun dailiesPatternChipInsertsAtTheCursorAndPutsTheCursorAfterIt() {
        runBlocking { env.templatesRepository.upsert(journal.copy(filenamePattern = "ab")) }
        open(templateId = "journal")
        tapChipAtCursor(2, "%<%Y%m%d>")
        assertEquals("ab%<%Y%m%d>" to TextRange(11), patternField())
    }

    @Test
    fun patternChipsHaveNoDashChip() {
        open(kind = TemplateKind.ROAM_NODE)
        composeRule.onNodeWithText("-").assertDoesNotExist()
    }

    @Test
    fun dailiesPatternChipsHaveNoDashChip() {
        open(kind = TemplateKind.DAILY)
        composeRule.onNodeWithText("-").assertDoesNotExist()
    }

    @Test
    fun dailiesTemplateSavesItsInsertAtAndEmptyLines() {
        runBlocking { env.templatesRepository.upsert(journal) }
        open(templateId = "journal")
        // Only the two file ends: a day file has no fixed heading to pick.
        composeRule.onNodeWithText("Under heading").assertDoesNotExist()
        composeRule.onNodeWithText("Date tree").assertDoesNotExist()
        composeRule.onNodeWithText("Top of file").performScrollTo().performClick()
        composeRule.onNodeWithTag("template_empty_before_plus").performScrollTo().performClick()
        repeat(2) { composeRule.onNodeWithTag("template_empty_after_plus").performClick() }
        composeRule.onNodeWithTag("template_save").performClick()

        // The save runs in viewModelScope and resumes on the main thread after each
        // DataStore step, so the main looper must keep turning until it lands. A
        // runBlocking { first { ... } } here would hold that thread and never return,
        // and waitUntil doesn't run the queued main-thread work either.
        fun stored() = runBlocking { env.templatesRepository.templates.first() }.single { it.id == "journal" }
        val deadline = System.nanoTime() + 5_000_000_000L
        while (stored().location != TargetLocation.TopOfFile) {
            check(System.nanoTime() < deadline) { "Save never landed: ${stored()}" }
            Thread.sleep(10) // lets the DataStore IO step finish
            composeRule.waitForIdle() // runs the save's main-thread continuation
        }
        val saved = stored()
        assertEquals(TargetLocation.TopOfFile, saved.location)
        assertEquals(1, saved.emptyLinesBefore)
        assertEquals(2, saved.emptyLinesAfter)
    }

    @Test
    fun saveEndEdgeLinesUpWithTheFieldsInLtrAndRtl() {
        var dir by mutableStateOf(LayoutDirection.Ltr)
        composeRule.setContent {
            GroveTheme {
                CompositionLocalProvider(LocalLayoutDirection provides dir) {
                    TemplateEditScreen(templateId = "new", onBack = {}, viewModel = vm)
                }
            }
        }
        for (direction in LayoutDirection.entries) {
            dir = direction
            composeRule.waitForIdle()
            val save = composeRule.onNodeWithTag("template_save").fetchSemanticsNode().boundsInRoot
            val name = composeRule.onNodeWithTag("template_name").fetchSemanticsNode().boundsInRoot
            val (saveEdge, fieldEdge) = if (direction == LayoutDirection.Ltr) save.right to name.right else save.left to name.left
            assertEquals("Save end edge vs field edge in $direction (px)", 0f, abs(saveEdge - fieldEdge), 1f)
        }
    }
}
