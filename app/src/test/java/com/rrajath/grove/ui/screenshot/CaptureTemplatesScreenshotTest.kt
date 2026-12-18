package com.rrajath.grove.ui.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.capture.TemplateKind
import com.rrajath.grove.linkednotes.LinkedNotesFeatures
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.ThemePreference
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.capture.TemplateEditScreen
import com.rrajath.grove.ui.screens.settings.CaptureTemplatesContent
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.theme.GroveTheme
import com.rrajath.grove.ui.theme.grove
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Plates for Settings > Capture Templates as sections (with the Dailies pattern-mismatch
 * warning on a row) and the Dailies template editor (read-only folder, notes, Save
 * aligned with the fields), in Bloom Light, Bloom Dark and RTL.
 *
 * Record goldens:  `./gradlew :app:recordRoborazziDebug`
 * Verify goldens:  `./gradlew :app:verifyRoborazziDebug`
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp-xxhdpi")
class CaptureTemplatesScreenshotTest(private val variant: Variant) {

    enum class Variant(val suffix: String, val theme: ThemePreference, val direction: LayoutDirection) {
        BLOOM_LIGHT("bloom_light", ThemePreference.BLOOMLIGHT, LayoutDirection.Ltr),
        BLOOM_DARK("bloom_dark", ThemePreference.BLOOMDARK, LayoutDirection.Ltr),
        BLOOM_LIGHT_RTL("bloom_light_rtl", ThemePreference.BLOOMLIGHT, LayoutDirection.Rtl),
    }

    companion object {
        private const val ROOT_TAG = "capture_templates_screenshot_root"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants(): List<Array<Any>> = Variant.entries.map { arrayOf(it) }
    }

    @get:Rule
    val composeRule = createComposeRule()

    private val env = RobolectricScreenTestEnv(vaultFiles = emptyMap(), index = false)

    @After
    fun tearDown() = env.close()

    private fun org(id: String, name: String, color: String, file: String, location: TargetLocation) =
        CaptureTemplate(id, name, color = color, targetFile = file, location = location, template = "* %?")

    private fun daily(id: String, name: String, color: String, pattern: String) = CaptureTemplate(
        id, name, color = color, targetFile = "", location = TargetLocation.BottomOfFile, template = "",
        kind = TemplateKind.DAILY, filenamePattern = pattern, newFileTemplate = "#+title: %date\n\n* %time %?",
    )

    private val templates = listOf(
        org("todo", "TODO", "amber", "tasks.org", TargetLocation.BottomOfFile),
        org("journal-entry", "Journal Entry", "green", "journal.org", TargetLocation.Datetree()),
        CaptureTemplate(
            "roam", "Roam node", color = "blue", targetFile = "", location = TargetLocation.BottomOfFile, template = "",
            kind = TemplateKind.ROAM_NODE, roamDirectory = "roam", filenamePattern = "%<%Y%m%d%H%M%S>-%(slug)",
            newFileTemplate = "#+title: %?",
        ),
        daily("journal", "Journal", "accent", "%<%Y-%m-%d>"),
        daily("log", "Log", "red", "%<%Y%m%d>"),
    )

    private fun capture(name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        composeRule.setContent {
            GroveTheme(theme = variant.theme) {
                CompositionLocalProvider(LocalLayoutDirection provides variant.direction) {
                    Box(
                        Modifier
                            .width(411.dp)
                            .height(891.dp)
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
    fun capture_templates_sections() = capture("capture_templates_sections") {
        Column(Modifier.padding(16.dp)) {
            CaptureTemplatesContent(
                settings = GroveSettings(orgRoamFolder = "", orgRoamDailiesDirectory = "org-roam/dailies"),
                linkedNotes = LinkedNotesFeatures(nodes = true, dailies = true, backlinks = false, suggestions = false, openWholeFile = false),
                templates = templates,
                onEditTemplate = {}, onAddTemplate = {}, onMove = { _, _ -> }, onDelete = {},
                onSetCaptureNotification = {},
            )
        }
    }

    @Test
    fun capture_templates_dailies_editor() {
        runBlocking {
            env.templatesRepository.upsert(templates.first { it.id == "journal" })
            env.templatesRepository.upsert(templates.first { it.id == "log" })
            env.templatesRepository.templates.first()
        }
        val vm = env.templatesViewModel()
        capture("capture_templates_dailies_editor") {
            TemplateEditScreen(templateId = "log", dailiesDirectory = "org-roam/dailies", onBack = {}, viewModel = vm)
        }
    }
}
