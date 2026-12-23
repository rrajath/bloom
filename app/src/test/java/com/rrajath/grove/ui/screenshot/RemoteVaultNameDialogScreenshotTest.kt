package com.rrajath.grove.ui.screenshot

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import com.github.takahirom.roborazzi.captureRoboImage
import com.rrajath.grove.capture.FilenameValidation
import com.rrajath.grove.settings.ThemePreference
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.components.NameDialog
import com.rrajath.grove.ui.theme.GroveTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The name dialog refusing a name in a vault on a server. A class of its own, without a screen-size
 * qualifier: with one, a dialog that has a text field never goes idle under Robolectric.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class)
class RemoteVaultNameDialogScreenshotTest(private val variant: Variant) {

    enum class Variant(val suffix: String, val theme: ThemePreference, val direction: LayoutDirection) {
        BLOOM_LIGHT("bloom_light", ThemePreference.BLOOMLIGHT, LayoutDirection.Ltr),
        BLOOM_DARK("bloom_dark", ThemePreference.BLOOMDARK, LayoutDirection.Ltr),
        BLOOM_LIGHT_RTL("bloom_light_rtl", ThemePreference.BLOOMLIGHT, LayoutDirection.Rtl),
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants(): List<Array<Any>> = Variant.entries.map { arrayOf(it) }
    }

    @get:Rule
    val composeRule = createComposeRule()

    private fun plate(name: String, typed: String) {
        composeRule.setContent {
            GroveTheme(theme = variant.theme) {
                CompositionLocalProvider(LocalLayoutDirection provides variant.direction) {
                    NameDialog(
                        title = "New notebook", initial = typed, confirmLabel = "Create", filenameSuffix = ".org",
                        validate = { FilenameValidation.errorForNewNotebook(it, onServer = true) },
                        onDismiss = {}, onConfirm = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val outDir = System.getProperty("roborazzi.output.dir") ?: "src/test/snapshots/images"
        composeRule.onNode(isDialog()).captureRoboImage(filePath = "$outDir/${name}_${variant.suffix}.png")
    }

    @Test
    fun forbidden_character() = plate("server_name_forbidden_character", "q4: plan")

    @Test
    fun control_character() = plate("server_name_control_character", "no\u0007tes")
}
