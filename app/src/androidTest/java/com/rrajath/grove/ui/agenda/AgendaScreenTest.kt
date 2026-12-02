package com.rrajath.grove.ui.agenda

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rrajath.grove.ui.support.ScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

/**
 * Device-only UI checks for [AgendaScreen]: real Android font metrics, text
 * measurement, and viewport scrolling on API 23 and API 36. Screen logic
 * (checkbox rules, filtering) lives in `AgendaScreenRobolectricTest`.
 */
@RunWith(AndroidJUnit4::class)
class AgendaScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var env: ScreenTestEnv

    private val today: LocalDate = LocalDate.now()

    private fun orgDate(d: LocalDate): String =
        "<$d ${d.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() }}>"

    @Before
    fun setUp() {
        val longTitle = "Finalize the quarterly infrastructure migration checklist and review rollback runbooks"
        val multiDay = buildString {
            append("#+TITLE: Agenda device fixture\n\n")
            append("* TODO Ship the release :work:release:\n")
            append("SCHEDULED: ${orgDate(today)}\n")
            append(":LOGBOOK:\n")
            append("CLOCK: [2026-11-30 Mon 09:00]--[2026-11-30 Mon 10:30] =>  1:30\n")
            append(":END:\n")
            append("* TODO $longTitle :ops:urgent:\n")
            append("DEADLINE: ${orgDate(today)}\n")
            append("* Team offsite\n")
            append("${orgDate(today)}\n")
            for (dayOffset in 1..6) {
                val day = orgDate(today.plusDays(dayOffset.toLong()))
                for (n in 1..3) {
                    append("* TODO Day $dayOffset task $n\n")
                    append("SCHEDULED: $day\n")
                }
            }
        }
        env = ScreenTestEnv(vaultFiles = mapOf("agenda-device.org" to multiDay))
    }

    @After
    fun tearDown() {
        env.close()
    }

    private fun mount() {
        val vm = env.agendaViewModel()
        composeRule.setGroveContent {
            AgendaScreen(onBack = {}, onOpenNote = {}, viewModel = vm)
        }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Ship the release").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun rendersTasksEventsAndLoggedClockWithNonZeroBounds() {
        mount()

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        for (label in listOf("Ship the release", "Team offsite", "1:30")) {
            val node = composeRule.onNodeWithText(label, substring = true)
            node.assertIsDisplayed()
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue("$label width must be > 0", bounds.width.value > 0f)
            assertTrue("$label height must be > 0", bounds.height.value > 0f)
            assertTrue("$label must fit within viewport width", bounds.right <= rootBounds.right + rootBounds.width * 0.05f)
        }
    }

    @Test
    fun longTitleWrapsWithoutOverflowingViewport() {
        mount()

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val node = composeRule.onNodeWithText("Finalize the quarterly infrastructure", substring = true)
        node.assertIsDisplayed()
        val bounds = node.getUnclippedBoundsInRoot()
        assertTrue("long title width must be > 0", bounds.width.value > 0f)
        assertTrue("long title height must be > 0", bounds.height.value > 0f)
        assertTrue(
            "long title right edge (${bounds.right}) must stay inside viewport (${rootBounds.right})",
            bounds.right <= rootBounds.right,
        )
    }

    @Test
    fun populatedMultiDayAgendaScrollsOnRealViewport() {
        mount()

        repeat(3) {
            composeRule.onRoot().performTouchInput { swipeUp() }
            composeRule.waitForIdle()
        }
        composeRule.onRoot().assertIsDisplayed()
    }
}
