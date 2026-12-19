package com.rrajath.grove.ui.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.rrajath.grove.settings.DockAction
import com.rrajath.grove.settings.ThemePreference
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.screens.NotebooksDock
import com.rrajath.grove.ui.theme.GroveTheme
import com.rrajath.grove.ui.theme.grove
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Plates for the Notebooks dock: the default Search / Capture / New notebook, and
 * two configured slot pairs, in Bloom Light, Bloom Dark and RTL (slots mirror).
 *
 * Record goldens:  `./gradlew :app:recordRoborazziDebug`
 * Verify goldens:  `./gradlew :app:verifyRoborazziDebug`
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp-xxhdpi")
class NotebooksDockScreenshotTest(private val variant: Variant) {

    enum class Variant(val suffix: String, val theme: ThemePreference, val direction: LayoutDirection) {
        BLOOM_LIGHT("bloom_light", ThemePreference.BLOOMLIGHT, LayoutDirection.Ltr),
        BLOOM_DARK("bloom_dark", ThemePreference.BLOOMDARK, LayoutDirection.Ltr),
        BLOOM_LIGHT_RTL("bloom_light_rtl", ThemePreference.BLOOMLIGHT, LayoutDirection.Rtl),
    }

    companion object {
        private const val ROOT_TAG = "notebooks_dock_screenshot_root"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants(): List<Array<Any>> = Variant.entries.map { arrayOf(it) }
    }

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun notebooks_dock_default() = capture("notebooks_dock_default", DockAction.SEARCH, DockAction.NEW_NOTEBOOK)

    @Test
    fun notebooks_dock_agenda_dailies() = capture("notebooks_dock_agenda_dailies", DockAction.AGENDA, DockAction.DAILIES)

    @Test
    fun notebooks_dock_lookup_search() = capture("notebooks_dock_lookup_search", DockAction.LINKED_NOTES_LOOKUP, DockAction.SEARCH)

    private fun capture(name: String, left: DockAction, right: DockAction) {
        composeRule.setContent {
            GroveTheme(theme = variant.theme) {
                CompositionLocalProvider(LocalLayoutDirection provides variant.direction) {
                    Box(
                        Modifier.width(411.dp).height(130.dp).background(MaterialTheme.grove.bg).testTag(ROOT_TAG),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        NotebooksDock(left = left, right = right, onCapture = {}, onAction = {})
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val outDir = System.getProperty("roborazzi.output.dir") ?: "src/test/snapshots/images"
        composeRule.onNodeWithTag(ROOT_TAG).captureRoboImage(filePath = "$outDir/${name}_${variant.suffix}.png")
    }
}
