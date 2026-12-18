package com.rrajath.grove.linkednotes

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.attach.AttachConfig
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.SettingsRepository
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import com.rrajath.grove.ui.screens.GroveDrawerContent
import com.rrajath.grove.ui.theme.GroveTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * App-level linked-notes gates follow the scope, not the settings alone: with every
 * toggle on, no folder turns every feature off and hides the Dailies drawer entry,
 * a folder that isn't on disk yet keeps them all on, and the Dailies entry also
 * waits for the Dailies location. The drawer is fed exactly what `GroveApp` feeds it,
 * [LinkedNotesFeatures.of] over the scope and settings.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h2000dp")
class LinkedNotesGatesRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    /** Every toggle on, so only the scope and the Dailies location can turn a feature off. */
    private fun settings(folder: String?, dailies: String? = "daily") = GroveSettings(
        orgRoamFolder = folder,
        orgRoamDailiesDirectory = dailies,
        linkedNotesShowBacklinks = true,
        linkedNotesShowSuggestions = true,
        linkedNotesOpenWholeFile = true,
    )

    private fun features(folder: String?, folderOnDisk: Boolean = true, dailies: String? = "daily"): LinkedNotesFeatures {
        val s = settings(folder, dailies)
        val scope = LinkedNotesScope.of(s, folderExists = { folderOnDisk }, attach = AttachConfig.Default)
        return LinkedNotesFeatures.of(scope, s)
    }

    private fun renderDrawer(features: LinkedNotesFeatures) {
        composeRule.setContent {
            GroveTheme {
                GroveDrawerContent(
                    currentRoute = null,
                    vaultPath = "",
                    savedSearches = emptyList(),
                    showDailies = features.dailies,
                    onNavigate = {},
                    onDeleteSavedSearch = {},
                    onRenameSavedSearch = { _, _ -> },
                    onMoveSavedSearch = { _, _ -> },
                    onDeleteFavorite = {},
                )
            }
        }
    }

    private fun assertDailiesHidden() {
        composeRule.onNodeWithText("Agenda").assertIsDisplayed()
        composeRule.onNodeWithText("Dailies").assertDoesNotExist()
    }

    @Test
    fun `no folder picked hides every feature and the Dailies drawer entry`() {
        val f = features(folder = null)
        assertEquals(LinkedNotesFeatures.None, f)
        renderDrawer(f)
        assertDailiesHidden()
    }

    @Test
    fun `a folder not on disk yet keeps every feature and the Dailies drawer entry`() {
        val f = features(folder = "org-roam", folderOnDisk = false)
        assertEquals(LinkedNotesFeatures(nodes = true, dailies = true, backlinks = true, suggestions = true, openWholeFile = true), f)
        renderDrawer(f)
        composeRule.onNodeWithText("Dailies").assertIsDisplayed()
    }

    @Test
    fun `a folder with no Dailies location keeps node features but hides the Dailies drawer entry`() {
        val f = features(folder = "org-roam", dailies = null)
        assertEquals(LinkedNotesFeatures(nodes = true, dailies = false, backlinks = true, suggestions = true, openWholeFile = true), f)
        renderDrawer(f)
        assertDailiesHidden()
    }

    @Test
    fun `setting the Dailies location shows the Dailies drawer entry`() {
        val s = MutableStateFlow(settings("org-roam", dailies = null))
        composeRule.setContent {
            val current by s.collectAsState()
            val scope = LinkedNotesScope.of(current, folderExists = { true }, attach = AttachConfig.Default)
            GroveTheme {
                GroveDrawerContent(
                    currentRoute = null,
                    vaultPath = "",
                    savedSearches = emptyList(),
                    showDailies = LinkedNotesFeatures.of(scope, current).dailies,
                    onNavigate = {},
                    onDeleteSavedSearch = {},
                    onRenameSavedSearch = { _, _ -> },
                    onMoveSavedSearch = { _, _ -> },
                    onDeleteFavorite = {},
                )
            }
        }
        assertDailiesHidden()

        s.value = s.value.copy(orgRoamDailiesDirectory = "daily")
        composeRule.onNodeWithText("Dailies").assertIsDisplayed()
    }

    @Test
    fun `confirming a folder change hides the Dailies drawer entry until a new location is set`() {
        val store = IsolatedPreferencesDataStore()
        val io = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val repo = SettingsRepository(ApplicationProvider.getApplicationContext(), io, store.store)
            runBlocking {
                repo.setOrgRoamFolder("org-roam")
                repo.setOrgRoamDailiesDirectory("daily")
                withTimeout(5_000) { repo.settings.first { it.orgRoamDailiesDirectory == "daily" } }
            }
            composeRule.setContent {
                val current by repo.settings.collectAsState(GroveSettings())
                val scope = LinkedNotesScope.of(current, folderExists = { true }, attach = AttachConfig.Default)
                GroveTheme {
                    GroveDrawerContent(
                        currentRoute = null,
                        vaultPath = "",
                        savedSearches = emptyList(),
                        showDailies = LinkedNotesFeatures.of(scope, current).dailies,
                        onNavigate = {},
                        onDeleteSavedSearch = {},
                        onRenameSavedSearch = { _, _ -> },
                        onMoveSavedSearch = { _, _ -> },
                        onDeleteFavorite = {},
                    )
                }
            }
            composeRule.onNodeWithText("Dailies").assertIsDisplayed()

            // What the change-folder dialog's confirm calls.
            runBlocking {
                repo.changeOrgRoamFolder("notes")
                withTimeout(5_000) { repo.settings.first { it.orgRoamFolder == "notes" } }
            }
            composeRule.waitForIdle()
            assertDailiesHidden()

            runBlocking {
                repo.setOrgRoamDailiesDirectory("journal")
                withTimeout(5_000) { repo.settings.first { it.orgRoamDailiesDirectory == "journal" } }
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Dailies").assertIsDisplayed()
        } finally {
            io.cancel()
            store.close()
        }
    }

    @Test
    fun `an active folder shows the Dailies drawer entry and follows each toggle`() {
        val f = features(folder = "org-roam")
        assertEquals(LinkedNotesFeatures(nodes = true, dailies = true, backlinks = true, suggestions = true, openWholeFile = true), f)
        renderDrawer(f)
        composeRule.onNodeWithText("Dailies").assertIsDisplayed()

        val off = settings("org-roam").copy(
            linkedNotesShowBacklinks = false,
            linkedNotesShowSuggestions = false,
            linkedNotesOpenWholeFile = false,
        )
        val scope = LinkedNotesScope.of(off, folderExists = { true }, attach = AttachConfig.Default)
        assertEquals(
            LinkedNotesFeatures(nodes = true, dailies = true, backlinks = false, suggestions = false, openWholeFile = false),
            LinkedNotesFeatures.of(scope, off),
        )
    }
}
