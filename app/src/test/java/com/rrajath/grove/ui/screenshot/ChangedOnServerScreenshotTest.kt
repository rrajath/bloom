package com.rrajath.grove.ui.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.rrajath.grove.settings.ThemePreference
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.editor.ChangedOnServerBanner
import com.rrajath.grove.ui.editor.StaleCompare
import com.rrajath.grove.ui.editor.StaleCompareScreen
import com.rrajath.grove.ui.theme.GroveTheme
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.vault.computeUnifiedDiff
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The editor's banner for a note that changed on the server under unsaved edits, and its Compare screen. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp-xxhdpi")
class ChangedOnServerScreenshotTest(private val variant: Variant) {

    enum class Variant(val suffix: String, val theme: ThemePreference, val direction: LayoutDirection) {
        BLOOM_LIGHT("bloom_light", ThemePreference.BLOOMLIGHT, LayoutDirection.Ltr),
        BLOOM_DARK("bloom_dark", ThemePreference.BLOOMDARK, LayoutDirection.Ltr),
        BLOOM_LIGHT_RTL("bloom_light_rtl", ThemePreference.BLOOMLIGHT, LayoutDirection.Rtl),
    }

    companion object {
        private const val ROOT_TAG = "changed_on_server_screenshot_root"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants(): List<Array<Any>> = Variant.entries.map { arrayOf(it) }
    }

    @get:Rule
    val composeRule = createComposeRule()

    private val outDir get() = System.getProperty("roborazzi.output.dir") ?: "src/test/snapshots/images"

    private fun plate(name: String, height: Dp, content: @Composable () -> Unit) {
        composeRule.setContent {
            GroveTheme(theme = variant.theme) {
                CompositionLocalProvider(LocalLayoutDirection provides variant.direction) {
                    Box(Modifier.width(411.dp).height(height).background(MaterialTheme.grove.bg).testTag(ROOT_TAG)) {
                        content()
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ROOT_TAG).captureRoboImage(filePath = "$outDir/${name}_${variant.suffix}.png")
    }

    @Test
    fun banner() = plate("changed_on_server_banner", 130.dp) { ChangedOnServerBanner({}, {}) }

    @Test
    fun compare() = plate("changed_on_server_compare", 640.dp) {
        val theirs = "* TODO Plan the garden\nOrder seeds by Friday\n- tomatoes\n- basil\n"
        val mine = theirs.replace("by Friday", "this week")
        StaleCompareScreen(
            "garden.org",
            StaleCompare(mine, theirs, revision = "1", diff = computeUnifiedDiff(mine, theirs)),
            onResolve = {}, onClose = {},
        )
    }
}
