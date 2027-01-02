package com.rrajath.grove.ui.agenda

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import com.rrajath.grove.settings.AgendaSwipeAction
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.support.waitUntilRealTime
import com.rrajath.grove.ui.vault.NoteRef
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class AgendaScreenRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var env: RobolectricScreenTestEnv
    private val vm by lazy { env.agendaViewModel() }

    private val today: LocalDate = LocalDate.now()

    private fun orgDate(d: LocalDate): String =
        "<$d ${d.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() }}>"

    private val vault = """
        #+TITLE: Agenda events fixture

        * TODO Ship the release
        SCHEDULED: ${orgDate(today)}
        * Team offsite
        ${orgDate(today)}
        * Dentist appointment
        SCHEDULED: ${orgDate(today)}
    """.trimIndent() + "\n"

    @Before
    fun setUp() {
        env = RobolectricScreenTestEnv(vaultFiles = mapOf("events.org" to vault))
    }

    @After
    fun tearDown() {
        env.close()
    }

    private fun content(onOpenNote: (NoteRef) -> Unit = {}) {
        composeRule.setGroveContent {
            AgendaScreen(onBack = {}, onOpenNote = onOpenNote, viewModel = vm)
        }
    }

    @Test
    fun onlyKeywordedTasksGetACheckbox() {
        content()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Team offsite").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Ship the release").assertIsDisplayed()
        composeRule.onNodeWithText("Team offsite").assertIsDisplayed()
        composeRule.onNodeWithText("Dentist appointment").assertIsDisplayed()

        assertEquals(
            1,
            composeRule.onAllNodesWithTag("agenda_checkbox", useUnmergedTree = true)
                .fetchSemanticsNodes().size,
        )
    }

    @Test
    fun swipeLeftRevealsConfiguredSwipeLeftAction() {
        runBlocking { env.settingsRepository.setAgendaSwipeLeftAction(AgendaSwipeAction.CLOCK) }
        content()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Ship the release").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Ship the release").performTouchInput {
            swipeLeft(startX = right - 20f, endX = right - 260f)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Clock").assertIsDisplayed()
    }

    @Test
    fun calendarTabShowsTheCalendarAndHidesTheLevers() {
        content()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Ship the release").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("⇅").assertIsDisplayed()

        composeRule.onNodeWithTag("agenda_tab_calendar").performClick()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("calendar_title").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(AgendaTab.CALENDAR, vm.state.value.tab)
        assertEquals(0, composeRule.onAllNodesWithText("⇅").fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("calendar_pager").assertIsDisplayed()
    }

    @Test
    fun swipeFromUpcomingDoesNotEnterTheCalendar() {
        content()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("agenda_tab_upcoming").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("agenda_tab_upcoming").performClick()
        composeRule.waitUntilRealTime(timeoutMillis = 5_000) { vm.state.value.tab == AgendaTab.UPCOMING }

        // Toward the Calendar side, on the body's empty lower area (rows claim their own drags).
        composeRule.onNodeWithTag("agenda_body").performTouchInput {
            swipe(
                start = androidx.compose.ui.geometry.Offset(right - 20f, bottom - 40f),
                end = androidx.compose.ui.geometry.Offset(left + 20f, bottom - 40f),
                durationMillis = 200,
            )
        }
        composeRule.waitForIdle()

        assertEquals(AgendaTab.UPCOMING, vm.state.value.tab)
        assertEquals(0, composeRule.onAllNodesWithTag("calendar_title").fetchSemanticsNodes().size)
    }
}
