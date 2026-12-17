package com.rrajath.grove.ui.capture

import com.rrajath.grove.settings.LinkedNotesSystem
import androidx.activity.ComponentActivity
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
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
import org.junit.Assert.assertTrue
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
    ) {
        composeRule.setGroveContent {
            CapturePickerSheet(
                onDismiss = onDismiss,
                onPickTemplate = onPickTemplate,
                onManage = {},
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

    private fun template(id: String, kind: TemplateKind) = CaptureTemplate(
        id = id, name = id, targetFile = "inbox.org", location = TargetLocation.TopOfFile,
        template = "* %?", kind = kind,
    )

    private fun awaitRows(count: Int) = composeRule.waitUntil(timeoutMillis = 5_000) {
        composeRule.onAllNodesWithTag("capture_template_row").fetchSemanticsNodes().size == count
    }

    /** The picker's tags and row names, top to bottom. */
    private fun sheetOrder(): List<String> =
        composeRule.onAllNodes(
            SemanticsMatcher("picker row or section header") { node ->
                node.config.getOrNull(SemanticsProperties.TestTag)
                    ?.let { it == "capture_template_row" || it.startsWith("capture_section_") } == true
            },
        ).fetchSemanticsNodes().sortedBy { it.positionInRoot.y }.map { node ->
            val tag = node.config[SemanticsProperties.TestTag]
            if (tag == "capture_template_row") {
                node.config[SemanticsProperties.Text][1].text // [0] is the monogram letter
            } else {
                tag
            }
        }

    @Test
    fun pickerGroupsTemplatesUnderOneHeaderPerKindInSectionOrder() {
        env.fakeSettings.update { it.copy(linkedNotesSystem = LinkedNotesSystem.ORG_ROAM, orgRoamFolder = "") }
        // Saved interleaved: the sheet must group them, keeping each kind's own order.
        runBlocking {
            env.templatesRepository.save(
                listOf(
                    template("Journal", TemplateKind.DAILY),
                    template("Note A", TemplateKind.PLAIN),
                    template("Person", TemplateKind.ROAM_NODE),
                    template("Note B", TemplateKind.PLAIN),
                ),
            )
        }
        picker()
        awaitRows(4)

        assertEquals(
            listOf(
                "capture_section_PLAIN", "Note A", "Note B",
                "capture_section_ROAM_NODE", "Person",
                "capture_section_DAILY", "Journal",
            ),
            sheetOrder(),
        )
        composeRule.onNodeWithText("ORG CAPTURE").assertIsDisplayed()
        composeRule.onNodeWithText("ROAM NODES").assertIsDisplayed()
        composeRule.onNodeWithText("DAILIES").assertIsDisplayed()
    }

    @Test
    fun pickerOpensExpandedWithEveryTemplateOnScreen() {
        // Nine rows are taller than Material3's half-screen partial-expand
        // anchor but fit the 891dp screen, so the last row is fully inside the
        // window only if the sheet opens all the way.
        val names = (1..9).map { "Template $it" }
        runBlocking { env.templatesRepository.save(names.map { template(it, TemplateKind.PLAIN) }) }
        picker()
        awaitRows(names.size)
        composeRule.waitForIdle()

        val screenBottom = with(composeRule.density) { 891.dp.toPx() }
        // Unclipped position + size: boundsInWindow is clipped, so an
        // off-screen row would still report a bottom at the window edge.
        val lastRow = composeRule.onAllNodesWithTag("capture_template_row").fetchSemanticsNodes()
            .single { it.config[SemanticsProperties.Text][1].text == "Template 9" }
        val lastRowBottom = lastRow.positionInWindow.y + lastRow.size.height
        assertTrue(
            "last row bottom $lastRowBottom is below the screen ($screenBottom)",
            lastRowBottom <= screenBottom,
        )
    }

    @Test
    fun pickerOmitsSectionsWithNoTemplates() {
        env.fakeSettings.update { it.copy(linkedNotesSystem = LinkedNotesSystem.ORG_ROAM, orgRoamFolder = "") }
        runBlocking {
            env.templatesRepository.save(
                listOf(template("Note A", TemplateKind.PLAIN), template("Journal", TemplateKind.DAILY)),
            )
        }
        picker()
        awaitRows(2)

        assertEquals(
            listOf("capture_section_PLAIN", "Note A", "capture_section_DAILY", "Journal"),
            sheetOrder(),
        )
    }

    @Test
    fun pickerShowsNoHeadersWhenOnlyOneKindIsOffered() {
        // Linked Notes off hides the Roam node, leaving only Org capture templates.
        env.fakeSettings.update { it.copy(linkedNotesSystem = LinkedNotesSystem.OFF) }
        runBlocking {
            env.templatesRepository.save(
                listOf(
                    template("Note A", TemplateKind.PLAIN),
                    template("Person", TemplateKind.ROAM_NODE),
                    template("Note B", TemplateKind.PLAIN),
                ),
            )
        }
        picker()
        awaitRows(2)

        assertEquals(listOf("Note A", "Note B"), sheetOrder())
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
    fun aDailiesCaptureWithNoDailiesLocationAsksForOneAndWritesNothing() {
        env.fakeSettings.update {
            it.copy(linkedNotesSystem = LinkedNotesSystem.ORG_ROAM, orgRoamFolder = "org-roam", orgRoamDailiesDirectory = null)
        }
        runBlocking {
            env.templatesRepository.save(
                listOf(
                    CaptureTemplate(
                        id = "journal", name = "Journal", targetFile = "", location = TargetLocation.BottomOfFile,
                        template = "", kind = TemplateKind.DAILY, filenamePattern = "%<%Y-%m-%d>",
                        newFileTemplate = "#+title: %date\n\n* %time %?",
                    ),
                ),
            )
        }
        val before = runBlocking { env.store.snapshot() }
        var closed = false
        editor("journal", onClose = { closed = true })

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("capture_dailies_location_not_set").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Pick a Dailies location in Settings › Linked Notes before capturing to Dailies.")
            .assertIsDisplayed()
        composeRule.onAllNodesWithTag("capture_body_field").assertCountEquals(0)

        composeRule.onNodeWithText("OK").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) { closed }
        assertEquals("no day file or folder is written", before, runBlocking { env.store.snapshot() })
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
