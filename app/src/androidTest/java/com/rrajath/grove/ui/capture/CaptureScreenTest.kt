package com.rrajath.grove.ui.capture

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rrajath.grove.testing.localVaults
import com.rrajath.grove.ui.support.ScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device-only IME / insets check for [CaptureEditorScreen]. Screen logic
 * (picker, save, back, autosave, roam read mode) lives in
 * `CaptureScreenRobolectricTest`.
 */
@RunWith(AndroidJUnit4::class)
class CaptureScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var env: ScreenTestEnv
    private val vm by lazy { env.captureViewModel() }

    @Before
    fun setUp() {
        env = ScreenTestEnv()
        env.fakeSettings.update { it.copy(vaults = localVaults("content://grove-test-vault")) }
    }

    @After
    fun tearDown() {
        env.close()
    }

    @Test
    fun captureEditorFieldAndSaveStayVisibleWithImeFocus() {
        composeRule.setGroveContent {
            CaptureEditorScreen(
                templateId = "builtin-quick-note",
                onClose = {},
                onSaved = {},
                viewModel = vm,
            )
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("capture_body_field").fetchSemanticsNodes().isNotEmpty()
        }

        val field = composeRule.onNodeWithTag("capture_body_field")
        field.performClick()
        field.performTextInput("Device IME check")
        composeRule.waitForIdle()

        val root = composeRule.onRoot().getUnclippedBoundsInRoot()
        val fieldBounds = field.getUnclippedBoundsInRoot()
        val save = composeRule.onNodeWithTag("capture_save")
        save.assertIsDisplayed()
        val saveBounds = save.getUnclippedBoundsInRoot()

        assertTrue("capture field width > 0", fieldBounds.width.value > 0f)
        assertTrue("capture field height > 0", fieldBounds.height.value > 0f)
        assertTrue("capture save inside viewport", saveBounds.bottom <= root.bottom && saveBounds.right <= root.right)
    }
}
