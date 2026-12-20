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
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.ThemePreference
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.screens.settings.IGNORE_HELP_BUTTON_TAG
import com.rrajath.grove.ui.screens.settings.IGNORE_LIST_FIELD_TAG
import com.rrajath.grove.ui.screens.settings.SettingsNotebooksScreen
import com.rrajath.grove.ui.theme.GroveTheme
import com.rrajath.grove.ui.theme.grove
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Plates for Settings › Notebooks › Ignore list: the block with `.orgzlyignore` lines
 * read-only above this device's lines, and the ignore rules help dialog, in Bloom Light,
 * Bloom Dark, RTL, and Bloom Light at a 1.3 system font scale.
 *
 * Record goldens:  `./gradlew :app:recordRoborazziDebug`
 * Verify goldens:  `./gradlew :app:verifyRoborazziDebug`
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp-xxhdpi")
class IgnoreListSettingsScreenshotTest(private val variant: Variant) {

    enum class Variant(
        val suffix: String,
        val theme: ThemePreference,
        val direction: LayoutDirection,
        val fontScale: Float = 1f,
    ) {
        BLOOM_LIGHT("bloom_light", ThemePreference.BLOOMLIGHT, LayoutDirection.Ltr),
        BLOOM_DARK("bloom_dark", ThemePreference.BLOOMDARK, LayoutDirection.Ltr),
        BLOOM_LIGHT_RTL("bloom_light_rtl", ThemePreference.BLOOMLIGHT, LayoutDirection.Rtl),
        BLOOM_LIGHT_LARGE_FONT("bloom_light_font130", ThemePreference.BLOOMLIGHT, LayoutDirection.Ltr, fontScale = 1.3f),
    }

    companion object {
        private const val ROOT_TAG = "ignore_list_settings_screenshot_root"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants(): List<Array<Any>> = Variant.entries.map { arrayOf(it) }
    }

    @get:Rule
    val composeRule = createComposeRule()

    private val outDir get() = System.getProperty("roborazzi.output.dir") ?: "src/test/snapshots/images"

    private fun setScreen() {
        // The system font scale, not a LocalDensity override: the help dialog draws in its own
        // window, which reads the configuration and would ignore a composition-local density.
        RuntimeEnvironment.setFontScale(variant.fontScale)
        composeRule.setContent {
            GroveTheme(theme = variant.theme) {
                CompositionLocalProvider(LocalLayoutDirection provides variant.direction) {
                    Box(Modifier.width(411.dp).height(891.dp).background(MaterialTheme.grove.bg).testTag(ROOT_TAG)) {
                        SettingsNotebooksScreen(
                            settings = GroveSettings(
                                orgzlyIgnoreText = "*\n!*/\n!todos.org\n",
                                orgzlyIgnoreReadAt = 1L,
                                ignoreList = "drafts\n!inbox.org",
                            ),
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
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun ignore_list_section() {
        setScreen()
        composeRule.onNodeWithTag(IGNORE_LIST_FIELD_TAG).performScrollTo()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ROOT_TAG).captureRoboImage(filePath = "$outDir/ignore_list_section_${variant.suffix}.png")
    }

    @Test
    fun ignore_rules_help_dialog() {
        setScreen()
        composeRule.onNodeWithTag(IGNORE_HELP_BUTTON_TAG).performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNode(isDialog()).captureRoboImage(filePath = "$outDir/ignore_rules_help_dialog_${variant.suffix}.png")
    }
}
