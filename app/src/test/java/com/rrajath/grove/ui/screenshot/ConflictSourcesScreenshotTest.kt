package com.rrajath.grove.ui.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.rrajath.grove.settings.ThemePreference
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.sync.ConflictSource
import com.rrajath.grove.sync.FileConflict
import com.rrajath.grove.sync.FileVersion
import com.rrajath.grove.ui.screens.ConflictMarkerBanner
import com.rrajath.grove.ui.screens.ConflictTopBar
import com.rrajath.grove.ui.screens.FileConflictChoices
import com.rrajath.grove.ui.screens.RefusedDeleteNotice
import com.rrajath.grove.ui.screens.SourcedConflictChoices
import com.rrajath.grove.ui.theme.GroveTheme
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.vault.ConflictUiState
import com.rrajath.grove.ui.vault.computeUnifiedDiff
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDateTime
import java.time.ZoneId

/** The conflict screen per source, stacked for large text, and the outline banner and dialog around it. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp-xxhdpi")
class ConflictSourcesScreenshotTest(private val variant: Variant) {

    enum class Variant(val suffix: String, val theme: ThemePreference, val direction: LayoutDirection) {
        BLOOM_LIGHT("bloom_light", ThemePreference.BLOOMLIGHT, LayoutDirection.Ltr),
        BLOOM_DARK("bloom_dark", ThemePreference.BLOOMDARK, LayoutDirection.Ltr),
        BLOOM_LIGHT_RTL("bloom_light_rtl", ThemePreference.BLOOMLIGHT, LayoutDirection.Rtl),
    }

    companion object {
        private const val ROOT_TAG = "conflict_sources_screenshot_root"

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

    private fun screen(name: String, source: ConflictSource, height: Dp = 560.dp, fontScale: Float = 1f) =
        plate(name, height) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                Column {
                    ConflictTopBar("journal.org") {}
                    Column(Modifier.padding(16.dp)) {
                        val current = "* 2026-12-22 Tuesday\nWalked to the river.\n"
                        val copy = "* 2026-12-22 Tuesday\nWalked to the lake.\n"
                        SourcedConflictChoices(
                            ConflictUiState.Loaded(
                                fileName = "journal.org",
                                currentText = current,
                                copyText = copy,
                                diff = computeUnifiedDiff(current, copy),
                                copyLabel = "2026-12-22 10:15",
                                source = source,
                            ),
                        ) {}
                    }
                }
            }
        }

    @Test
    fun server() = screen("conflict_server", ConflictSource.SERVER_SYNC)

    @Test
    fun nextcloud() = screen("conflict_nextcloud", ConflictSource.NEXTCLOUD)

    @Test
    fun seafile() = screen("conflict_seafile", ConflictSource.SEAFILE)

    @Test
    fun syncthing() = screen("conflict_syncthing", ConflictSource.SYNCTHING)

    @Test
    fun stacked() = screen("conflict_stacked", ConflictSource.SERVER_SYNC, height = 860.dp, fontScale = 1.5f)

    private fun file(name: String, here: FileVersion?) = plate(name, 560.dp) {
        Column {
            ConflictTopBar("data/3f/2504e0/harbour photo.jpg") {}
            Column(Modifier.padding(16.dp)) {
                FileConflictChoices(
                    ConflictUiState.File("data/3f/2504e0/harbour photo.jpg", FileConflict(here, version(2_516_582, 9))), {}, {},
                )
            }
        }
    }

    private fun version(size: Long, hour: Int) = FileVersion(
        size, LocalDateTime.of(2026, 12, 22, hour, 15).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
    )

    @Test
    fun attachment() = file("conflict_attachment", version(1_887_437, 14))

    @Test
    fun attachmentDeleted() = file("conflict_attachment_deleted", null)

    @Test
    fun outlineBanner() = plate("conflict_outline_banner", 130.dp) {
        ConflictMarkerBanner(ConflictSource.SERVER_SYNC, {}, Modifier.padding(10.dp))
    }

    @Test
    fun refusedDelete() = plate("conflict_refused_delete", 220.dp) {
        Box(Modifier.padding(20.dp)) { RefusedDeleteNotice("work/journal (conflicted copy 2026-12-22 101500).org") {} }
    }
}
