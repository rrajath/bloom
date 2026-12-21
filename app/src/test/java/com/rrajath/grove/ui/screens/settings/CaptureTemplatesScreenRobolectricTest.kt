package com.rrajath.grove.ui.screens.settings

import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.linkednotes.LinkedNotesFeatures
import com.rrajath.grove.attach.AttachConfig
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.foundation.layout.Column
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.capture.TemplateKind
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.capture.TemplateEditScreen
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.waitUntilRealTime
import com.rrajath.grove.ui.theme.GroveTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Settings > Capture Templates as sections (spec: capture-templates "Templates are listed
 * in sections by kind" and the scenarios after it), rendered over the real
 * [com.rrajath.grove.capture.TemplatesRepository] so moves and saves go through stored data.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h2400dp")
class CaptureTemplatesScreenRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val env = RobolectricScreenTestEnv(vaultFiles = emptyMap(), index = false)
    private val repo = env.templatesRepository

    @After
    fun tearDown() = env.close()

    private fun org(id: String, name: String) =
        CaptureTemplate(id, name, targetFile = "inbox.org", location = TargetLocation.BottomOfFile, template = "* %?")

    private fun roam(id: String, name: String) = CaptureTemplate(
        id, name, targetFile = "", location = TargetLocation.BottomOfFile, template = "",
        kind = TemplateKind.ROAM_NODE, filenamePattern = "%<%Y%m%d%H%M%S>-%(slug)", newFileTemplate = "#+title: %?",
    )

    private fun daily(id: String, name: String, pattern: String = "%<%Y-%m-%d>") = CaptureTemplate(
        id, name, targetFile = "", location = TargetLocation.BottomOfFile, template = "",
        kind = TemplateKind.DAILY, filenamePattern = pattern, newFileTemplate = "#+title: %date\n\n* %time %?",
    )

    private fun store(vararg templates: CaptureTemplate) = runBlocking {
        // The first upsert saves the built-in defaults too; clear them out so each test owns its list.
        templates.forEach { repo.upsert(it) }
        repo.templates.first().filter { t -> templates.none { it.id == t.id } }.forEach { repo.delete(it.id) }
    }

    private var settings by mutableStateOf(GroveSettings(orgRoamFolder = "", orgRoamDailiesDirectory = "daily"))
    private var addedKind: TemplateKind? = null

    /** Whether the linked notes folder is on disk; false is a folder not created yet. */
    private var folderOnDisk by mutableStateOf(true)

    /** What `GroveApp` passes the page: the features from the scope over [settings]. */
    private val linkedNotes: LinkedNotesFeatures
        get() = LinkedNotesFeatures.of(
            LinkedNotesScope.of(settings, folderExists = { folderOnDisk }, attach = AttachConfig.Default),
            settings,
        )

    /**
     * The list the page last composed with. The repository is backed by DataStore, which
     * emits on a real IO thread that [androidx.compose.ui.test.junit4.ComposeContentTestRule.waitForIdle]
     * doesn't wait for, so on a slow runner the page can still be showing the
     * `collectAsState` initial empty list (or the list before a move) when a test asserts.
     */
    private var shown: List<CaptureTemplate>? = null

    /** Waits, in wall-clock time, until the page shows exactly what is stored. */
    private fun awaitPageShowsStore() {
        composeRule.waitUntilRealTime { shown == runBlocking { repo.templates.first() } }
        composeRule.waitForIdle()
    }

    private fun show() {
        composeRule.setContent {
            GroveTheme {
                val templates by repo.templates.collectAsState(emptyList())
                SideEffect { shown = templates }
                val scope = rememberCoroutineScope()
                Column {
                    CaptureTemplatesContent(
                        settings = settings,
                        linkedNotes = linkedNotes,
                        templates = templates,
                        onEditTemplate = {},
                        onAddTemplate = { addedKind = it },
                        onMove = { id, delta -> scope.launch { repo.move(id, delta) } },
                        onDelete = { id -> scope.launch { repo.delete(id) } },
                        onSetCaptureNotification = {},
                    )
                }
            }
        }
        awaitPageShowsStore()
    }

    private fun row(kind: TemplateKind, id: String) = "template_row_${kind.name}_$id"

    private fun action(rowTag: String, glyph: String): SemanticsNodeInteraction =
        composeRule.onNode(hasText(glyph).and(hasClickAction()).and(hasAnyAncestor(hasTestTag(rowTag))))

    /** Row tags in on-screen order, so section placement and order are both checked. */
    private fun rowTags(): List<String> = composeRule.onAllNodes(
        SemanticsMatcher("template row") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("template_row_") == true },
    ).fetchSemanticsNodes().sortedBy { it.boundsInRoot.top }.map { it.config[SemanticsProperties.TestTag] }

    private fun sectionHeaderTop(kind: TemplateKind): Float =
        composeRule.onNodeWithTag("templates_add_${kind.name}").fetchSemanticsNode().boundsInRoot.top

    @Test
    fun mixedListPutsEachTemplateUnderItsSection() {
        // Stored out of section order on purpose: the page groups by kind, not storage.
        store(daily("journal", "Journal"), roam("lit", "Literature note"), org("todo", "TODO"))
        show()
        val orgTop = sectionHeaderTop(TemplateKind.PLAIN)
        val roamTop = sectionHeaderTop(TemplateKind.ROAM_NODE)
        val dailyTop = sectionHeaderTop(TemplateKind.DAILY)
        fun top(tag: String) = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top
        assertTrue(top(row(TemplateKind.PLAIN, "todo")) in orgTop..roamTop)
        assertTrue(top(row(TemplateKind.ROAM_NODE, "lit")) in roamTop..dailyTop)
        assertTrue(top(row(TemplateKind.DAILY, "journal")) > dailyTop)
        TemplateKind.entries.forEach { composeRule.onNodeWithTag("templates_add_${it.name}").assertIsDisplayed() }
    }

    @Test
    fun emptySectionShowsItsHeaderAndAddButton() {
        store(org("todo", "TODO"), daily("journal", "Journal"))
        show()
        composeRule.onNodeWithText("Roam nodes", ignoreCase = true).assertIsDisplayed()
        composeRule.onNodeWithTag("templates_add_ROAM_NODE").assertIsDisplayed()
        assertTrue(rowTags().none { it.startsWith("template_row_ROAM_NODE") })
    }

    @Test
    fun roamOffShowsOnlyOrgCaptureAndTurningItBackOnRestoresTheTemplate() {
        store(org("todo", "TODO"), roam("lit", "Literature note"), daily("journal", "Journal"))
        settings = GroveSettings(orgRoamFolder = null)
        show()
        assertEquals(listOf(row(TemplateKind.PLAIN, "todo")), rowTags())
        composeRule.onNodeWithTag("templates_add_ROAM_NODE").assertDoesNotExist()
        composeRule.onNodeWithTag("templates_add_DAILY").assertDoesNotExist()
        // Hidden, not deleted.
        assertEquals(3, runBlocking { repo.templates.first() }.size)

        settings = GroveSettings(orgRoamFolder = "", orgRoamDailiesDirectory = "daily")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(row(TemplateKind.ROAM_NODE, "lit")).assertIsDisplayed()
        composeRule.onNodeWithTag(row(TemplateKind.ROAM_NODE, "lit")).assert(hasText("Literature note"))
    }

    @Test
    fun noFolderPickedShowsOnlyOrgCapture() {
        store(org("todo", "TODO"), roam("lit", "Literature note"), daily("journal", "Journal"))
        settings = GroveSettings(orgRoamFolder = null)
        show()
        assertOnlyOrgCaptureShown()
    }

    @Test
    fun folderNotOnDiskYetStillShowsNodeAndDailiesSections() {
        store(org("todo", "TODO"), roam("lit", "Literature note"), daily("journal", "Journal"))
        settings = GroveSettings(orgRoamFolder = "custom", orgRoamDailiesDirectory = "daily")
        folderOnDisk = false
        show()
        composeRule.onNodeWithTag(row(TemplateKind.PLAIN, "todo")).assertIsDisplayed()
        composeRule.onNodeWithTag(row(TemplateKind.ROAM_NODE, "lit")).assertIsDisplayed()
        composeRule.onNodeWithTag(row(TemplateKind.DAILY, "journal")).assertIsDisplayed()
    }

    @Test
    fun folderPickedWithoutDailiesLocationShowsRoamNodesButNotDailies() {
        store(org("todo", "TODO"), roam("lit", "Literature note"), daily("journal", "Journal"))
        settings = GroveSettings(orgRoamFolder = "org-roam", orgRoamDailiesDirectory = null)
        show()
        assertEquals(listOf(row(TemplateKind.PLAIN, "todo"), row(TemplateKind.ROAM_NODE, "lit")), rowTags())
        composeRule.onNodeWithTag("templates_add_ROAM_NODE").assertIsDisplayed()
        composeRule.onNodeWithTag("templates_add_DAILY").assertDoesNotExist()
        // Hidden, not deleted.
        assertEquals(3, runBlocking { repo.templates.first() }.size)

        settings = settings.copy(orgRoamDailiesDirectory = "daily")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(row(TemplateKind.DAILY, "journal")).assertIsDisplayed()
    }

    private fun assertOnlyOrgCaptureShown() {
        assertEquals(listOf(row(TemplateKind.PLAIN, "todo")), rowTags())
        composeRule.onNodeWithTag("templates_add_ROAM_NODE").assertDoesNotExist()
        composeRule.onNodeWithTag("templates_add_DAILY").assertDoesNotExist()
        assertEquals(3, runBlocking { repo.templates.first() }.size)
    }

    @Test
    fun notificationToggleIsTheLastGroupAndThereIsNoNewTemplateRow() {
        store(org("todo", "TODO"), roam("lit", "Literature note"), daily("journal", "Journal"))
        show()
        val toggle = composeRule.onNodeWithTag(SettingSpecs.TemplatesNotification.testTag).fetchSemanticsNode().boundsInRoot
        val lastRow = composeRule.onNodeWithTag(row(TemplateKind.DAILY, "journal")).fetchSemanticsNode().boundsInRoot
        assertTrue("the notification group must come after every section", toggle.top > lastRow.bottom)
        assertEquals(0, composeRule.onAllNodesWithText("New template", substring = true).fetchSemanticsNodes().size)
    }

    @Test
    fun lastOrgTemplateCannotMoveDownEvenWithARoamTemplateAfterItInStorage() {
        store(org("todo", "TODO"), org("checklist", "Checklist"), roam("lit", "Literature note"))
        show()
        action(row(TemplateKind.PLAIN, "checklist"), "↓").assertIsNotEnabled()
        action(row(TemplateKind.PLAIN, "checklist"), "↑").assertIsEnabled()
        action(row(TemplateKind.PLAIN, "todo"), "↑").assertIsNotEnabled()
        action(row(TemplateKind.ROAM_NODE, "lit"), "↑").assertIsNotEnabled()
    }

    @Test
    fun movingStandupUpSwapsOnlyTheDailiesPair() {
        store(org("todo", "TODO"), daily("journal", "Journal"), roam("lit", "Literature note"), daily("standup", "Standup"))
        show()
        action(row(TemplateKind.DAILY, "standup"), "↑").performClick()
        composeRule.waitUntilRealTime { runBlocking { repo.templates.first() }.map { it.id } != listOf("todo", "journal", "lit", "standup") }
        // Stored order: the two Dailies templates traded places, the rest stayed put.
        assertEquals(listOf("todo", "standup", "lit", "journal"), runBlocking { repo.templates.first() }.map { it.id })
        awaitPageShowsStore()
        assertEquals(
            listOf(row(TemplateKind.DAILY, "standup"), row(TemplateKind.DAILY, "journal")),
            rowTags().filter { it.startsWith("template_row_DAILY") },
        )
    }

    @Test
    fun eachAddButtonAsksForItsSectionsKind() {
        store(org("todo", "TODO"))
        show()
        TemplateKind.entries.forEach { kind ->
            composeRule.onNodeWithTag("templates_add_${kind.name}").performClick()
            assertEquals(kind, addedKind)
        }
    }

    @Test
    fun secondDailiesTemplateWithAnotherPatternWarnsOnItsRow() {
        store(daily("journal", "Journal"), daily("log", "Log", pattern = "%<%Y%m%d>"))
        show()
        val warning = "The Dailies screen won't show this template's files"
        // A row merges its texts into the tagged node.
        composeRule.onNodeWithTag(row(TemplateKind.DAILY, "log")).assert(hasText(warning, substring = true))
        composeRule.onNodeWithTag(row(TemplateKind.DAILY, "journal")).assert(!hasText(warning, substring = true))
    }

    @Test
    fun dailiesAddThenSaveLandsUnderDailiesAndTheEditorHasNoTypeControl() {
        store(org("todo", "TODO"))
        env.fakeSettings.update { it.copy(orgRoamFolder = "") }
        val vm = env.templatesViewModel()
        var editing by mutableStateOf<TemplateKind?>(null)
        composeRule.setContent {
            GroveTheme {
                val kind = editing
                if (kind != null) {
                    TemplateEditScreen(templateId = "new", newKind = kind, onBack = { editing = null }, viewModel = vm)
                } else {
                    val templates by repo.templates.collectAsState(emptyList())
                    SideEffect { shown = templates }
                    Column {
                        CaptureTemplatesContent(
                            settings = settings, linkedNotes = linkedNotes, templates = templates, onEditTemplate = {},
                            onAddTemplate = { editing = it }, onMove = { _, _ -> }, onDelete = {},
                            onSetCaptureNotification = {},
                        )
                    }
                }
            }
        }
        composeRule.onNodeWithTag("templates_add_DAILY").performClick()
        composeRule.waitForIdle()
        // No kind switch: neither the old "Type" label nor any org-only field.
        composeRule.onNodeWithText("Type").assertDoesNotExist()
        composeRule.onNodeWithText("Target file", ignoreCase = true).assertDoesNotExist()
        composeRule.onNodeWithTag("template_dailies_folder").assertExists()

        composeRule.onNodeWithTag("template_name").performTextInput("Standup")
        composeRule.onNodeWithTag("template_save").performClick()
        composeRule.waitUntilRealTime { runBlocking { repo.templates.first() }.any { it.name == "Standup" } }

        val saved = runBlocking { repo.templates.first() }.single { it.name == "Standup" }
        assertEquals(TemplateKind.DAILY, saved.kind)
        assertEquals("%<%Y-%m-%d>", saved.filenamePattern)
        awaitPageShowsStore()
        composeRule.onNodeWithTag(row(TemplateKind.DAILY, saved.id)).assertIsDisplayed()
    }
}
