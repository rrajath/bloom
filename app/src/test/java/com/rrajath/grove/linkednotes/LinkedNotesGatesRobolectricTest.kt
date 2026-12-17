package com.rrajath.grove.linkednotes

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.rrajath.grove.attach.AttachConfig
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.LinkedNotesSystem
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.screens.GroveDrawerContent
import com.rrajath.grove.ui.theme.GroveTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * App-level linked-notes gates follow the scope, not the settings alone: with every
 * toggle on, Off and no folder each turn every feature off and hide the Dailies
 * drawer entry, while a folder that isn't on disk yet keeps them all on. The drawer is fed exactly what `GroveApp` feeds it,
 * [LinkedNotesFeatures.of] over the scope and settings.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h2000dp")
class LinkedNotesGatesRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    /** Every toggle on, so only the scope can turn a feature off. */
    private fun settings(system: LinkedNotesSystem, folder: String?) = GroveSettings(
        linkedNotesSystem = system,
        orgRoamFolder = folder,
        linkedNotesShowBacklinks = true,
        linkedNotesShowSuggestions = true,
        linkedNotesOpenWholeFile = true,
    )

    private fun features(system: LinkedNotesSystem, folder: String?, folderOnDisk: Boolean): LinkedNotesFeatures {
        val s = settings(system, folder)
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
    fun `Off hides every feature and the Dailies drawer entry`() {
        val f = features(LinkedNotesSystem.OFF, folder = "org-roam", folderOnDisk = true)
        assertEquals(LinkedNotesFeatures.None, f)
        renderDrawer(f)
        assertDailiesHidden()
    }

    @Test
    fun `Org-roam with no folder picked hides every feature and the Dailies drawer entry`() {
        val f = features(LinkedNotesSystem.ORG_ROAM, folder = null, folderOnDisk = true)
        assertEquals(LinkedNotesFeatures.None, f)
        renderDrawer(f)
        assertDailiesHidden()
    }

    @Test
    fun `a folder not on disk yet keeps every feature and the Dailies drawer entry`() {
        val f = features(LinkedNotesSystem.ORG_ROAM, folder = "org-roam", folderOnDisk = false)
        assertEquals(LinkedNotesFeatures(system = LinkedNotesSystem.ORG_ROAM, dailies = true, backlinks = true, suggestions = true, openWholeFile = true), f)
        renderDrawer(f)
        composeRule.onNodeWithText("Dailies").assertIsDisplayed()
    }

    @Test
    fun `an active folder shows the Dailies drawer entry and follows each toggle`() {
        val f = features(LinkedNotesSystem.ORG_ROAM, folder = "org-roam", folderOnDisk = true)
        assertEquals(LinkedNotesFeatures(system = LinkedNotesSystem.ORG_ROAM, dailies = true, backlinks = true, suggestions = true, openWholeFile = true), f)
        renderDrawer(f)
        composeRule.onNodeWithText("Dailies").assertIsDisplayed()

        val off = settings(LinkedNotesSystem.ORG_ROAM, "org-roam").copy(
            linkedNotesShowBacklinks = false,
            linkedNotesShowSuggestions = false,
            linkedNotesOpenWholeFile = false,
        )
        val scope = LinkedNotesScope.of(off, folderExists = { true }, attach = AttachConfig.Default)
        assertEquals(
            LinkedNotesFeatures(system = LinkedNotesSystem.ORG_ROAM, dailies = true, backlinks = false, suggestions = false, openWholeFile = false),
            LinkedNotesFeatures.of(scope, off),
        )
    }
}
