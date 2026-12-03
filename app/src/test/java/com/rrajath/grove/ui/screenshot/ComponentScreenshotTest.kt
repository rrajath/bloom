package com.rrajath.grove.ui.screenshot

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.takahirom.roborazzi.captureRoboImage
import com.rrajath.grove.attach.AttachmentBase
import com.rrajath.grove.attach.LocalAttachment
import com.rrajath.grove.clock.ClockId
import com.rrajath.grove.clock.RunningClock
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.settings.ThemePreference
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.attach.AttachmentChip
import com.rrajath.grove.ui.components.BrandMark
import com.rrajath.grove.ui.components.BrandMarkGlyph
import com.rrajath.grove.ui.components.MonogramTile
import com.rrajath.grove.ui.components.Pill
import com.rrajath.grove.ui.components.SegmentedControl
import com.rrajath.grove.ui.components.StateChip
import com.rrajath.grove.ui.components.clock.ClockControl
import com.rrajath.grove.ui.components.clock.ClockStrip
import com.rrajath.grove.ui.components.clock.LiveClock
import com.rrajath.grove.ui.components.clock.LiveClockPill
import com.rrajath.grove.ui.components.clock.LocalClockNow
import com.rrajath.grove.ui.components.clock.NotebooksClockBanner
import com.rrajath.grove.ui.components.clock.ReadClockChip
import com.rrajath.grove.ui.components.clock.SidebarClockCard
import com.rrajath.grove.ui.screens.ReadModeBreadcrumb
import com.rrajath.grove.ui.screens.settings.RowDivider
import com.rrajath.grove.ui.screens.settings.SectionLabel
import com.rrajath.grove.ui.screens.settings.SettingsGroup
import com.rrajath.grove.ui.screens.settings.SettingsRow
import com.rrajath.grove.ui.screens.settings.ToggleRow
import com.rrajath.grove.ui.theme.GroveTheme
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.grove
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDateTime

