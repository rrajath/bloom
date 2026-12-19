package com.rrajath.grove.ui.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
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
import com.rrajath.grove.linkednotes.LookupSection
import com.rrajath.grove.settings.ThemePreference
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.components.LinkedNotesLookupSheetContent
import com.rrajath.grove.ui.editor.AutoLinkFileSuggestion
import com.rrajath.grove.ui.editor.AutoLinkHeadingSuggestion
import com.rrajath.grove.ui.theme.GroveTheme
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.vault.LookupUiState
import com.rrajath.grove.ui.vault.buildLookupSections
import com.rrajath.grove.ui.vault.sectionNodes
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Plates for the Linked Notes Lookup sheet body: all sections open, Dailies
 * collapsed, a query typed, no matches; in Bloom Light, Bloom Dark and RTL.
 * Built through the real [buildLookupSections] / [sectionNodes], so the plates
 * show the order and sections the sheet would.
 *
 * Record goldens:  `./gradlew :app:recordRoborazziDebug`
 * Verify goldens:  `./gradlew :app:verifyRoborazziDebug`
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp-xxhdpi")
class LinkedNotesLookupSheetScreenshotTest(private val variant: Variant) {

    enum class Variant(val suffix: String, val theme: ThemePreference, val direction: LayoutDirection) {
        BLOOM_LIGHT("bloom_light", ThemePreference.BLOOMLIGHT, LayoutDirection.Ltr),
        BLOOM_DARK("bloom_dark", ThemePreference.BLOOMDARK, LayoutDirection.Ltr),
        BLOOM_LIGHT_RTL("bloom_light_rtl", ThemePreference.BLOOMLIGHT, LayoutDirection.Rtl),
    }

    companion object {
        private const val ROOT_TAG = "lookup_sheet_screenshot_root"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants(): List<Array<Any>> = Variant.entries.map { arrayOf(it) }

        private val index = listOf(
            AutoLinkFileSuggestion("roam/bayes.org", "Bayesian stats", "f-bayes"),
            AutoLinkHeadingSuggestion("roam/bayes.org", 6, "Priors", "h-priors"),
            AutoLinkHeadingSuggestion("roam/bayes.org", 12, "Likelihood functions", "h-like"),
            AutoLinkFileSuggestion("roam/zettel.org", "Zettelkasten", "f-zettel"),
            AutoLinkFileSuggestion("roam/atomic.org", "atomic notes", "f-atomic"),
            AutoLinkFileSuggestion("roam/daily/2026-12-17.org", "2026-12-17", "d-17"),
            AutoLinkFileSuggestion("roam/daily/2026-12-18.org", "2026-12-18", "d-18"),
            AutoLinkHeadingSuggestion("roam/daily/2026-12-18.org", 4, "Standup", "d-18-standup"),
        )
        private val titles = mapOf(
            "roam/bayes.org" to "Bayesian stats",
            "roam/daily/2026-12-18.org" to "2026-12-18",
        )
        private val sections = buildLookupSections(index, folder = "roam", dailiesDir = "roam/daily", fileTitles = titles)
        private val recent = listOf("h-priors", "f-zettel")
    }

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun lookup_sheet_expanded() = capture("lookup_sheet_expanded", query = "", collapsed = emptySet())

    @Test
    fun lookup_sheet_dailies_collapsed() =
        capture("lookup_sheet_dailies_collapsed", query = "", collapsed = setOf(LookupSection.DAILIES))

    @Test
    fun lookup_sheet_query() = capture("lookup_sheet_query", query = "12-1", collapsed = setOf(LookupSection.DAILIES))

    @Test
    fun lookup_sheet_no_matches() = capture("lookup_sheet_no_matches", query = "quantum", collapsed = emptySet())

    private fun capture(name: String, query: String, collapsed: Set<LookupSection>) {
        val state = LookupUiState.Ready(sectionNodes(sections, recent, query, collapsed))
        composeRule.setContent {
            GroveTheme(theme = variant.theme) {
                CompositionLocalProvider(LocalLayoutDirection provides variant.direction) {
                    Box(
                        Modifier
                            .width(411.dp)
                            .height(720.dp)
                            .background(MaterialTheme.grove.surface)
                            .padding(top = 16.dp)
                            .testTag(ROOT_TAG),
                    ) {
                        LinkedNotesLookupSheetContent(
                            state = state,
                            query = query,
                            onQueryChange = {},
                            onToggleSection = {},
                            onPick = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val outDir = System.getProperty("roborazzi.output.dir") ?: "src/test/snapshots/images"
        composeRule.onNodeWithTag(ROOT_TAG).captureRoboImage(filePath = "$outDir/${name}_${variant.suffix}.png")
    }
}
