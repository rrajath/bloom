package com.rrajath.grove.ui.reminders

import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.data.ReminderEntity
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.assertAllThreeDatesSaved
import com.rrajath.grove.ui.support.hasAllThreeDates
import com.rrajath.grove.ui.support.pickAllThreeDates
import com.rrajath.grove.vault.TestVaultHook
import kotlinx.coroutines.runBlocking
import org.junit.After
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

/** A reminder's Reschedule from tap to file; see `PlanningDatesHostsTest` for the in-app hosts. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, sdk = [34], qualifiers = "w411dp-h891dp")
class RescheduleActivityTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<TestGroveApplication>()
    private var controller: ActivityController<RescheduleActivity>? = null

    private val reminder = ReminderEntity(
        key = "work.org|Beta",
        fileName = "work.org",
        headingPath = "Beta",
        headingTitle = "Beta",
        headingLevel = 1,
        planningType = "SCHEDULED",
        triggerAtMillis = 0,
        notificationId = 1,
        isTask = true,
    )

    @Before
    fun setUp() {
        TestVaultHook.useDirectory(tmp.root)
        waitReal { app.vault.value != null }
    }

    @After
    fun tearDown() {
        controller?.let { c -> if (!c.get().isDestroyed) c.pause().stop().destroy() }
        TestVaultHook.reset()
    }

    /** Wall-clock wait: the lookup and the write run on real background dispatchers. */
    private fun waitReal(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "Condition still not satisfied after 10s" }
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeByFrame()
            Thread.sleep(10)
        }
    }

    @Test
    fun allThreeKindsOfDateReachTheFile() {
        val file = File(tmp.root, "work.org").apply { writeText("* TODO Beta\nBeta body.\n") }
        runBlocking { app.database.reminderDao().upsert(reminder) }
        controller = Robolectric.buildActivity(RescheduleActivity::class.java, RescheduleActivity.intent(app, reminder.key)).setup()
        waitReal { compose.onAllNodesWithText("Apply dates").fetchSemanticsNodes().isNotEmpty() }

        compose.pickAllThreeDates()

        runCatching { waitReal { hasAllThreeDates(file.readText()) } }
        assertAllThreeDatesSaved(file.readText())
    }
}
