package com.rrajath.grove.ui.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.ThemePreference
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.components.NotebookFileField
import com.rrajath.grove.ui.screens.settings.SettingsSharingScreen
import com.rrajath.grove.ui.theme.GroveTheme
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.util.asString
import com.rrajath.grove.ui.vault.IgnoredTarget
import com.rrajath.grove.ui.vault.LocalIgnoredTargetVault
import com.rrajath.grove.vault.IgnorePatterns
import com.rrajath.grove.vault.JvmFileStore
import com.rrajath.grove.vault.Vault
import java.nio.file.Files
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Plates for the "in your ignore list" hint on save-target settings (task 6.4): the
 * caption under a settings row (Settings › Sharing) and the line under a notebook field
 * (the capture template's Target file), in Bloom Light, Bloom Dark and RTL.
 *
 * Record goldens:  `./gradlew :app:recordRoborazziDebug`
 * Verify goldens:  `./gradlew :app:verifyRoborazziDebug`
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp-xxhdpi")
class IgnoredTargetHintScreenshotTest(private val variant: Variant) {

    enum class Variant(val suffix: String, val theme: ThemePreference, val direction: LayoutDirection) {
        BLOOM_LIGHT("bloom_light", ThemePreference.BLOOMLIGHT, LayoutDirection.Ltr),
        BLOOM_DARK("bloom_dark", ThemePreference.BLOOMDARK, LayoutDirection.Ltr),
        BLOOM_LIGHT_RTL("bloom_light_rtl", ThemePreference.BLOOMLIGHT, LayoutDirection.Rtl),
    }

    companion object {
        private const val ROOT_TAG = "ignored_target_hint_screenshot_root"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants(): List<Array<Any>> = Variant.entries.map { arrayOf(it) }
    }

    @get:Rule
    val composeRule = createComposeRule()

    /** A vault whose rules hide `inbox.org`. */
    private val vault = MutableStateFlow<Vault?>(
        Vault(JvmFileStore(Files.createTempDirectory("ignored-hint").toFile(), IgnorePatterns("inbox.org"))),
    )

    private fun capture(name: String, height: Int, content: @Composable () -> Unit) {
        composeRule.setContent {
            GroveTheme(theme = variant.theme) {
                CompositionLocalProvider(
                    LocalLayoutDirection provides variant.direction,
                    LocalIgnoredTargetVault provides vault,
                ) {
                    Box(
                        Modifier
                            .width(411.dp)
                            .height(height.dp)
                            .background(MaterialTheme.grove.bg)
                            .testTag(ROOT_TAG),
                    ) { content() }
                }
            }
        }
        composeRule.waitForIdle()
        val outDir = System.getProperty("roborazzi.output.dir") ?: "src/test/snapshots/images"
        composeRule.onNodeWithTag(ROOT_TAG).captureRoboImage(filePath = "$outDir/${name}_${variant.suffix}.png")
    }

    @Test
    fun ignored_target_hint_sharing_settings() = capture("ignored_target_hint_sharing_settings", 420) {
        SettingsSharingScreen(
            settings = GroveSettings(shareTargetFile = "inbox"),
            onBack = {}, onOpenShareTargetPicker = {}, onSetShareInsertPlacement = {},
            onSetFetchSharedLinkTitles = {},
        )
    }

    @Test
    fun ignored_target_hint_notebook_field() = capture("ignored_target_hint_notebook_field", 140) {
        NotebookFileField(
            value = "inbox.org",
            onValueChange = {},
            notebooks = listOf("inbox.org"),
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            hint = IgnoredTarget.ignoredHint().asString(),
        )
    }
}
