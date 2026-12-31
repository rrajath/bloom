package com.rrajath.grove.ui.capture

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertTextContains
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.DatetreeType
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.support.waitUntilRealTime
import com.rrajath.grove.ui.util.resolve
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** RR-357: statistics cookies on a target heading never show in the capture flow. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h2400dp")
class HeadingCookieDisplayTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var env: RobolectricScreenTestEnv

    private val underList = CaptureTemplate(
        id = "todo", name = "Todo", targetFile = "lists.org",
        location = TargetLocation.UnderHeading(path = listOf("Projects [1/2]", "Shopping [50%]")),
        template = "* %?",
    )

    private val datetree = CaptureTemplate(
        id = "log", name = "Log", targetFile = "lists.org",
        location = TargetLocation.Datetree(path = listOf("Projects [1/2]"), treeType = DatetreeType.DAY),
        template = "* %?",
    )

    @Before
    fun setUp() {
        env = RobolectricScreenTestEnv(
            vaultFiles = mapOf("lists.org" to "* Projects [1/2]\n** Shopping [50%]\n*** Milk [/]\n** DONE Other\n"),
        )
        runBlocking {
            env.templatesRepository.upsert(underList)
            env.templatesRepository.upsert(datetree)
            env.templatesRepository.templates.first()
        }
    }

    @After
    fun tearDown() = env.close()

    private fun templateEditor(id: String) {
        val vm = env.templatesViewModel()
        composeRule.setGroveContent { TemplateEditScreen(templateId = id, onBack = {}, viewModel = vm) }
        composeRule.waitForIdle()
    }

    private fun captureEditor(id: String) {
        val vm = env.captureViewModel()
        composeRule.setGroveContent {
            CaptureEditorScreen(templateId = id, onClose = {}, onSaved = {}, viewModel = vm)
        }
    }

    private fun waitForText(text: String) = composeRule.waitUntilRealTime {
        composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun assertNoCookies() {
        for (cookie in listOf("[1/2]", "[50%]", "[/]")) {
            val shown = composeRule.onAllNodesWithText(cookie, substring = true).fetchSemanticsNodes()
            assertTrue("$cookie is on screen", shown.isEmpty())
        }
    }

    @Test
    fun templateEditorFieldPickerAndSearchHideCookies() {
        templateEditor("todo")
        composeRule.waitUntilRealTime {
            runCatching {
                composeRule.onNodeWithTag("template_heading_field").assertTextContains("Shopping")
            }.isSuccess
        }
        assertNoCookies()

        // The field shows the stored label before the file is read, and ignores taps until then.
        composeRule.waitUntilRealTime {
            composeRule.onNodeWithTag("template_heading_field").performScrollTo().performClick()
            composeRule.onAllNodesWithText("Projects").fetchSemanticsNodes().isNotEmpty()
        }
        assertNoCookies()

        composeRule.onAllNodesWithText("Projects")[0].performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        waitForText("lists › Projects")
        assertNoCookies()

        val fields = composeRule.onAllNodes(hasSetTextAction())
        fields[fields.fetchSemanticsNodes().lastIndex].performTextInput("Milk")
        waitForText("lists › Projects › Shopping")
        assertNoCookies()
    }

    @Test
    fun templateEditorDateTreeHidesCookies() {
        templateEditor("log")
        waitForText("* Projects")
        assertNoCookies()
    }

    @Test
    fun captureTargetBarHidesCookiesUnderAHeading() {
        captureEditor("todo")
        waitForText("Projects › Shopping")
        assertNoCookies()
    }

    @Test
    fun captureTargetBarHidesCookiesForADateTree() {
        captureEditor("log")
        waitForText("Projects")
        assertNoCookies()
    }

    @Test
    fun templateListLabelHidesCookies() {
        val app = env.app
        for (template in listOf(underList, datetree)) {
            val label = template.location.describe().resolve(app)
            assertFalse(label, '[' in label)
        }
    }
}
