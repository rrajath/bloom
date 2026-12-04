package com.rrajath.grove.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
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
 * Device-only text measurement & rendering checks for [ReadNoteScreen] on
 * API 23 and API 36 (real font metrics on OrgTable and large-subtree scrolling).
 * AST rendering and markup assertions live in `ReadNoteScreenRobolectricTest`.
 */
@RunWith(AndroidJUnit4::class)
class ReadNoteScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var env: ScreenTestEnv
    private val vm by lazy { env.documentViewModel() }

    @Before
    fun setUp() {
        env = ScreenTestEnv()
    }

    @After
    fun tearDown() {
        env.close()
    }

    private fun lineOf(fixture: String, titlePrefix: String): Int =
        OrgParser.parse(fixture).headlines.first { it.title.startsWith(titlePrefix) }.lineIndex

    @Test
    fun orgTableMeasuresNonZeroCellBoundsOnDevice() {
        composeRule.setGroveContent {
            ReadNoteScreen(
                noteRef = NoteRef("table.org", lineOf(OrgFixtures.TABLE, "Quarterly numbers")),
                onBack = {},
                onOpenNote = {},
                onEdit = {},
                viewModel = vm,
            )
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("org_table").fetchSemanticsNodes().isNotEmpty()
        }
        val tableBounds = composeRule.onNodeWithTag("org_table").getUnclippedBoundsInRoot()
        assertTrue("org_table width > 0", tableBounds.width.value > 0f)
        assertTrue("org_table height > 0", tableBounds.height.value > 0f)

        val cell = composeRule.onNodeWithText("Revenue", substring = true)
        cell.assertIsDisplayed()
        val cellBounds = cell.getUnclippedBoundsInRoot()
        assertTrue("cell width > 0", cellBounds.width.value > 0f)
        assertTrue("cell height > 0", cellBounds.height.value > 0f)
    }

    @Test
    fun largeSubtreeScrollsOnDeviceWithoutCrashing() {
        composeRule.setGroveContent {
            ReadNoteScreen(
                noteRef = NoteRef("large-subtree.org", lineOf(OrgFixtures.LARGE_SUBTREE, "Everything")),
                onBack = {},
                onOpenNote = {},
                onEdit = {},
                viewModel = vm,
            )
        }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("read_note_scroll").fetchSemanticsNodes().isNotEmpty()
        }
        repeat(3) {
            composeRule.onNodeWithTag("read_note_scroll").performTouchInput { swipeUp() }
            composeRule.waitForIdle()
        }
        composeRule.onNodeWithTag("read_note_screen").assertIsDisplayed()
    }
}
