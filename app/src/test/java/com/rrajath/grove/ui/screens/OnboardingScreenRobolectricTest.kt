package com.rrajath.grove.ui.screens

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.support.waitUntilRealTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class OnboardingScreenRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun content(
        onDone: () -> Unit = {},
        onFolderPicked: (String) -> Unit = {},
    ) {
        composeRule.setGroveContent {
            OnboardingScreen(onDone = onDone, onFolderPicked = onFolderPicked)
        }
    }

    @Test
    fun rendersTheBrandCopyAndBothActions() {
        content()
        composeRule.onNodeWithText("Your org-mode notes, at home on your phone.").assertIsDisplayed()
        composeRule.onNodeWithText("Choose a local folder").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("I'll set this up later").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun tappingLaterSkipsOnboarding() {
        var done = false
        var picked: String? = null
        content(onDone = { done = true }, onFolderPicked = { picked = it })

        composeRule.onNodeWithText("I'll set this up later").performScrollTo().performClick()

        composeRule.waitUntilRealTime(timeoutMillis = 3_000) { done }
        assertNull("folder was not picked", picked)
    }

    @Test
    fun tappingChooseFolderOpensThePickerWithoutFiringCallbacks() {
        var done = false
        var picked: String? = null
        content(onDone = { done = true }, onFolderPicked = { picked = it })

        composeRule.onNodeWithText("Choose a local folder").performScrollTo().performClick()
        composeRule.waitForIdle()

        val started = shadowOf(composeRule.activity).nextStartedActivity
        assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE, started?.action)
        assertEquals(false, done)
        assertNull(picked)
    }
}
