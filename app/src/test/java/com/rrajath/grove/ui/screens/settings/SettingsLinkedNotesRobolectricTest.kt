package com.rrajath.grove.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.linkednotes.LinkedNotesState
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.LinkedNotesSystem
import com.rrajath.grove.settings.SettingsRepository
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import com.rrajath.grove.ui.theme.GroveTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
 * Settings › Linked Notes: what each state shows (Off, Org-roam with no folder, a folder
 * picked, a missing folder), the pick-only folder field, and the change-folder
 * confirmation. The page is driven by a real [SettingsRepository] over an isolated
 * DataStore, and folder assertions read the stored preference, the source of truth.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h2000dp")
class SettingsLinkedNotesRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val store = IsolatedPreferencesDataStore()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val repo = SettingsRepository(ApplicationProvider.getApplicationContext(), scope, store.store)
    private val folderKey = stringPreferencesKey("org_roam_folder")
    private val directories = listOf("journal", "org-roam", "org-roam/daily")

    @After
    fun tearDown() {
        scope.cancel()
        store.close()
    }

    private fun storedFolder(): String? = runBlocking { store.store.data.first()[folderKey] }

    private fun awaitSettings(done: (GroveSettings) -> Boolean) =
        runBlocking { withTimeout(5_000) { repo.settings.first(done) } }

    private fun setUp(
        system: LinkedNotesSystem,
        folder: String?,
        state: LinkedNotesState = folder?.let { LinkedNotesState.Active(it) } ?: LinkedNotesState.NoFolder,
        direction: LayoutDirection = LayoutDirection.Ltr,
    ) {
        runBlocking {
            repo.setLinkedNotesSystem(system)
            repo.setOrgRoamFolder(folder)
        }
        val initial = awaitSettings { it.linkedNotesSystem == system && it.orgRoamFolder == folder }
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                GroveTheme { Page(initial, state) }
            }
        }
        composeRule.waitForIdle()
    }

    @Composable
    private fun Page(initial: GroveSettings, state: LinkedNotesState) {
        val settings by repo.settings.collectAsState(initial)
        SettingsLinkedNotesScreen(
            settings = settings,
            state = state,
            directories = directories,
            onBack = {},
            onSetSystem = { scope.launch { repo.setLinkedNotesSystem(it) } },
            onSetFolder = { scope.launch { repo.setOrgRoamFolder(it) } },
            onSetShowBacklinks = {},
            onSetShowSuggestions = {},
            onSetOpenWholeFile = {},
            onSetDailiesDirectory = {},
        )
    }

    private fun assertGone(text: String) =
        assertTrue("$text should not be shown", composeRule.onAllNodesWithTextCount(text) == 0)

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithTextCount(text: String) =
        onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().size

    /** The folder field's own chevron (the Dailies field has one too). */
    private fun folderChevron() = composeRule.onNode(
        androidx.compose.ui.test.hasText("▾") and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("linked_notes_folder")),
    )

    private fun openPicker() {
        folderChevron().performScrollTo().performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun `Off shows only the system choice`() {
        setUp(LinkedNotesSystem.OFF, folder = null, state = LinkedNotesState.Off)
        composeRule.onNodeWithTag("linked_notes_system").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag("linked_notes_folder")).fetchSemanticsNodes().size)
        assertGone("Show backlinks")
        assertGone("Dailies location")
    }

    @Test
    fun `Org-roam with no folder shows the field and the prompt but no toggles`() {
        setUp(LinkedNotesSystem.ORG_ROAM, folder = null)
        composeRule.onNodeWithTag("linked_notes_folder").assertIsDisplayed()
        composeRule.onNodeWithText("Pick a folder to turn on backlinks, suggestions and Dailies.").assertIsDisplayed()
        composeRule.onNodeWithText("Choose a folder").assertIsDisplayed()
        assertGone("Show backlinks")
        assertGone("Dailies location")
    }

    @Test
    fun `picking Whole vault saves it at once and reveals the toggles and Dailies`() {
        setUp(LinkedNotesSystem.ORG_ROAM, folder = null)
        openPicker()
        composeRule.onNodeWithText("Whole vault").performClick()
        awaitSettings { it.orgRoamFolder == "" }
        composeRule.waitForIdle()
        assertEquals("", storedFolder())
        assertGone("Change linked notes folder?")
        composeRule.onNodeWithText("Show backlinks").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Dailies location").performScrollTo().assertIsDisplayed()
        assertGone("Pick a folder to turn on backlinks, suggestions and Dailies.")
    }

    @Test
    fun `typing only filters, and an unlisted folder is picked through its Use row`() {
        setUp(LinkedNotesSystem.ORG_ROAM, folder = null)
        composeRule.onNodeWithTag("linked_notes_folder").performScrollTo()
        composeRule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("roam")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("org-roam/daily").assertIsDisplayed()
        assertGone("journal")
        assertEquals("typing alone stores nothing", null, storedFolder())

        composeRule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("-new")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Use “roam-new”").performClick()
        awaitSettings { it.orgRoamFolder == "roam-new" }
        assertEquals("roam-new", storedFolder())
    }

    @Test
    fun `a missing folder shows the card and keeps the stored folder`() {
        setUp(LinkedNotesSystem.ORG_ROAM, folder = "org-roam", state = LinkedNotesState.FolderMissing("org-roam"))
        composeRule.onNodeWithTag("linked_notes_folder_missing").assertIsDisplayed()
        composeRule.onNodeWithText(
            "The folder org-roam is no longer in your vault, so linked notes are paused. Pick another folder.",
        ).assertIsDisplayed()
        composeRule.onNodeWithText("Choose folder").performClick()
        composeRule.waitForIdle()
        // The card's action opens the picker.
        composeRule.onNodeWithText("Whole vault").assertIsDisplayed()
        assertEquals("org-roam", storedFolder())
    }

    @Test
    fun `an active folder shows no missing-folder card`() {
        setUp(LinkedNotesSystem.ORG_ROAM, folder = "org-roam")
        assertEquals(0, composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag("linked_notes_folder_missing")).fetchSemanticsNodes().size)
    }

    @Test
    fun `changing the folder asks first, and cancelling keeps the stored folder`() {
        setUp(LinkedNotesSystem.ORG_ROAM, folder = "org-roam")
        runBlocking { repo.setOrgRoamDailiesDirectory("daily") }
        awaitSettings { it.orgRoamDailiesDirectory == "daily" }
        composeRule.waitForIdle()
        openPicker()
        composeRule.onNodeWithText("journal").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Change linked notes folder?").assertIsDisplayed()
        composeRule.onNodeWithText(
            "Day files will be read from journal/daily and node templates will save inside journal. Existing files stay where they are.",
        ).assertIsDisplayed()
        assertEquals("the dialog alone stores nothing", "org-roam", storedFolder())

        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()
        assertGone("Change linked notes folder?")
        runBlocking { store.store.data.first() } // flush any write a bug might have queued
        assertEquals("org-roam", storedFolder())
    }

    @Test
    fun `confirming the change stores the new folder`() {
        setUp(LinkedNotesSystem.ORG_ROAM, folder = "org-roam")
        openPicker()
        composeRule.onNodeWithText("Whole vault").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Change folder").performClick()
        awaitSettings { it.orgRoamFolder == "" }
        assertEquals("", storedFolder())
    }

    @Test
    fun `picking the current folder again asks nothing`() {
        setUp(LinkedNotesSystem.ORG_ROAM, folder = "org-roam")
        openPicker()
        // The list row (the last match; the field's hint also reads org-roam).
        composeRule.onAllNodes(androidx.compose.ui.test.hasText("org-roam") and androidx.compose.ui.test.hasClickAction())
            .onLast().performClick()
        composeRule.waitForIdle()
        assertGone("Change linked notes folder?")
        assertEquals("org-roam", storedFolder())
    }

    @Test
    fun `the page lays out in RTL with the field and toggles`() {
        setUp(LinkedNotesSystem.ORG_ROAM, folder = "org-roam", direction = LayoutDirection.Rtl)
        composeRule.onNodeWithTag("linked_notes_folder").assertIsDisplayed()
        composeRule.onNodeWithText("Show backlinks").performScrollTo().assertIsDisplayed()
        val field = composeRule.onNodeWithTag("linked_notes_folder").fetchSemanticsNode().boundsInRoot
        val chevron = folderChevron().fetchSemanticsNode().boundsInRoot
        assertTrue("the chevron sits at the start (left) of an RTL field", chevron.center.x < field.center.x)
    }

    /** The Dailies field's own nodes (the folder field shows hints too). */
    private fun inDailiesField(text: String) = androidx.compose.ui.test.hasText(text) and
        androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("linked_notes_dailies_location"))

    @Test
    fun `a blank Dailies location names the linked notes folder, not the vault root`() {
        setUp(LinkedNotesSystem.ORG_ROAM, folder = "org-roam")
        composeRule.onNodeWithTag("linked_notes_dailies_location").performScrollTo()
        // Hint of the empty field, and the first row of its list once opened.
        composeRule.onNode(inDailiesField("(org-roam)")).assertIsDisplayed()
        composeRule.onNode(
            androidx.compose.ui.test.hasText("▾") and
                androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("linked_notes_dailies_location")),
        ).performClick()
        composeRule.waitForIdle()
        assertEquals(2, composeRule.onAllNodes(inDailiesField("(org-roam)")).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodes(inDailiesField("(Vault root)")).fetchSemanticsNodes().size)
    }

    @Test
    fun `with Whole vault a blank Dailies location still reads as the vault root`() {
        setUp(LinkedNotesSystem.ORG_ROAM, folder = "")
        composeRule.onNodeWithTag("linked_notes_dailies_location").performScrollTo()
        composeRule.onNode(inDailiesField("(Vault root)")).assertIsDisplayed()
    }

    @Test
    fun `the Dailies list offers only subfolders of the linked notes folder, relative to it`() {
        setUp(LinkedNotesSystem.ORG_ROAM, folder = "org-roam")
        composeRule.onNode(
            androidx.compose.ui.test.hasText("▾") and
                androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("linked_notes_dailies_location")),
        ).performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNode(inDailiesField("daily")).assertIsDisplayed()
        for (outside in listOf("journal", "org-roam", "org-roam/daily")) {
            assertEquals("$outside is not offered", 0, composeRule.onAllNodes(inDailiesField(outside)).fetchSemanticsNodes().size)
        }
    }
}
