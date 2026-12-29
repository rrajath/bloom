package com.rrajath.grove.widget

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.applyDates
import com.rrajath.grove.ui.support.assertAllThreeDatesSaved
import com.rrajath.grove.ui.support.pickAllThreeDates
import com.rrajath.grove.ui.support.pickDate
import com.rrajath.grove.vault.TestVaultHook
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

/**
 * The widget's quick add from tap to file (RR-337): the composer and its Dates
 * screen are driven as a user would, over a real directory vault, and judged by
 * the bytes on disk. `ComposeQuickAddTest` and `ActivityWritersTest` start below
 * the UI, so they can't see a date the composer drops before it writes.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, sdk = [34], qualifiers = "w411dp-h891dp")
class WidgetQuickAddActivityTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<TestGroveApplication>()
    private var controller: ActivityController<WidgetQuickAddActivity>? = null
    private val today = LocalDate.now()

    @Before
    fun setUp() {
        TestVaultHook.useDirectory(tmp.root)
        waitReal { app.vault.value != null }
        controller = Robolectric.buildActivity(WidgetQuickAddActivity::class.java).setup()
        waitReal { compose.onAllNodesWithText("Priority").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction()).performTextInput(TITLE)
    }

    @After
    fun tearDown() {
        controller?.let { c -> if (!c.get().isDestroyed) c.pause().stop().destroy() }
        TestVaultHook.reset()
    }

    /** Wall-clock wait: the write runs on real background dispatchers. */
    private fun waitReal(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "Condition still not satisfied after 10s" }
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeByFrame()
            Thread.sleep(10)
        }
    }

    private fun openCustomDate(chip: String = "Today") {
        compose.onNodeWithText(chip).performClick()
        compose.onNodeWithText("Custom date…").performClick()
        compose.waitForIdle()
    }

    private fun sendAndRead(): String {
        compose.onNodeWithText("↑").performClick()
        fun saved() = tmp.root.walkTopDown().filter { it.extension == "org" }.map(File::readText).firstOrNull { TITLE in it }
        waitReal { saved() != null }
        return saved()!!
    }

    @Test
    fun allThreeKindsOfDateReachTheFile() {
        openCustomDate()
        compose.pickAllThreeDates()
        assertAllThreeDatesSaved(sendAndRead(), today)
    }

    @Test
    fun anEventOnlyEntryIsNotAlsoScheduledToday() {
        openCustomDate()
        compose.pickDate("ACTIVE", "Tomorrow ·")
        compose.applyDates()
        compose.onNodeWithText("Event ·", substring = true).assertExists()

        val text = sendAndRead()
        assertTrue(text, text.lines().any { it.startsWith("<${today.plusDays(1)}") })
        assertFalse(text, "SCHEDULED:" in text)
    }

    @Test
    fun aDeadlineOnlyEntryIsNotAlsoScheduledToday() {
        openCustomDate()
        compose.pickDate("DEADLINE", "Tomorrow ·")
        compose.applyDates()

        val text = sendAndRead()
        assertTrue(text, "DEADLINE: <${today.plusDays(1)}" in text)
        assertFalse(text, "SCHEDULED:" in text)
    }

    @Test
    fun aPresetTheUserPickedIsPrefilledInThePicker() {
        compose.onNodeWithText("Today").performClick()
        compose.onNodeWithText("Tomorrow").performClick()
        openCustomDate(chip = "Tomorrow")
        compose.applyDates()

        val text = sendAndRead()
        assertTrue(text, "SCHEDULED: <${today.plusDays(1)}" in text)
    }

    @Test
    fun anUntouchedComposerStillSchedulesToday() {
        val text = sendAndRead()
        assertTrue(text, "SCHEDULED: <$today" in text)
    }

    private companion object {
        const val TITLE = "Dinner with Sam"
    }
}
