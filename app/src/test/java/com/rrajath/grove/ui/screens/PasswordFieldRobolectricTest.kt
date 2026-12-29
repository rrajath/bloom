package com.rrajath.grove.ui.screens

import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.KeyboardType
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.screens.settings.SetupField
import com.rrajath.grove.ui.theme.GroveTheme
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What a password field draws, and what it hands to its owner. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class PasswordFieldRobolectricTest {

    @get:Rule
    val compose = createComposeRule()

    private var value by mutableStateOf("")
    private val changes = mutableListOf<String>()

    @Before
    fun showPasswordsOn() = systemShowPasswords(true)

    private fun systemShowPasswords(on: Boolean) {
        Settings.System.putInt(
            ApplicationProvider.getApplicationContext<TestGroveApplication>().contentResolver,
            Settings.System.TEXT_SHOW_PASSWORD,
            if (on) 1 else 0,
        )
    }

    private fun show() = compose.setContent {
        GroveTheme {
            SetupField(
                label = "Password",
                value = value,
                onChange = { value = it; changes += it },
                placeholder = "Password",
                tag = TAG,
                keyboardType = KeyboardType.Password,
            )
        }
    }

    /** The characters on screen, not the ones stored. */
    private fun drawn(): String {
        compose.waitForIdle()
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag(TAG).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        return layouts.single().layoutInput.text.text
    }

    private fun type(text: String) = text.forEach { compose.onNodeWithTag(TAG).performTextInput(it.toString()) }

    @Test
    fun `the last typed character shows, then turns into a dot`() {
        show()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(TAG).performTextInput("a")
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithTag(TAG).performTextInput("b")
        compose.mainClock.advanceTimeByFrame()
        assertEquals("${DOT}b", drawn())
        compose.mainClock.advanceTimeBy(2_000)
        assertEquals("$DOT$DOT", drawn())
        assertEquals("ab", value)
    }

    @Test
    fun `nothing is revealed when Android's Show passwords setting is off`() {
        systemShowPasswords(false)
        show()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(TAG).performTextInput("a")
        compose.mainClock.advanceTimeByFrame()
        assertEquals("$DOT", drawn())
    }

    @Test
    fun `the eye button shows the whole password and hides it again, without changing it`() {
        show()
        type("abc")
        compose.onNodeWithContentDescription("Show password").performClick()
        assertEquals("abc", drawn())
        compose.onNodeWithContentDescription("Hide password").performClick()
        assertEquals("$DOT$DOT$DOT", drawn())
        assertEquals(listOf("a", "ab", "abc"), changes)
    }

    @Test
    fun `a saved password arrives after the field is shown, hidden and unreported`() {
        show()
        compose.waitForIdle()
        value = "saved"
        assertEquals("$DOT".repeat(5), drawn())
        assertEquals(emptyList<String>(), changes)
    }

    private companion object {
        const val TAG = "password"
        const val DOT = '\u2022'
    }
}
