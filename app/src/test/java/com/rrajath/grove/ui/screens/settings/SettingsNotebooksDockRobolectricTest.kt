package com.rrajath.grove.ui.screens.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.rrajath.grove.linkednotes.LinkedNotesFeatures
import com.rrajath.grove.settings.DockAction
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.theme.GroveTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Settings › Notebooks dock pickers: duplicate and unavailable options (`notebooks-dock` spec). */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h2000dp")
class SettingsNotebooksDockRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val folderAndDailies =
        LinkedNotesFeatures(nodes = true, dailies = true, backlinks = true, suggestions = true, openWholeFile = false)

    private var settings by mutableStateOf(GroveSettings())

    private fun setUp(initial: GroveSettings, linkedNotes: LinkedNotesFeatures) {
        settings = initial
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
                    linkedNotes = remember { linkedNotes },
                    onSetNotebooksDockLeft = { settings = settings.copy(notebooksDockLeft = it) },
                    onSetNotebooksDockRight = { settings = settings.copy(notebooksDockRight = it) },
                )
            }
        }
    }

    private fun inPicker(spec: SettingSpec) = hasAnyAncestor(hasTestTag(spec.testTag))

    private fun openPicker(spec: SettingSpec) {
        composeRule.onNode(hasText("▾") and inPicker(spec)).performScrollTo().performClick()
        composeRule.waitForIdle()
    }

    /** The clickable option row in [spec]'s open list whose label is [label] (rows merge their texts). */
    private fun option(spec: SettingSpec, label: String): SemanticsNodeInteraction =
        composeRule.onNode(hasClickAction() and inPicker(spec) and hasText(label) and !hasText("▾"))

    @Test
    fun `the right button's choice is disabled in the left picker and the rest can be picked`() {
        setUp(GroveSettings(notebooksDockRight = DockAction.AGENDA), folderAndDailies)
        openPicker(SettingSpecs.NotebooksDockLeft)

        option(SettingSpecs.NotebooksDockLeft, "Agenda").assertIsNotEnabled()
        composeRule.onNode(hasText("Already on the other button") and inPicker(SettingSpecs.NotebooksDockLeft)).assertExists()

        option(SettingSpecs.NotebooksDockLeft, "Dailies").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(DockAction.DAILIES, settings.notebooksDockLeft)
    }

    @Test
    fun `without a linked notes folder Lookup and Dailies are disabled with their reasons`() {
        setUp(GroveSettings(), LinkedNotesFeatures.None)
        openPicker(SettingSpecs.NotebooksDockRight)

        option(SettingSpecs.NotebooksDockRight, "Linked Notes Lookup").assertIsNotEnabled()
        option(SettingSpecs.NotebooksDockRight, "Dailies").assertIsNotEnabled()
        composeRule.onNode(hasText("Pick a linked notes folder first") and inPicker(SettingSpecs.NotebooksDockRight)).assertExists()
        composeRule.onNode(hasText("Set the Dailies location first") and inPicker(SettingSpecs.NotebooksDockRight)).assertExists()

        option(SettingSpecs.NotebooksDockRight, "Linked Notes Lookup").performClick()
        composeRule.waitForIdle()
        assertEquals(DockAction.NEW_NOTEBOOK, settings.notebooksDockRight)
    }

    @Test
    fun `an unavailable saved choice stays shown and says why`() {
        // Spec: import without a linked notes folder.
        setUp(GroveSettings(notebooksDockLeft = DockAction.LINKED_NOTES_LOOKUP), LinkedNotesFeatures.None)
        composeRule.onNodeWithText("Linked Notes Lookup (unavailable: Pick a linked notes folder first)")
            .performScrollTo()
            .assertExists()
        composeRule.onNode(hasText("Linked Notes Lookup") and inPicker(SettingSpecs.NotebooksDockLeft)).assertExists()
    }
}
