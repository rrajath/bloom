package com.rrajath.grove.ui.capture

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.LayoutDirection
import com.rrajath.grove.capture.TemplateKind
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.theme.GroveTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The template editor's folder fields under a linked notes folder (task 7.2): a Roam
 * node template's folder lists only subfolders of the linked notes folder, relative to
 * it, in LTR and RTL; a Dailies template shows the full vault path read-only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h2400dp")
class TemplateFolderFieldRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val env = RobolectricScreenTestEnv(
        vaultFiles = mapOf(
            "inbox.org" to "* a\n",
            "org-roam/idea.org" to "#+title: Idea\n",
            "org-roam/refs/book.org" to "#+title: Book\n",
            "org-roam2/other.org" to "#+title: Other\n",
            "work/meetings/standup.org" to "* standup\n",
        ),
    )
    private val vm by lazy { env.templatesViewModel() }

    @After
    fun tearDown() = env.close()

    private fun open(kind: TemplateKind, direction: LayoutDirection = LayoutDirection.Ltr, dailiesDirectory: String = "") {
        runBlocking { env.templatesRepository.templates.first() }
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                GroveTheme {
                    TemplateEditScreen(
                        templateId = "new", newKind = kind, dailiesDirectory = dailiesDirectory,
                        linkedNotesFolder = "org-roam", onBack = {}, viewModel = vm,
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun inFolderField(text: String) = hasText(text) and hasAnyAncestor(hasTestTag("template_roam_directory"))

    private fun count(text: String) = composeRule.onAllNodes(inFolderField(text)).fetchSemanticsNodes().size

    private fun openList() {
        composeRule.onNode(inFolderField("▾")).performScrollTo().performClick()
        composeRule.waitForIdle()
        // The list comes from the index, collected after the first frame.
        composeRule.waitUntil(5_000) { count("refs") > 0 }
    }

    private fun assertListsOnlySubfolders() {
        openList()
        assertEquals("the linked notes folder is the root row", 2, count("(org-roam)"))
        assertEquals(1, count("refs"))
        for (outside in listOf("org-roam", "org-roam/refs", "org-roam2", "work", "work/meetings")) {
            assertEquals("$outside is not offered", 0, count(outside))
        }
    }

    @Test
    fun nodeFolderListsOnlySubfoldersOfTheLinkedNotesFolder() {
        open(TemplateKind.ROAM_NODE)
        assertListsOnlySubfolders()
    }

    @Test
    fun nodeFolderListsOnlySubfoldersInRtl() {
        open(TemplateKind.ROAM_NODE, LayoutDirection.Rtl)
        assertListsOnlySubfolders()
        val field = composeRule.onNodeWithTag("template_roam_directory").fetchSemanticsNode().boundsInRoot
        val chevron = composeRule.onNode(inFolderField("▾")).fetchSemanticsNode().boundsInRoot
        assertTrue("the chevron sits at the start (left) of an RTL field", chevron.center.x < field.center.x)
    }

    @Test
    fun dailiesTemplateShowsTheFullVaultPathReadOnly() {
        open(TemplateKind.DAILY, dailiesDirectory = "org-roam/daily")
        composeRule.onNodeWithTag("template_dailies_folder").assertTextContains("org-roam/daily").assertIsNotEnabled()
        composeRule.onNodeWithTag("template_roam_directory").assertDoesNotExist()
    }
}
