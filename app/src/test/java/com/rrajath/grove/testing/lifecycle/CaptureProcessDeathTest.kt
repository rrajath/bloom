package com.rrajath.grove.testing.lifecycle

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.AppDispatchers
import com.rrajath.grove.capture.TemplatesRepository
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.OrgFixtures
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.testing.localVaults
import com.rrajath.grove.ui.capture.CaptureEditorScreen
import com.rrajath.grove.ui.capture.CaptureViewModel
import com.rrajath.grove.ui.theme.GroveTheme
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * M5: a capture draft is held by the screen and only the 5 s idle auto-save
 * wrote it, so a process killed in the background within those 5 s lost what
 * was typed. The screen now writes the draft when the activity stops, and not
 * after a discard (closing the capture must not write it back).
 *
 * The compose clock is driven by hand so the idle auto-save can't be what
 * wrote the draft.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, sdk = [34], qualifiers = "w411dp-h891dp")
class CaptureProcessDeathTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val store = FakeFileStore(OrgFixtures.all)
    private val database = InMemoryGroveDatabase.create(ApplicationProvider.getApplicationContext())
    // The capture write path refuses to run without a configured vault folder.
    private val settings = FakeSettingsRepository(GroveSettings(vaults = localVaults("content://grove-test-vault")))

    private val viewModel = CaptureViewModel(
        templatesRepository = TemplatesRepository(ApplicationProvider.getApplicationContext<android.app.Application>()),
        database = database,
        sync = FakeSyncTrigger(),
        vaultFlow = MutableStateFlow<Vault?>(Vault(store)),
        settings = settings,
        dispatchers = AppDispatchers(),
    )

    private val typed = "Call the plumber"

    private fun inbox() = runBlocking { store.read("inbox.org") }

    private fun waitFor(timeoutMs: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "timed out" }
            composeRule.mainClock.advanceTimeByFrame()
            Thread.sleep(10)
        }
    }

    private var closed = false

    /** Quick Note, typed into, with less than the idle auto-save's 5 s elapsed. */
    private fun typeIntoQuickNote() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            GroveTheme {
                CaptureEditorScreen(
                    templateId = "builtin-quick-note",
                    onClose = { closed = true },
                    onSaved = {},
                    viewModel = viewModel,
                )
            }
        }
        waitFor { composeRule.onAllNodesWithTag("capture_body_field").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithTag("capture_body_field").performTextInput(typed)
        composeRule.mainClock.advanceTimeBy(1_000)
    }

    @After
    fun tearDown() {
        // Real dispatchers: stop the view model's work before its database closes,
        // or a write still in flight throws into the next test's runTest.
        viewModel.viewModelScope.cancel()
        database.close()
    }

    @Test
    fun `backgrounding the app writes a draft the idle auto-save hasn't yet`() {
        typeIntoQuickNote()
        assertFalse("nothing written before the app stops", inbox().contains(typed))

        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)

        waitFor { inbox().contains(typed) }
    }

    /**
     * Cold start from a widget or shortcut: the screen composes while the
     * templates are still loading (the view model's flow starts empty), and
     * must wait for them instead of closing as "template not found".
     */
    @Test
    fun `a cold deep link waits for the templates instead of closing`() {
        typeIntoQuickNote()
        assertFalse(closed)
        assertFalse(inbox().contains(typed))
    }

    @Test
    fun `backgrounding after a discard doesn't write the draft back`() {
        typeIntoQuickNote()
        val before = inbox()
        composeRule.onNodeWithText("×").performClick()
        waitFor { composeRule.onAllNodesWithText("Discard").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithText("Discard").performClick()
        composeRule.mainClock.advanceTimeBy(500)

        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        composeRule.mainClock.advanceTimeBy(6_000)
        Thread.sleep(300)

        assertEquals(before, inbox())
    }
}
