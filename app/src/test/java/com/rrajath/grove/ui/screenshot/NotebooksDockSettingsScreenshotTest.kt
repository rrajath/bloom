package com.rrajath.grove.ui.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.rrajath.grove.linkednotes.LinkedNotesFeatures
import com.rrajath.grove.settings.DockAction
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.ThemePreference
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.screens.settings.SettingSpecs
import com.rrajath.grove.ui.screens.settings.SettingsNotebooksScreen
import com.rrajath.grove.ui.theme.GroveTheme
import com.rrajath.grove.ui.theme.grove
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Plate for Settings › Notebooks' Dock section with the Left button picker open:
 * Agenda disabled (on the right button), Dailies and Linked Notes Lookup disabled
 * (no linked notes folder), each with its reason line, in Bloom Light, Bloom Dark and RTL.
 *
 * Record goldens:  `./gradlew :app:recordRoborazziDebug`
 * Verify goldens:  `./gradlew :app:verifyRoborazziDebug`
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp-xxhdpi")
class NotebooksDockSettingsScreenshotTest(private val variant: Variant) {

    enum class Variant(val suffix: String, val theme: ThemePreference, val direction: LayoutDirection) {
        BLOOM_LIGHT("bloom_light", ThemePreference.BLOOMLIGHT, LayoutDirection.Ltr),
        BLOOM_DARK("bloom_dark", ThemePreference.BLOOMDARK, LayoutDirection.Ltr),
        BLOOM_LIGHT_RTL("bloom_light_rtl", ThemePreference.BLOOMLIGHT, LayoutDirection.Rtl),
    }

    companion object {
        private const val ROOT_TAG = "notebooks_dock_settings_screenshot_root"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants(): List<Array<Any>> = Variant.entries.map { arrayOf(it) }
    }

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun notebooks_dock_picker_open() {
        composeRule.setContent {
            GroveTheme(theme = variant.theme) {
                CompositionLocalProvider(LocalLayoutDirection provides variant.direction) {
                    Box(Modifier.width(411.dp).height(891.dp).background(MaterialTheme.grove.bg).testTag(ROOT_TAG)) {
                        SettingsNotebooksScreen(
                            settings = GroveSettings(notebooksDockRight = DockAction.AGENDA),
                            onBack = {},
                            onSetShowNotebookFileIcons = {},
                            onSetFlattenNotebookFolders = {},
                            onSetNotebookDisplayNameMode = {},
                            onSetNotebookSortKey = {},
                            onSetNotebookSortAscending = {},
                            onSetIgnoreList = {},
                            linkedNotes = LinkedNotesFeatures.None,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNode(hasText("▾") and hasAnyAncestor(hasTestTag(SettingSpecs.NotebooksDockLeft.testTag)))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        // Bring the open list fully into view: the right picker sits below it.
        composeRule.onNodeWithTag(SettingSpecs.NotebooksDockRight.testTag).performScrollTo()
        composeRule.waitForIdle()
        val outDir = System.getProperty("roborazzi.output.dir") ?: "src/test/snapshots/images"
        composeRule.onNodeWithTag(ROOT_TAG).captureRoboImage(filePath = "$outDir/notebooks_dock_picker_open_${variant.suffix}.png")
    }
}
