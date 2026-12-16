package com.rrajath.grove.ui.screenshot

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import com.rrajath.grove.capture.ShareIntake
import com.rrajath.grove.capture.SharedPayload
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.settings.ThemePreference
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.capture.ShareSheetActions
import com.rrajath.grove.ui.capture.ShareSheetContent
import com.rrajath.grove.ui.capture.ShareSheetDragHandle
import com.rrajath.grove.ui.capture.ShareSheetModel
import com.rrajath.grove.ui.capture.ShareSheetState
import com.rrajath.grove.ui.theme.GroveTheme
import com.rrajath.grove.ui.theme.grove
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Plates for the share sheet (mockup `internal/share-sheet/index.html`): its
 * open states (a URL, a URL with a quote, a URL whose title came in the text, no share templates, a full template
 * dock) and the one-tap saved confirmation, in Bloom and Grove themes and RTL.
 *
 * Record goldens:  `./gradlew :app:recordRoborazziDebug`
 * Verify goldens:  `./gradlew :app:verifyRoborazziDebug`
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp-xxhdpi")
class ShareSheetScreenshotTest(private val variant: Variant) {

    enum class Variant(val suffix: String, val theme: ThemePreference, val direction: LayoutDirection) {
        BLOOM_LIGHT("bloom_light", ThemePreference.BLOOMLIGHT, LayoutDirection.Ltr),
        BLOOM_DARK("bloom_dark", ThemePreference.BLOOMDARK, LayoutDirection.Ltr),
        BLOOM_LIGHT_RTL("bloom_light_rtl", ThemePreference.BLOOMLIGHT, LayoutDirection.Rtl),
        GROVE_LIGHT("grove_light", ThemePreference.LIGHT, LayoutDirection.Ltr),
        GROVE_DARK("grove_dark", ThemePreference.DARK, LayoutDirection.Ltr),
    }

    companion object {
        private const val ROOT_TAG = "share_sheet_screenshot_root"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants(): List<Array<Any>> = Variant.entries.map { arrayOf(it) }
    }

    @get:Rule
    val composeRule = createComposeRule()

    private val noop = ShareSheetActions({}, {}, {}, {}, {}, {})

    private val url = SharedPayload(
        text = "How to take smart notes https://example.com/smart-notes",
        url = "https://example.com/smart-notes",
        subject = "How to take smart notes",
    )

    private val quote = SharedPayload(
        text = "Writing is not the outcome of thinking; it is the medium in which thinking takes place.",
        url = "https://example.com/zettel",
        subject = "The Zettelkasten method",
        body = "Writing is not the outcome of thinking; it is the medium in which thinking takes place.",
    )

    /** A browser that puts the page title in the text instead of the subject: a link preview, not a quote. */
    private val titleInText = SharedPayload.from(null, "How to take smart notes\nhttps://example.com/smart-notes")

    private fun template(id: String, name: String, color: String?, file: String = "reading.org") = CaptureTemplate(
        id = id,
        name = name,
        color = color,
        targetFile = file,
        location = TargetLocation.BottomOfFile,
        template = "* [[%shared_url][%shared_text]]",
    )

    private val three = listOf(
        template("lit", "Literature", "blue"),
        template("read", "Read later", "amber"),
        template("idea", "Idea", "green", file = "ideas.org"),
    )

    private val six = three + listOf(
        template("quote", "Quote", "accent"),
        template("recipe", "Recipe", "red", file = "cooking.org"),
        template("watch", "Watch", null),
    )

    private fun capture(name: String, model: ShareSheetModel) {
        composeRule.setContent {
            GroveTheme(theme = variant.theme) {
                CompositionLocalProvider(LocalLayoutDirection provides variant.direction) {
                    Surface(
                        color = MaterialTheme.grove.surface,
                        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                        modifier = Modifier.width(411.dp).testTag(ROOT_TAG),
                    ) {
                        Column {
                            ShareSheetDragHandle()
                            ShareSheetContent(model, noop)
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val outDir = System.getProperty("roborazzi.output.dir") ?: "src/test/snapshots/images"
        composeRule.onNodeWithTag(ROOT_TAG).captureRoboImage(filePath = "$outDir/${name}_${variant.suffix}.png")
    }

    private fun open(payload: SharedPayload, templates: List<CaptureTemplate>) =
        ShareSheetModel(payload, ShareSheetState.Open, "inbox › Links", templates)

    @Test
    fun share_sheet_url() = capture("share_sheet_url", open(url, three))

    @Test
    fun share_sheet_url_with_quote() = capture("share_sheet_url_with_quote", open(quote, three))

    @Test
    fun share_sheet_url_title_in_text() = capture("share_sheet_url_title_in_text", open(titleInText, three))

    /** RR-317: Firefox's text-selection Share (no URL, subject "Share via") with %shared_url templates. */
    @Test
    fun share_sheet_quote_no_link() = capture(
        "share_sheet_quote_no_link",
        open(SharedPayload.from("Share via", "Writing is not the outcome of thinking; it is the medium in which thinking takes place."), three),
    )

    @Test
    fun share_sheet_no_templates() = capture("share_sheet_no_templates", open(url, emptyList()))

    @Test
    fun share_sheet_six_templates() = capture("share_sheet_six_templates", open(url, six))

    /** A two-line name and a name past three lines (ellipsized on the third), top-aligned with a short one. */
    @Test
    fun share_sheet_long_names() = capture(
        "share_sheet_long_names",
        open(
            url,
            listOf(
                template("idea", "Idea", "green", file = "ideas.org"),
                template("read", "Reading list for later", "amber"),
                template("long", "A template name so long that it cannot fit in three lines on a tile", "blue"),
                template("quote", "Quote", "accent"),
            ),
        ),
    )

    @Test
    fun share_sheet_saved() = capture(
        "share_sheet_saved",
        ShareSheetModel(
            url,
            ShareSheetState.SavedTemplate(
                "lit",
                "Literature",
                ShareIntake.SavedEntry(
                    fileName = "reading.org",
                    lineIndex = 4,
                    title = "[[https://example.com/smart-notes][How to take smart notes]]",
                    id = null,
                    entryText = "* [[https://example.com/smart-notes][How to take smart notes]]",
                ),
            ),
            "inbox",
            three,
        ),
    )
}
