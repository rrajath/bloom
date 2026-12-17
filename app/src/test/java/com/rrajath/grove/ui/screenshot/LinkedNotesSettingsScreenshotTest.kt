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
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.rrajath.grove.linkednotes.LinkedNotesState
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.LinkedNotesSystem
import com.rrajath.grove.settings.ThemePreference
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.screens.settings.SettingsLinkedNotesScreen
import com.rrajath.grove.ui.theme.GroveTheme
import com.rrajath.grove.ui.theme.grove
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Plates for Settings > Linked Notes in each state: Off, Org-roam waiting for a folder,
 * a folder picked (toggles and Dailies shown) and a missing folder (the card), in
 * Bloom Light, Bloom Dark and RTL.
 *
 * Record goldens:  `./gradlew :app:recordRoborazziDebug`
 * Verify goldens:  `./gradlew :app:verifyRoborazziDebug`
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp-xxhdpi")
class LinkedNotesSettingsScreenshotTest(private val variant: Variant) {

    enum class Variant(val suffix: String, val theme: ThemePreference, val direction: LayoutDirection) {
        BLOOM_LIGHT("bloom_light", ThemePreference.BLOOMLIGHT, LayoutDirection.Ltr),
        BLOOM_DARK("bloom_dark", ThemePreference.BLOOMDARK, LayoutDirection.Ltr),
        BLOOM_LIGHT_RTL("bloom_light_rtl", ThemePreference.BLOOMLIGHT, LayoutDirection.Rtl),
    }

    companion object {
        private const val ROOT_TAG = "linked_notes_settings_screenshot_root"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants(): List<Array<Any>> = Variant.entries.map { arrayOf(it) }
    }

    @get:Rule
    val composeRule = createComposeRule()

    private fun capture(name: String, settings: GroveSettings, state: LinkedNotesState) {
        composeRule.setContent {
            GroveTheme(theme = variant.theme) {
                CompositionLocalProvider(LocalLayoutDirection provides variant.direction) {
                    Box(
                        Modifier
                            .width(411.dp)
                            .height(891.dp)
                            .background(MaterialTheme.grove.bg)
                            .testTag(ROOT_TAG),
                    ) {
                        SettingsLinkedNotesScreen(
                            settings = settings,
                            state = state,
                            directories = listOf("journal", "org-roam", "org-roam/daily"),
                            onBack = {},
                            onSetSystem = {},
                            onSetFolder = {},
                            onSetShowBacklinks = {},
                            onSetShowSuggestions = {},
                            onSetOpenWholeFile = {},
                            onSetDailiesDirectory = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val outDir = System.getProperty("roborazzi.output.dir") ?: "src/test/snapshots/images"
        composeRule.onNodeWithTag(ROOT_TAG).captureRoboImage(filePath = "$outDir/${name}_${variant.suffix}.png")
    }

    private val orgRoam = GroveSettings(
        linkedNotesSystem = LinkedNotesSystem.ORG_ROAM,
        orgRoamFolder = "org-roam",
        orgRoamDailiesDirectory = "daily",
        linkedNotesShowBacklinks = true,
    )

    @Test
    fun linked_notes_off() = capture("linked_notes_off", GroveSettings(), LinkedNotesState.Off)

    @Test
    fun linked_notes_no_folder() =
        capture("linked_notes_no_folder", orgRoam.copy(orgRoamFolder = null), LinkedNotesState.NoFolder)

    @Test
    fun linked_notes_active() = capture("linked_notes_active", orgRoam, LinkedNotesState.Active("org-roam"))

    @Test
    fun linked_notes_folder_missing() =
        capture("linked_notes_folder_missing", orgRoam, LinkedNotesState.FolderMissing("org-roam"))
}
