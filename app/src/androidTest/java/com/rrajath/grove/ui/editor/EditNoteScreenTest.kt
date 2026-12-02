package com.rrajath.grove.ui.editor

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.testing.OrgFixtures
import com.rrajath.grove.ui.support.ScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.vault.NoteRef
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device-only IME / insets check for [EditNoteScreen]. Editor logic (loading,
 * raw org table source, dirty indicator, saving) lives in
 * `EditNoteScreenRobolectricTest`.
 */
@RunWith(AndroidJUnit4::class)
class EditNoteScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var env: ScreenTestEnv
    private val editorVm by lazy { env.editorViewModel() }
    private val refileVm by lazy { env.documentViewModel() }

    private val shipLine =
        OrgParser.parse(OrgFixtures.PROJECTS).headlines.first { it.title.startsWith("Ship v2") }.lineIndex

    @Before
    fun setUp() {
        env = ScreenTestEnv()
        env.fakeSettings.update { it.copy(autoSaveNotes = false) }
    }

    @After
    fun tearDown() {
        env.close()
    }

    @Test
    fun editorFieldAndSaveStayLaidOutWithImeInsets() {
        composeRule.setGroveContent {
            EditNoteScreen(
                noteRef = NoteRef("projects.org", shipLine),
                onBack = {},
                onSwitchToRead = {},
                viewModel = editorVm,
                refileViewModel = refileVm,
            )
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Ship v2 release", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }

        val field = composeRule.onNodeWithTag("edit_note_field")
        field.performClick()
        field.performTextInput(" IME")
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithTag("edit_note_save").fetchSemanticsNodes().isNotEmpty()
        }

        val root = composeRule.onRoot().getUnclippedBoundsInRoot()
        val fieldBounds = field.getUnclippedBoundsInRoot()
        val saveBounds = composeRule.onNodeWithTag("edit_note_save").getUnclippedBoundsInRoot()

        field.assertIsDisplayed()
        assertTrue("edit field width > 0", fieldBounds.width.value > 0f)
        assertTrue("edit field height > 0", fieldBounds.height.value > 0f)
        assertTrue("save button inside viewport", saveBounds.bottom <= root.bottom && saveBounds.right <= root.right)
    }
}