/**
 * Component-level Roborazzi screenshot tests covering the reusable primitives
 * specified in `internal-docs/DESIGN_SYSTEM.md` (tiles, chips, clock components,
 * breadcrumb, settings rows) across Bloom Light, Bloom Dark, and RTL.
 *
 * Record goldens:  `./gradlew :app:recordRoborazziDebug`
 * Verify goldens:  `./gradlew :app:verifyRoborazziDebug`
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp-xxhdpi")
class ComponentScreenshotTest(
    private val variant: ComponentVariant,
) {
    enum class ComponentVariant(
        val suffix: String,
        val theme: ThemePreference,
        val direction: LayoutDirection,
    ) {
        BLOOM_LIGHT("bloom_light", ThemePreference.BLOOMLIGHT, LayoutDirection.Ltr),
        BLOOM_DARK("bloom_dark", ThemePreference.BLOOMDARK, LayoutDirection.Ltr),
        BLOOM_LIGHT_RTL("bloom_light_rtl", ThemePreference.BLOOMLIGHT, LayoutDirection.Rtl),
    }

    companion object {
        private val FIXED_NOW = LocalDateTime.of(2026, 12, 1, 14, 33, 13)
        private val FIXED_CLOCK_START = LocalDateTime.of(2026, 12, 1, 14, 8, 0)
        private const val ROOT_TAG = "component_screenshot_root"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants(): List<Array<Any>> = ComponentVariant.entries.map { arrayOf(it) }
    }

    @get:Rule
    val composeRule = createComposeRule()

    private fun capture(
        name: String,
        width: Dp = 411.dp,
        content: @Composable () -> Unit,
    ) {
        composeRule.setContent {
            GroveTheme(theme = variant.theme) {
                CompositionLocalProvider(
                    LocalLayoutDirection provides variant.direction,
                    LocalClockNow provides FIXED_NOW,
                ) {
                    Surface(
                        color = MaterialTheme.grove.bg,
                        modifier = Modifier
                            .width(width)
                            .testTag(ROOT_TAG),
                    ) {
                        Box(Modifier.padding(16.dp)) {
                            content()
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val outDir = System.getProperty("roborazzi.output.dir") ?: "src/test/snapshots/images"
        composeRule
            .onNodeWithTag(ROOT_TAG)
            .captureRoboImage(
                filePath = "$outDir/${name}_${variant.suffix}.png",
            )
    }

    @Test
    fun tiles_monogram_and_brand_mark() = capture("tiles_monogram_and_brand_mark") {
        val c = MaterialTheme.grove
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BrandMark(tileSize = 56.dp)
                BrandMark(tileSize = 40.dp)
                BrandMark(tileSize = 36.dp, tileColor = c.surface2, barColor = c.ink2)
                BrandMarkGlyph(size = 28.dp, color = c.ink3)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MonogramTile(letter = "W", colorKey = "green")
                MonogramTile(letter = "P", colorKey = "blue")
                MonogramTile(letter = "I", colorKey = "amber")
                MonogramTile(letter = "R", colorKey = "red")
                MonogramTile(letter = "J", colorKey = "accent")
                MonogramTile(letter = "N", colorKey = "neutral")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                MonogramTile(
                    letter = "Q",
                    colorKey = "accent",
                    size = 44.dp,
                    cornerRadius = 13.dp,
                    dashedBorder = true,
                    addBadge = true,
                )
                MonogramTile(
                    letter = "T",
                    colorKey = "green",
                    size = 44.dp,
                    cornerRadius = 13.dp,
                    dashedBorder = true,
                    addBadge = true,
                )
                MonogramTile(
                    letter = "M",
                    colorKey = "blue",
                    size = 44.dp,
                    cornerRadius = 13.dp,
                    dashedBorder = true,
                    addBadge = true,
                )
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Test
    fun chips_pills_states_and_attachments() = capture("chips_pills_states_and_attachments") {
        val c = MaterialTheme.grove
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Pill(text = "Modified", fg = c.amber, bg = c.amberSoft)
                Pill(text = "Synced", fg = c.green, bg = c.greenSoft)
                Pill(text = "1 conflict", fg = c.red, bg = c.redSoft)
                Pill(text = "Experimental", fg = c.amber, bg = c.amberSoft)
                Pill(text = "trip", fg = c.accent, bg = c.accentSoft, outline = true)
                Pill(text = "work", fg = c.accent, bg = c.accentSoft, outline = true)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StateChip(label = "TODO", active = true, fg = c.amber, bg = c.amberSoft, onClick = {})
                StateChip(label = "NEXT", active = false, fg = c.blue, bg = c.blueSoft, onClick = {})
                StateChip(label = "DONE", active = true, fg = c.green, bg = c.greenSoft, onClick = {})
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AttachmentChip(
                    link = LocalAttachment(AttachmentBase.ATTACH_DIR, "itinerary.pdf", isImage = false, label = "itinerary.pdf"),
                    label = "itinerary.pdf",
                    missing = false,
                )
                AttachmentChip(
                    link = LocalAttachment(AttachmentBase.ATTACH_DIR, "receipt.png", isImage = false, label = "receipt.png"),
                    label = "receipt.png",
                    missing = false,
                )
                AttachmentChip(
                    link = LocalAttachment(AttachmentBase.ATTACH_DIR, "old-notes.pdf", isImage = false, label = "old-notes.pdf"),
                    label = "old-notes.pdf",
                    missing = true,
                )
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Test
    fun clock_strip_and_chips() = capture("clock_strip_and_chips") {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ClockStrip(control = ClockControl.Idle(onIn = {}))
            ClockStrip(
                control = ClockControl.Running(
                    start = FIXED_CLOCK_START,
                    closedMinutes = 75,
                    onOut = {},
                    onCancel = {},
                ),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ReadClockChip(
                    runningStart = null,
                    closedMinutes = 0,
                    loggedMinutes = 0,
                    onClockIn = {},
                    onClockOut = {},
                    onCancel = {},
                )
                ReadClockChip(
                    runningStart = null,
                    closedMinutes = 80,
                    loggedMinutes = 80,
                    onClockIn = {},
                    onClockOut = {},
                    onCancel = {},
                )
                ReadClockChip(
                    runningStart = FIXED_CLOCK_START,
                    closedMinutes = 75,
                    loggedMinutes = 75,
                    onClockIn = {},
                    onClockOut = {},
                    onCancel = {},
                )
                LiveClockPill(start = FIXED_CLOCK_START)
            }
        }
    }

    @Test
    fun clock_cards_sidebar_and_notebooks() = capture("clock_cards_sidebar_and_notebooks") {
        val live = LiveClock(
            clock = RunningClock(
                id = ClockId("projects/bloom.org", FIXED_CLOCK_START),
                lineIndex = 4,
                title = "Draft release notes for 1.12",
                keyword = "TODO",
            ),
            closedMinutes = 75,
        )
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            SidebarClockCard(
                live = live,
                onOpen = {},
                onClockOut = {},
                onCancel = {},
            )
            NotebooksClockBanner(
                live = live,
                onOpen = {},
                onClockOut = {},
                onCancel = {},
            )
        }
    }

    @Test
    fun breadcrumb_read_mode() = capture("breadcrumb_read_mode") {
        val doc = OrgParser.parse(
            """
            * Q4 Planning
            ** Mobile release
            *** Cut candidate build
            """.trimIndent(),
        )
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ReadModeBreadcrumb(
                fileName = "projects/acme.org",
                path = doc.headlines.take(2),
                onOpenBreadcrumb = {},
                onOpenNotebooks = {},
                modifier = Modifier.fillMaxWidth(),
            )
            ReadModeBreadcrumb(
                fileName = "inbox.org",
                path = doc.headlines.take(1),
                onOpenBreadcrumb = {},
                onOpenNotebooks = null,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    @Test
    fun segmented_control_custom_accent() = capture("segmented_control_custom_accent") {
        val c = MaterialTheme.grove
        // The Dates screen's cookie unit control: five options, pill in the tab's accent.
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SegmentedControl(
                options = listOf("h", "d", "w", "m", "y"),
                selectedIndex = 1,
                onSelect = {},
                modifier = Modifier.width(220.dp),
                activeColor = c.blue,
            )
            SegmentedControl(
                options = listOf("h", "d", "w", "m", "y"),
                selectedIndex = 0,
                onSelect = {},
                modifier = Modifier.width(220.dp),
                activeColor = c.red,
            )
        }
    }

    @Test
    fun settings_rows_and_controls() = capture("settings_rows_and_controls") {
        val c = MaterialTheme.grove
        Column {
            SectionLabel(text = "Look and feel")
            SettingsGroup {
                SettingsRow(
                    label = "Attachments",
                    description = "Copy files into org-attach folders",
                    labelBadge = { Pill(text = "Experimental", fg = c.amber, bg = c.amberSoft) },
                    onClick = {},
                ) {
                    Text("data/", fontFamily = PlexMono, fontSize = 12.sp, color = c.ink2)
                }
                RowDivider()
                ToggleRow(
                    label = "Auto-save notes",
                    description = "Save edits 5 seconds after typing stops",
                    checked = true,
                    onToggle = {},
                )
                RowDivider()
                ToggleRow(
                    label = "Show property drawers",
                    checked = false,
                    onToggle = {},
                )
                RowDivider()
                SettingsRow(
                    label = "Text size",
                    description = "Applies across all screens",
                ) {
                    SegmentedControl(
                        options = listOf("Small", "Medium", "Large"),
                        selectedIndex = 1,
                        onSelect = {},
                        modifier = Modifier.width(228.dp),
                    )
                }
                RowDivider()
                SettingsRow(
                    label = "Sync app icon with theme",
                    description = "Requires Android 8.0 or newer",
                    enabled = false,
                ) {
                    Text("Off", fontFamily = PlexMono, fontSize = 12.sp, color = c.ink3)
                }
            }
        }
    }
}
