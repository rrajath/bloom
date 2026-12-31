package com.rrajath.grove.ui.screens.settings

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.screens.SettingsScreen
import com.rrajath.grove.ui.theme.GroveTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h4000dp")
class SettingsSearchRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var toggled: Boolean? = null
    private var opened: SettingSpec? = null

    private fun showHub() {
        val controls = mapOf<String, InlineControl>(
            SettingSpecs.NotesLineNumbers.id to InlineControl.Toggle({ it.showLineNumbers }) { toggled = it },
        )
        composeRule.setContent {
            GroveTheme {
                SettingsScreen(
                    onBack = {}, onOpenAppearance = {}, onOpenNotebooks = {}, onOpenCaptureTemplates = {},
                    onOpenSync = {}, onOpenNotes = {}, onOpenAgenda = {}, onOpenClocking = {}, onOpenWidget = {}, onOpenReminders = {},
                    onOpenLinkedNotes = {}, onOpenAttachments = {}, onOpenSharing = {}, onOpenBackup = {},
                    onOpenBugReport = {}, onOpenTips = {}, onOpenWhatsNew = {}, onOpenDeveloper = {},
                    settings = GroveSettings(showLineNumbers = false),
                    inlineControls = controls,
                    onOpenSetting = { opened = it },
                )
            }
        }
    }

    private fun search(text: String) {
        composeRule.onNode(hasSetTextAction().and(hasAnyAncestor(hasTestTag("settings_search_field")))).performTextInput(text)
        composeRule.waitForIdle()
    }

    private fun hasSetTextAction() = SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.SetText)

    @Test
    fun inlineToggleChangesTheValueWithoutNavigating() {
        showHub()
        search("LINE NUMBERS")
        val row = "settings_search_result:${SettingSpecs.NotesLineNumbers.id}"
        composeRule.onNodeWithTag(row).assertIsDisplayed()
        composeRule.onNode(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState).and(hasAnyAncestor(hasTestTag(row))),
        ).performClick()
        assertEquals(true, toggled)
        assertEquals(null, opened)
    }

    @Test
    fun tappingANavigateOnlyResultOpensItsSetting() {
        showHub()
        search("todo keywords")
        composeRule.onNodeWithTag("settings_search_result:${SettingSpecs.NotesTodoKeywords.id}").performClick()
        assertEquals(SettingSpecs.NotesTodoKeywords, opened)
    }

    @Test
    fun pageTitleMatchesEveryOneOfItsSettings() {
        showHub()
        search("widget")
        SettingSpecs.all.filter { it.page == SettingsPageId.WIDGET }.forEach {
            composeRule.onNodeWithTag("settings_search_result:${it.id}").assertExists()
        }
    }

    @Test
    fun columnsFindsTheWeekViewColumnsSettingAndOpensIt() {
        showHub()
        search("columns")
        composeRule.onNodeWithTag("settings_search_result:${SettingSpecs.AgendaCalendarWeekColumns.id}").performClick()
        assertEquals(SettingSpecs.AgendaCalendarWeekColumns, opened)
    }

    @Test
    fun linkedNotesFolderFindsTheFolderRowAndOpensIt() {
        showHub()
        search("linked notes folder")
        composeRule.onNodeWithTag("settings_search_result:${SettingSpecs.LinkedNotesFolder.id}").performClick()
        assertEquals(SettingSpecs.LinkedNotesFolder, opened)
    }

    @Test
    fun linkedNotesFindsTheFolder() {
        showHub()
        search("linked notes")
        composeRule.onNodeWithTag("settings_search_result:${SettingSpecs.LinkedNotesFolder.id}").assertExists()
    }

    @Test
    fun orgRoamListsNoSystemChoiceRow() {
        showHub()
        search("org-roam")
        composeRule.onNodeWithTag("settings_search_result:linkedNotes.system").assertDoesNotExist()
        assertTrue(SettingSpecs.all.none { it.id == "linkedNotes.system" })
    }

    @Test
    fun buttonFindsBothDockPickersAndOpensOne() {
        showHub()
        search("button")
        composeRule.onNodeWithTag("settings_search_result:${SettingSpecs.NotebooksDockLeft.id}").assertExists()
        composeRule.onNodeWithTag("settings_search_result:${SettingSpecs.NotebooksDockRight.id}").performClick()
        assertEquals(SettingSpecs.NotebooksDockRight, opened)
    }

    /** A hub row has no page to open: the result goes back to the hub and reveals it there. */
    @Test
    fun privacyResultReturnsToTheHubRowEveryTime() {
        showHub()
        repeat(2) {
            search("privacy")
            composeRule.onNodeWithTag("settings_search_result:about.privacyPolicy").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("settings_search_result:about.privacyPolicy").assertDoesNotExist()
            composeRule.onNodeWithTag("setting:about.privacyPolicy").assertIsDisplayed()
        }
        assertEquals(null, opened)
    }

    @Test
    fun plannedDatesFindsTheCalendarDoneToggle() {
        showHub()
        search("planned dates")
        composeRule.onNodeWithTag("settings_search_result:${SettingSpecs.AgendaCalendarShowDone.id}").assertExists()
    }

    @Test
    fun noMatchesSaysSo() {
        showHub()
        search("zzqx")
        composeRule.onNodeWithText("No settings match", substring = true).assertIsDisplayed()
    }

    @Test
    fun dailiesSearchListsOnlyTheLocationOnTheLinkedNotesPage() {
        // The day file name pattern and header moved to the first Dailies capture
        // template, so Linked Notes search must no longer offer them.
        showHub()
        search("dailies")
        val roamTags = composeRule.onAllNodes(
            SemanticsMatcher("search result on the Linked Notes page") { node ->
                node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("settings_search_result:linkedNotes.") == true
            },
        ).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }.toSet()
        assertEquals(setOf("settings_search_result:${SettingSpecs.LinkedNotesDailiesLocation.id}"), roamTags)
        for (removed in listOf("header template", "file name pattern")) {
            composeRule.onNode(hasSetTextAction().and(hasAnyAncestor(hasTestTag("settings_search_field"))))
                .performTextReplacement(removed)
            composeRule.waitForIdle()
            val hits = composeRule.onAllNodes(
                SemanticsMatcher("search result on the Linked Notes page") { node ->
                    node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("settings_search_result:linkedNotes.") == true
                },
            ).fetchSemanticsNodes()
            assertEquals("'$removed' still lists a Linked Notes setting", 0, hits.size)
        }
    }
}
