package com.rrajath.grove.ui.agenda

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.rrajath.grove.settings.WeekStart
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.testing.TestVaultSeeder
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.support.waitUntilRealTime
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/**
 * The Day Detail sheet in the real Agenda screen and ViewModel, today pinned
 * to Wed Dec 9, 2026 (section 8 of the agenda-calendar-view change): it
 * re-derives its rows from live data, and its checkbox writes through the
 * existing toggle path (asserted on the stored file bytes).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class CalendarDaySheetTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var env: RobolectricScreenTestEnv
    private val today: LocalDate = LocalDate.of(2026, 12, 9)
    private val vm by lazy { env.agendaViewModel(clock = { today }) }

    private val vault = """
        #+TITLE: Calendar fixture

        * TODO Ship the release
        SCHEDULED: <2026-12-04 Fri>
        * TODO Water plants
        SCHEDULED: <2026-12-01 Tue +1w>
    """.trimIndent() + "\n"

    @Before
    fun setUp() {
        env = RobolectricScreenTestEnv(vaultFiles = mapOf("cal.org" to vault))
        runBlocking { env.settingsRepository.setWeekStart(WeekStart.SUNDAY) }
    }

    @After
    fun tearDown() {
        env.close()
    }

    /** The vault file's stored bytes, the source of truth. */
    private fun stored(): String = runBlocking { env.store.read("cal.org") }

    /** What a real sync does after a write: re-index the vault so the planned-notes flow emits. */
    private fun reindex() = runBlocking { TestVaultSeeder.index(env.database, env.store) }

    /** The Agenda's nav entry: RESUMED while it is the top destination, STARTED while a note sits on top. */
    private val entry = object : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        override val lifecycle: Lifecycle get() = registry
    }

    private fun openSheetOn(day: String) {
        composeRule.setGroveContent {
            CompositionLocalProvider(LocalLifecycleOwner provides entry) {
                AgendaScreen(onBack = {}, onOpenNote = {}, viewModel = vm)
            }
        }
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTag("agenda_tab_calendar").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithTag("agenda_tab_calendar").performClick()
        composeRule.waitUntilRealTime(10_000) { composeRule.onAllNodesWithTag("calendar_cell_$day").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithTag("calendar_cell_$day").performClick()
        composeRule.waitUntilRealTime(10_000) { vm.sheetDay.value == LocalDate.parse(day) }
    }

    private fun rowTitled(title: String) =
        composeRule.onAllNodes(hasTestTag("calendar_day_sheet_row") and androidx.compose.ui.test.hasAnyDescendant(hasText(title)), useUnmergedTree = true)

    private fun awaitRow(title: String, present: Boolean = true) =
        composeRule.waitUntilRealTime(10_000) { rowTitled(title).fetchSemanticsNodes().isNotEmpty() == present }

    private fun clickCheckbox() {
        composeRule.onAllNodes(
            hasTestTag("agenda_checkbox") and androidx.compose.ui.test.hasAnyAncestor(hasTestTag("calendar_day_sheet_rows")),
            useUnmergedTree = true,
        ).fetchSemanticsNodes().single()
        composeRule.onNode(
            hasTestTag("agenda_checkbox") and androidx.compose.ui.test.hasAnyAncestor(hasTestTag("calendar_day_sheet_rows")),
            useUnmergedTree = true,
        ).performClick()
    }

    @Test
    fun togglingARowMarksItDoneOnDiskAndRemovesItFromTheOpenSheet() {
        openSheetOn("2026-12-04")
        awaitRow("Ship the release")

        clickCheckbox()

        composeRule.waitUntilRealTime(10_000) { "* DONE Ship the release" in stored() }
        val stored = stored()
        assertTrue("only that heading changed: $stored", "* TODO Water plants\nSCHEDULED: <2026-12-01 Tue +1w>" in stored)

        reindex()
        // Done is hidden by default, so the row leaves the still-open sheet.
        awaitRow("Ship the release", present = false)
        composeRule.waitUntilRealTime(10_000) {
            composeRule.onAllNodesWithTag("calendar_day_sheet_empty", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(LocalDate.of(2026, 12, 4), vm.sheetDay.value)
    }

    /**
     * Regression: opening a row navigated to the note but left the sheet's dialog
     * window up, so a predictive-back gesture redrew it on top of the note and it
     * swallowed the back. The sheet hides while a note covers the Agenda and comes
     * back, on the same day, when the Agenda is the top destination again.
     */
    @Test
    fun theSheetHidesWhileANoteIsOnTopAndReturnsOnBack() {
        openSheetOn("2026-12-04")
        awaitRow("Ship the release")

        composeRule.runOnUiThread { entry.registry.currentState = Lifecycle.State.STARTED }
        composeRule.waitUntilRealTime(10_000) {
            composeRule.onAllNodesWithTag("calendar_day_sheet_rows", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
        }
        assertEquals(LocalDate.of(2026, 12, 4), vm.sheetDay.value)

        composeRule.runOnUiThread { entry.registry.currentState = Lifecycle.State.RESUMED }
        awaitRow("Ship the release")
    }

    @Test
    fun anExternalFileChangeAppearsWithoutReopening() {
        openSheetOn("2026-12-04")
        awaitRow("Ship the release")

        runBlocking { env.store.write("cal.org", vault + "* TODO Call the bank\nDEADLINE: <2026-12-04 Fri>\n") }
        reindex()

        awaitRow("Call the bank")
        awaitRow("Ship the release")
    }

    @Test
    fun togglingARepeatOccurrenceAdvancesTheStoredRepeater() {
        // Dec 15 is a repeat of Dec 1 (+1w) on or after today: the sheet lists it.
        openSheetOn("2026-12-15")
        awaitRow("Water plants")

        clickCheckbox()

        // org-mode semantics: the task goes DONE and, being a repeater, comes back
        // TODO with SCHEDULED moved one interval from the stored date.
        composeRule.waitUntilRealTime(10_000) { "SCHEDULED: <2026-12-08 Tue +1w>" in stored() }
        val stored = stored()
        assertTrue(stored, "* TODO Water plants" in stored)
        assertTrue("the transition to DONE is recorded: $stored", "DONE" in stored)
        assertTrue("the other heading is untouched: $stored", "* TODO Ship the release\nSCHEDULED: <2026-12-04 Fri>" in stored)
    }
}
