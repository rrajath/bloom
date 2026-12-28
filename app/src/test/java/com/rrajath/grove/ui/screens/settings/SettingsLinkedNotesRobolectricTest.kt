package com.rrajath.grove.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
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
import com.rrajath.grove.attach.AttachConfig
import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.linkednotes.LinkedNotesState
import com.rrajath.grove.settings.GroveSettings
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Settings › Linked Notes: what each state shows (Off, Org-roam with no folder, a folder
 * picked, a folder not on disk yet), the pick-only folder and Dailies fields, and the
 * change-folder confirmation. The page is driven by a real [SettingsRepository] over an
 * isolated DataStore, its scope state is built from those settings the way
 * `LinkedNotesScopeSource` builds it, and assertions read the stored preferences, the
 * source of truth.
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
    private val dailiesKey = stringPreferencesKey("org_roam_dailies_directory")

    /** The vault's indexed folders; a picked folder is on disk when it or a subfolder is listed. */
    private val directories = listOf("journal", "org-roam", "org-roam/daily")
    private fun onDisk(folder: String) = directories.any { it == folder || it.startsWith("$folder/") }

    /** The page's window focus; a dialog has its own window, so it is unaffected. */
    private val pageWindow = object : WindowInfo {
        override var isWindowFocused by mutableStateOf(true)
    }

    @After
    fun tearDown() {
        scope.cancel()
        store.close()
    }

    private fun stored(key: androidx.datastore.preferences.core.Preferences.Key<String>): String? =
        runBlocking { store.store.data.first()[key] }

    private fun awaitSettings(done: (GroveSettings) -> Boolean) =
        runBlocking { withTimeout(5_000) { repo.settings.first(done) } }

    private fun setUp(
        folder: String?,
        dailies: String? = null,
        direction: LayoutDirection = LayoutDirection.Ltr,
    ) {
        runBlocking {
            repo.setOrgRoamFolder(folder)
            repo.setOrgRoamDailiesDirectory(dailies)
        }
        val initial = awaitSettings {
            it.orgRoamFolder == folder && it.orgRoamDailiesDirectory == dailies
        }
        composeRule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides direction,
                LocalWindowInfo provides pageWindow,
            ) {
                GroveTheme { Page(initial) }
            }
        }
        composeRule.waitForIdle()
    }

    @Composable
    private fun Page(initial: GroveSettings) {
        val settings by repo.settings.collectAsState(initial)
        SettingsLinkedNotesScreen(
            settings = settings,
            state = LinkedNotesScope.of(settings, folderExists = ::onDisk, attach = AttachConfig.Default).state,
            directories = directories,
            onBack = {},
            onSetFolder = { scope.launch { repo.setOrgRoamFolder(it) } },
            onChangeFolder = { scope.launch { repo.changeOrgRoamFolder(it) } },
            onSetShowBacklinks = {},
            onSetShowSuggestions = {},
            onSetOpenWholeFile = {},
            onSetDailiesDirectory = { scope.launch { repo.setOrgRoamDailiesDirectory(it) } },
        )
    }

    private fun assertGone(text: String) =
        assertTrue("$text should not be shown", composeRule.onAllNodes(hasText(text)).fetchSemanticsNodes().isEmpty())

    private fun inField(tag: String, text: String) = hasText(text) and hasAnyAncestor(hasTestTag(tag))
    private fun inFolderField(text: String) = inField("linked_notes_folder", text)
    private fun inDailiesField(text: String) = inField("linked_notes_dailies_location", text)

    /** A field's text input, without the error semantics M3 adds for `isError`. */
    private fun notInError(tag: String) =
        hasSetTextAction() and hasAnyAncestor(hasTestTag(tag)) and SemanticsMatcher.keyNotDefined(SemanticsProperties.Error)

    /** A row of a field's open list, not the field itself (whose hint can read the same). */
    private fun listRow(tag: String, text: String) =
        inField(tag, text) and hasClickAction() and SemanticsMatcher.keyNotDefined(SemanticsActions.SetText)

    private fun openFolderPicker() {
        composeRule.onNode(inFolderField("▾")).performScrollTo().performClick()
        composeRule.waitForIdle()
    }

    private fun openDailiesPicker() {
        composeRule.onNode(inDailiesField("▾")).performScrollTo().performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun `a fresh install shows the org-roam-only message and an empty folder field, with no system choice`() {
        setUp(folder = null)
        composeRule.onNodeWithTag("linked_notes_org_roam_only").assertIsDisplayed()
        composeRule.onNodeWithText(
            "Linked notes follow org-roam, the only supported system for now. Pick your org-roam folder to turn them on.",
        ).assertIsDisplayed()
        composeRule.onNodeWithTag("linked_notes_folder").assertIsDisplayed()
        assertGone("System")
        assertGone("Off")
        assertEquals(0, composeRule.onAllNodes(hasTestTag("linked_notes_system")).fetchSemanticsNodes().size)
        assertGone("Show backlinks")
        assertGone("Dailies location")
    }

    @Test
    fun `with a folder picked there is no off control and no way to clear the folder`() {
        setUp(folder = "org-roam", dailies = "daily")
        composeRule.onNodeWithTag("linked_notes_org_roam_only").assertIsDisplayed()
        assertGone("Off")
        assertEquals(0, composeRule.onAllNodes(hasTestTag("linked_notes_system")).fetchSemanticsNodes().size)
        // The folder list offers only Whole vault and folders; picking from it can't store "no folder".
        openFolderPicker()
        composeRule.onNodeWithText("Whole vault").assertIsDisplayed()
        assertGone("None")
        assertGone("Clear")
        assertEquals("org-roam", stored(folderKey))
    }

    @Test
    fun `no folder shows the field and the prompt but no toggles`() {
        setUp(folder = null)
        composeRule.onNodeWithTag("linked_notes_folder").assertIsDisplayed()
        composeRule.onNodeWithText("Pick a folder to turn on backlinks, suggestions and Dailies.").assertIsDisplayed()
        composeRule.onNodeWithText("Choose a folder").assertIsDisplayed()
        assertGone("Show backlinks")
        assertGone("Dailies location")
    }

    @Test
    fun `picking Whole vault saves it at once and reveals the toggles and Dailies`() {
        setUp(folder = null)
        openFolderPicker()
        composeRule.onNodeWithText("Whole vault").performClick()
        awaitSettings { it.orgRoamFolder == "" }
        composeRule.waitForIdle()
        assertEquals("", stored(folderKey))
        assertGone("Change linked notes folder?")
        composeRule.onNodeWithText("Show backlinks").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Dailies location").performScrollTo().assertIsDisplayed()
        assertGone("Pick a folder to turn on backlinks, suggestions and Dailies.")
    }

    @Test
    fun `the first folder pick leaves the Dailies location not set, with a neutral prompt`() {
        setUp(folder = null)
        openFolderPicker()
        composeRule.onNodeWithText("org-roam").performClick()
        awaitSettings { it.orgRoamFolder == "org-roam" }
        composeRule.waitForIdle()
        assertNull(stored(dailiesKey))
        composeRule.onNode(inDailiesField("Pick a folder for daily notes.")).performScrollTo().assertIsDisplayed()
        composeRule.onNode(notInError("linked_notes_dailies_location")).assertExists()
    }

    @Test
    fun `typing only filters, and an unlisted folder is picked through its Use row`() {
        setUp(folder = null)
        composeRule.onNodeWithTag("linked_notes_folder").performScrollTo()
        composeRule.onNode(hasSetTextAction()).performTextInput("roam")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("org-roam/daily").assertIsDisplayed()
        assertGone("journal")
        assertEquals("typing alone stores nothing", null, stored(folderKey))

        composeRule.onNode(hasSetTextAction()).performTextInput("-new")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Use “roam-new”").performClick()
        awaitSettings { it.orgRoamFolder == "roam-new" }
        assertEquals("roam-new", stored(folderKey))
    }

    @Test
    fun `picking Use custom shows the neutral does-not-exist-yet hint, not an error`() {
        setUp(folder = null)
        composeRule.onNodeWithTag("linked_notes_folder").performScrollTo()
        composeRule.onNode(hasSetTextAction()).performTextInput("custom")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Use “custom”").performClick()
        awaitSettings { it.orgRoamFolder == "custom" }
        composeRule.waitForIdle()

        composeRule.onNode(inFolderField("custom doesn't exist yet. It will be created with your first note."))
            .assertIsDisplayed()
        composeRule.onNode(notInError("linked_notes_folder")).assertExists()
        // Features stay on: the toggles and the Dailies section show.
        composeRule.onNodeWithText("Show backlinks").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Dailies location").performScrollTo().assertIsDisplayed()
        assertEquals("custom", stored(folderKey))
    }

    @Test
    fun `a folder on disk shows no hint`() {
        setUp(folder = "org-roam", dailies = "daily")
        assertGone("org-roam doesn't exist yet. It will be created with your first note.")
    }

    @Test
    fun `the does-not-exist-yet hint lays out in RTL under the field`() {
        setUp(folder = "custom", direction = LayoutDirection.Rtl)
        val hint = composeRule.onNode(
            inFolderField("custom doesn't exist yet. It will be created with your first note."),
            useUnmergedTree = true,
        ).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val chevron = composeRule.onNode(inFolderField("▾"), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val field = composeRule.onNodeWithTag("linked_notes_folder").fetchSemanticsNode().boundsInRoot
        assertTrue("the hint sits under the field's box", hint.top >= chevron.bottom)
        assertTrue("the hint starts at the right edge in RTL", hint.right > field.center.x)
    }

    @Test
    fun `changing the folder asks first, and cancelling keeps the folder and the Dailies location`() {
        setUp(folder = "org-roam", dailies = "daily")
        openFolderPicker()
        composeRule.onNodeWithText("journal").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Change linked notes folder?").assertIsDisplayed()
        composeRule.onNodeWithText(
            "Existing files stay where they are. The Dailies location will be cleared, and node template folders will be reset to journal.",
        ).assertIsDisplayed()
        assertEquals("the dialog alone stores nothing", "org-roam", stored(folderKey))

        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()
        assertGone("Change linked notes folder?")
        runBlocking { store.store.data.first() } // flush any write a bug might have queued
        assertEquals("org-roam", stored(folderKey))
        assertEquals("daily", stored(dailiesKey))
        composeRule.onNode(notInError("linked_notes_dailies_location")).assertExists()
    }

    @Test
    @Config(qualifiers = "w411dp-h600dp")
    fun `confirming the change stores the folder and clears Dailies, then opens the Dailies field in error`() {
        setUp(folder = "org-roam", dailies = "daily")
        openFolderPicker()
        composeRule.onNodeWithText("journal").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Change folder").performClick()
        awaitSettings { it.orgRoamFolder == "journal" && it.orgRoamDailiesDirectory == null }
        composeRule.waitForIdle()

        assertEquals("journal", stored(folderKey))
        assertNull("the Dailies location is cleared, not set to the folder root", stored(dailiesKey))
        // In error, scrolled into view without help on a short screen, list open.
        composeRule.onNode(inDailiesField("The Dailies location was cleared. Pick one inside journal."))
            .assertIsDisplayed()
        composeRule.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("linked_notes_dailies_location")))
            .assertIsFocused()
        composeRule.onNode(listRow("linked_notes_dailies_location", "(journal)")).assertIsDisplayed()
        // One dialog, no second popup.
        assertGone("Change linked notes folder?")
        assertTrue(composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.IsDialog)).fetchSemanticsNodes().isEmpty())

        // Picking a location clears the error.
        composeRule.onNode(listRow("linked_notes_dailies_location", "(journal)")).performClick()
        awaitSettings { it.orgRoamDailiesDirectory == "" }
        composeRule.waitForIdle()
        assertEquals("", stored(dailiesKey))
        composeRule.onNode(notInError("linked_notes_dailies_location")).assertExists()
    }

    @Test
    fun `the cleared Dailies field takes focus only once the page's window has it back`() {
        setUp(folder = "org-roam", dailies = "daily")
        openFolderPicker()
        composeRule.onNodeWithText("journal").performClick()
        composeRule.waitForIdle()
        // The dialog's window still holds focus when the confirm lands. A field focused now
        // gets no keyboard on old Android, and nothing asks for it again.
        pageWindow.isWindowFocused = false
        composeRule.onNodeWithText("Change folder").performClick()
        awaitSettings { it.orgRoamFolder == "journal" }
        composeRule.waitForIdle()
        val field = hasSetTextAction() and hasAnyAncestor(hasTestTag("linked_notes_dailies_location"))
        composeRule.onNode(field).assertIsNotFocused()

        pageWindow.isWindowFocused = true
        composeRule.waitForIdle()
        composeRule.onNode(field).assertIsFocused()
    }

    @Test
    fun `picking the current folder again asks nothing`() {
        setUp(folder = "org-roam")
        openFolderPicker()
        // The list row (the last match; the field's hint also reads org-roam).
        composeRule.onAllNodes(hasText("org-roam") and hasClickAction() and hasAnyAncestor(hasTestTag("linked_notes_folder")))
            .onLast().performClick()
        composeRule.waitForIdle()
        assertGone("Change linked notes folder?")
        assertEquals("org-roam", stored(folderKey))
    }

    @Test
    fun `the page lays out in RTL with the field and toggles`() {
        setUp(folder = "org-roam", direction = LayoutDirection.Rtl)
        composeRule.onNodeWithTag("linked_notes_folder").assertIsDisplayed()
        composeRule.onNodeWithText("Show backlinks").performScrollTo().assertIsDisplayed()
        val field = composeRule.onNodeWithTag("linked_notes_folder").fetchSemanticsNode().boundsInRoot
        val chevron = composeRule.onNode(inFolderField("▾")).fetchSemanticsNode().boundsInRoot
        assertTrue("the chevron sits at the start (left) of an RTL field", chevron.center.x < field.center.x)
    }

    @Test
    fun `a Dailies location at the folder root names the linked notes folder, not the vault root`() {
        setUp(folder = "org-roam", dailies = "")
        composeRule.onNodeWithTag("linked_notes_dailies_location").performScrollTo()
        composeRule.onNode(inDailiesField("(org-roam)")).assertIsDisplayed()
        openDailiesPicker()
        composeRule.onNode(listRow("linked_notes_dailies_location", "(org-roam)")).assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodes(inDailiesField("(Vault root)")).fetchSemanticsNodes().size)
    }

    @Test
    fun `with Whole vault a root Dailies location reads as the vault root, with no prefix`() {
        setUp(folder = "", dailies = "")
        composeRule.onNodeWithTag("linked_notes_dailies_location").performScrollTo()
        composeRule.onNode(inDailiesField("(Vault root)")).assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodes(inDailiesField("/")).fetchSemanticsNodes().size)
    }

    @Test
    fun `the Dailies list offers only subfolders of the linked notes folder, relative to it`() {
        setUp(folder = "org-roam")
        openDailiesPicker()
        composeRule.onNode(inDailiesField("daily")).assertIsDisplayed()
        for (outside in listOf("journal", "org-roam", "org-roam/daily")) {
            assertEquals("$outside is not offered", 0, composeRule.onAllNodes(inDailiesField(outside)).fetchSemanticsNodes().size)
        }
    }

    private fun pickTypedDailies(name: String) {
        composeRule.onNodeWithTag("linked_notes_dailies_location").performScrollTo()
        composeRule.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("linked_notes_dailies_location")))
            .performTextInput(name)
        composeRule.waitForIdle()
        assertNull("typing alone stores nothing", stored(dailiesKey))
        composeRule.onNode(inDailiesField("Use “$name”")).performClick()
        awaitSettings { it.orgRoamDailiesDirectory == name }
        composeRule.waitForIdle()
    }

    @Test
    fun `with a folder that does not exist yet, Use journals sets the Dailies location under a fixed prefix`() {
        setUp(folder = "custom")
        openDailiesPicker()
        // Only the folder root is offered: custom has no subfolders yet.
        composeRule.onNode(listRow("linked_notes_dailies_location", "(custom)")).assertIsDisplayed()
        for (other in listOf("journal", "daily", "org-roam")) {
            assertEquals("$other is not offered", 0, composeRule.onAllNodes(inDailiesField(other)).fetchSemanticsNodes().size)
        }

        pickTypedDailies("journals")

        assertEquals("journals", stored(dailiesKey))
        composeRule.onNode(inDailiesField("custom/")).assertIsDisplayed()
        composeRule.onNode(inDailiesField("journals")).assertIsDisplayed()
        composeRule.onNode(notInError("linked_notes_dailies_location")).assertExists()
        assertGone("Pick a folder for daily notes.")
    }

    @Test
    fun `the Dailies prefix sits on the start side in RTL`() {
        setUp(folder = "custom", direction = LayoutDirection.Rtl)
        pickTypedDailies("journals")
        val prefix = composeRule.onNode(inDailiesField("custom/"), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val value = composeRule.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("linked_notes_dailies_location")))
            .fetchSemanticsNode().boundsInRoot
        assertTrue("the prefix sits in the start (right) half of an RTL field", prefix.center.x > value.center.x)
    }
}
