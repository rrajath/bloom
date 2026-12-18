package com.rrajath.grove.ui.dailies

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.rrajath.grove.AppDispatchers
import com.rrajath.grove.capture.DefaultTemplates
import com.rrajath.grove.dailies.DailiesConfig
import com.rrajath.grove.settings.FontSizePreference
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.support.waitUntilRealTime
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * RR-331: tapping an empty day's "start typing" prompt opens the new note in Edit
 * mode with the editor focused (keyboard up) and the cursor on the last line, a
 * blank line under the header, so the user can type straight away.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class DailyNewDayFocusTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var env: RobolectricScreenTestEnv
    private val day = LocalDate.of(2026, 12, 10)

    @Before
    fun setUp() {
        env = RobolectricScreenTestEnv(vaultFiles = emptyMap(), index = false)
    }

    @After
    fun tearDown() = env.close()

    private val editorField = hasSetTextAction()

    @Test
    fun tappingAnEmptyDayFocusesTheEditorWithTheCursorOnTheLastLine() {
        val dailies = DailiesViewModel(
            env.vaultFlow,
            flowOf(DailiesConfig.of("journal", DefaultTemplates.all)),
            AppDispatchers(),
            orgIds = { n -> List(n) { "ID-$it" } },
        )
        val editor = env.editorViewModel()
        composeRule.setGroveContent {
            DailyNoteScreen(
                initialDate = day,
                onBack = {},
                onOpenNote = {},
                onOpenOutline = {},
                showBacklinks = false,
                roamSuggestionsEnabled = false,
                showPreface = true,
                showPropertyDrawers = true,
                readModeFontSize = FontSizePreference.MEDIUM,
                editModeFontSize = FontSizePreference.MEDIUM,
                capitalizeHeadings = false,
                highlightCurrentLine = false,
                dailiesViewModel = dailies,
                documentViewModel = env.documentViewModel(),
                editorViewModel = editor,
            )
        }
        composeRule.waitUntilRealTime {
            composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text))
                .fetchSemanticsNodes().any { n ->
                    n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { "start typing" in it.text }
                }
        }

        composeRule.onNodeWithText("start typing", substring = true).performClick()

        composeRule.waitUntilRealTime {
            composeRule.onAllNodes(editorField and SemanticsMatcher.expectValue(SemanticsProperties.Focused, true))
                .fetchSemanticsNodes().isNotEmpty()
        }
        // The field's semantics text carries the editor's visual bottom-margin lines,
        // so the buffer is the text; the field's selection is the cursor.
        val text = editor.state.value.buffer
        val selection = composeRule.onNode(editorField).fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
        assertTrue(text, text.endsWith("#+title: 2026-12-10\n\n"))
        assertEquals(text.length, selection.start)
        assertEquals(text.length, selection.end)
    }
}
