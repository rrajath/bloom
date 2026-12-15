package com.rrajath.grove.ui.dailies

import com.rrajath.grove.dailies.DailiesConfig
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate

/** Where the Dailies forward pill (and a forward swipe) goes, through [DailiesViewModel.select]. */
class DailiesViewModelForwardNavTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val today = LocalDate.of(2026, 12, 15)
    private val config = flowOf(DailiesConfig.of("daily", emptyList()))

    /** A ViewModel whose day index is built over [days] (each an existing daily note). */
    private fun TestScope.vmWithNotes(vararg days: LocalDate): DailiesViewModel {
        val files = days.associate { "daily/$it.org" to "* Note\n" }
        val vault = MutableStateFlow<Vault?>(Vault(FakeFileStore(files), parseDispatcher = main.dispatcher))
        val vm = DailiesViewModel(vault, config, main.appDispatchers, today = { today })
        vm.refresh()
        advanceUntilIdle()
        return vm
    }

    private fun nov(day: Int) = LocalDate.of(2026, 11, day)
    private fun dec(day: Int) = LocalDate.of(2026, 12, day)

    @Test
    fun `from the last past note with no later note and no note today, forward goes to today`() =
        runTest(main.dispatcher) {
            val nav = vmWithNotes(nov(4), nov(8)).select(nov(8))!!
            assertEquals(today, nav.nextDate)
            assertTrue(nav.nextIsToday)
        }

    @Test
    fun `from a past note, forward goes to the next past note`() = runTest(main.dispatcher) {
        val nav = vmWithNotes(nov(4), nov(8)).select(nov(4))!!
        assertEquals(nov(8), nav.nextDate)
        assertFalse(nav.nextIsToday)
    }

    @Test
    fun `from an empty past day, forward skips empty days to the next note`() = runTest(main.dispatcher) {
        val nav = vmWithNotes(nov(4), nov(8)).select(nov(5))!!
        assertEquals(nov(8), nav.nextDate)
    }

    @Test
    fun `from a past day, forward stops at today before a future note`() = runTest(main.dispatcher) {
        val nav = vmWithNotes(nov(8), dec(20)).select(nov(8))!!
        assertEquals(today, nav.nextDate)
        assertTrue(nav.nextIsToday)
    }

    @Test
    fun `forward to today's existing note is still labelled today`() = runTest(main.dispatcher) {
        val nav = vmWithNotes(nov(8), today).select(nov(8))!!
        assertEquals(today, nav.nextDate)
        assertTrue(nav.nextIsToday)
    }

    @Test
    fun `from today, forward steps to tomorrow even when a later note exists`() = runTest(main.dispatcher) {
        val nav = vmWithNotes(nov(8), dec(20)).select(today)!!
        assertEquals(dec(16), nav.nextDate)
        assertFalse(nav.nextIsToday)
    }

    @Test
    fun `from a future day, forward goes to the next note or the next day`() = runTest(main.dispatcher) {
        val vm = vmWithNotes(dec(20))
        assertEquals(dec(20), vm.select(dec(16))!!.nextDate)
        assertEquals(dec(21), vm.select(dec(20))!!.nextDate)
    }

    @Test
    fun `back from today still goes to the last note`() = runTest(main.dispatcher) {
        assertEquals(nov(8), vmWithNotes(nov(4), nov(8)).select(today)!!.previousDate)
    }
}
