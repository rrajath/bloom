package com.rrajath.grove.ui.screens.settings

import android.content.Intent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.AppDispatchers
import com.rrajath.grove.R
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.AppViewModel
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.waitUntilRealTime
import com.rrajath.grove.ui.theme.GroveTheme
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * Settings › Notebooks › Ignore list (`vault-ignore-rules`: ".orgzlyignore lines shown
 * read-only", "status reflects the vault now", "Settings explains saves to ignored files").
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h2000dp")
class SettingsNotebooksIgnoreListRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var env: RobolectricScreenTestEnv? = null
    private var vm: AppViewModel? = null

    @After
    fun tearDown() {
        vm?.viewModelScope?.cancel()
        env?.close()
    }

    private fun show(settings: GroveSettings) {
        composeRule.setContent {
            GroveTheme {
                SettingsNotebooksScreen(
                    settings = settings,
                    onBack = {},
                    onSetShowNotebookFileIcons = {},
                    onSetFlattenNotebookFolders = {},
                    onSetNotebookDisplayNameMode = {},
                    onSetNotebookSortKey = {},
                    onSetNotebookSortAscending = {},
                    onSetIgnoreList = {},
                )
            }
        }
        composeRule.waitForIdle()
    }

    /** A node with no text-editing action: the read-only block can't be typed into. */
    private val notEditable = SemanticsMatcher.keyNotDefined(SemanticsActions.SetText)

    @Test
    fun `file present shows its lines read-only above Bloom's editable lines`() {
        show(GroveSettings(orgzlyIgnoreText = "*\n!todos.org\n", orgzlyIgnoreReadAt = 1L, ignoreList = "drafts"))

        composeRule.onNodeWithTag(IGNORE_FILE_LINES_TAG).performScrollTo()
            .assertTextEquals("*\n!todos.org")
        composeRule.onNode(hasTestTag(IGNORE_FILE_LINES_TAG) and notEditable).assertExists()
        composeRule.onNodeWithText("From .orgzlyignore").assertExists()
        composeRule.onNodeWithText("As read at the last sync. To change these lines, edit .orgzlyignore in your vault.")
            .assertExists()
        composeRule.onNodeWithTag(IGNORE_LIST_FIELD_TAG).assertTextEquals("drafts")
        composeRule.onNodeWithText("No .orgzlyignore", substring = true).assertDoesNotExist()
        // File lines sit above the field.
        val lines = composeRule.onNodeWithTag(IGNORE_FILE_LINES_TAG).fetchSemanticsNode().boundsInRoot
        val field = composeRule.onNodeWithTag(IGNORE_LIST_FIELD_TAG).fetchSemanticsNode().boundsInRoot
        assert(lines.bottom <= field.top) { "lines $lines should be above field $field" }
    }

    @Test
    fun `the info button opens the help with the examples and a link to the gitignore docs`() {
        show(GroveSettings())
        composeRule.onNodeWithTag(IGNORE_HELP_DIALOG_TAG).assertDoesNotExist()
        composeRule.onNodeWithContentDescription("How ignore rules work").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(IGNORE_HELP_DIALOG_TAG).assertExists()
        // Folder, root-only file, folder-only, wildcard, `**`, the whitelist recipe and the excluded-folder limit.
        for (pattern in listOf(
            "archive", "/scratch.org", "drafts/", "*.bak", "projects/**/*.org",
            "*\n!*/\n!todos.org", "archive\n!archive/keep.org", "archive/*\n!archive/keep.org",
        )) {
            composeRule.onNode(hasText(pattern, substring = false) and hasAnyAncestor(hasTestTag(IGNORE_HELP_DIALOG_TAG)))
                .assertExists()
        }
        composeRule.onNodeWithText("When several lines match a file, the last one wins", substring = true).assertExists()

        composeRule.onNodeWithTag(IGNORE_HELP_LINK_TAG).performScrollTo().performClick()
        val started = Shadows.shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>()).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals("https://git-scm.com/docs/gitignore#_pattern_format", started.dataString)

        composeRule.onNodeWithText("Done").performClick()
        composeRule.onNodeWithTag(IGNORE_HELP_DIALOG_TAG).assertDoesNotExist()
    }

    @Test
    fun `file absent says so and shows no read-only block`() {
        show(GroveSettings(orgzlyIgnoreText = null, orgzlyIgnoreReadAt = 1L, ignoreList = "drafts"))

        composeRule.onNodeWithText("No .orgzlyignore in your vault. Only the lines below apply.").performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag(IGNORE_FILE_LINES_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(IGNORE_LIST_FIELD_TAG).assertTextEquals("drafts")
    }

    @Test
    fun `an empty file and a vault not yet synced each get their own status`() {
        var settings by mutableStateOf(GroveSettings(orgzlyIgnoreText = "", orgzlyIgnoreReadAt = 1L))
        composeRule.setContent {
            GroveTheme {
                SettingsNotebooksScreen(
                    settings = settings, onBack = {}, onSetShowNotebookFileIcons = {}, onSetFlattenNotebookFolders = {},
                    onSetNotebookDisplayNameMode = {}, onSetNotebookSortKey = {}, onSetNotebookSortAscending = {},
                    onSetIgnoreList = {},
                )
            }
        }
        composeRule.onNodeWithText("Your vault's .orgzlyignore is empty.").assertExists()
        composeRule.onNodeWithTag(IGNORE_FILE_LINES_TAG).assertDoesNotExist()

        settings = GroveSettings(orgzlyIgnoreText = null, orgzlyIgnoreReadAt = null)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Looks for .orgzlyignore in your vault at the next sync.").assertExists()

        // File added after install: the next sync caches it and the section follows.
        settings = GroveSettings(orgzlyIgnoreText = "archive\n", orgzlyIgnoreReadAt = 2L)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(IGNORE_FILE_LINES_TAG).assertTextEquals("archive")
        composeRule.onNodeWithText("Looks for .orgzlyignore", substring = true).assertDoesNotExist()
    }

    @Test
    fun `the section says saves still go to ignored files`() {
        show(GroveSettings())
        val env = RobolectricScreenTestEnv(index = false).also { this.env = it }
        val app = env.app
        composeRule.onNodeWithText(
            app.getString(R.string.settings_notebooks_ignore_saves_note, app.getString(R.string.app_name)),
        )
            .performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `editing Bloom's lines changes only Bloom's list and leaves orgzlyignore untouched on disk`() {
        val fileText = "*\n!todos.org\n"
        val env = RobolectricScreenTestEnv(vaultFiles = mapOf(".orgzlyignore" to fileText, "todos.org" to "* TODO a\n"), index = false)
            .also { this.env = it }
        val before = runBlocking { env.store.stat(".orgzlyignore") }
        runBlocking {
            env.settingsRepository.setIgnoreList("drafts")
            env.settingsRepository.setOrgzlyIgnoreCache(fileText, readAt = 1L)
            env.settingsRepository.settings.first { it.orgzlyIgnoreText == fileText && it.ignoreList == "drafts" }
        }
        val vm = AppViewModel(
            settingsRepository = env.settingsRepository,
            searchRepository = env.searchRepository,
            favoritesRepository = env.favoritesRepository,
            database = env.database,
            sync = env.sync,
            vaultFlow = env.vaultFlow,
            dispatchers = AppDispatchers(),
            app = env.app,
            clockService = env.clockService,
            templatesRepository = env.templatesRepository,
        ).also { this.vm = it }

        var showPage by mutableStateOf(true)
        composeRule.setContent {
            GroveTheme {
                val settings by env.settingsRepository.settings.collectAsState(initial = runBlocking { env.settingsRepository.current() })
                if (showPage) {
                    SettingsNotebooksScreen(
                        settings = settings, onBack = {}, onSetShowNotebookFileIcons = {}, onSetFlattenNotebookFolders = {},
                        onSetNotebookDisplayNameMode = {}, onSetNotebookSortKey = {}, onSetNotebookSortAscending = {},
                        onSetIgnoreList = vm::setIgnoreList,
                    )
                }
            }
        }
        composeRule.onNodeWithTag(IGNORE_LIST_FIELD_TAG).performScrollTo().performTextReplacement("drafts\n!inbox.org")
        composeRule.waitForIdle()
        // Leaving the page commits the edit, as the back gesture does.
        showPage = false
        // setIgnoreList writes the list, then asks for the clear-and-resync: wait for the last step.
        composeRule.waitUntilRealTime { env.sync.clearAndResyncRequests.isNotEmpty() }

        val after = runBlocking { env.settingsRepository.current() }
        assertEquals("drafts\n!inbox.org", after.ignoreList)
        assertEquals("the cached file lines are not Bloom's to change", fileText, after.orgzlyIgnoreText)
        assertEquals(fileText, runBlocking { env.store.read(".orgzlyignore") })
        assertEquals("the file was never rewritten", before, runBlocking { env.store.stat(".orgzlyignore") })
        assertEquals(listOf("ignore list applied"), env.sync.clearAndResyncRequests)
    }
}
