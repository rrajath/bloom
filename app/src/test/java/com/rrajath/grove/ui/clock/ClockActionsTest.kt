package com.rrajath.grove.ui.clock

import com.rrajath.grove.R
import com.rrajath.grove.clock.ClockFix
import com.rrajath.grove.clock.ClockId
import com.rrajath.grove.clock.ClockResult
import com.rrajath.grove.clock.RunningClock
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.ui.util.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class ClockActionsTest {

    private val running = RunningClock(ClockId("work.org", LocalDateTime.parse("2026-10-30T09:00")), 0, "Alpha", "TODO")
    private val retries = mutableListOf<Pair<Map<ClockId, ClockFix>, Boolean>>()
    private val actions = ClockActions()

    private fun offer(result: ClockResult) = actions.offer(result, "Beta") { f, c -> retries += f to c }

    @Test
    fun `a switch result shows the switch dialog and confirm retries confirmed`() {
        assertTrue(offer(ClockResult.NeedsSwitch(running)))
        assertEquals(ClockDialog.Switch(running, "Beta"), actions.dialog.value)

        actions.confirmSwitch()
        assertNull(actions.dialog.value)
        assertEquals(listOf(emptyMap<ClockId, ClockFix>() to true), retries)
    }

    @Test
    fun `dismissing never retries`() {
        offer(ClockResult.NeedsSwitch(running))
        actions.dismiss()
        actions.confirmSwitch()
        assertNull(actions.dialog.value)
        assertTrue(retries.isEmpty())
    }

    @Test
    fun `a resolve result retries with the picked fixes`() {
        assertTrue(offer(ClockResult.NeedsResolution(listOf(running))))
        assertTrue(actions.dialog.value is ClockDialog.Resolve)
        actions.resolve(mapOf(running.id to ClockFix.Cancel))
        assertEquals(listOf(mapOf<ClockId, ClockFix>(running.id to ClockFix.Cancel) to true), retries)
    }

    @Test
    fun `other results are left to the caller`() {
        assertFalse(offer(ClockResult.Continues))
        assertFalse(offer(ClockResult.Done(emptyList())))
        assertNull(actions.dialog.value)
    }

    @Test
    fun `messages map each result`() {
        assertEquals(UiText.res(R.string.clock_snack_clocked_in), ClockActions.message(ClockAction.IN, ClockResult.Done(emptyList())))
        assertEquals(
            UiText.res(R.string.clock_snack_clocked_out_after, "1:05"),
            ClockActions.message(ClockAction.OUT, ClockResult.Done(emptyList()), minutes = 65),
        )
        assertEquals(UiText.res(R.string.clock_toast_continues), ClockActions.message(ClockAction.IN, ClockResult.Continues))
        assertEquals(UiText.res(R.string.clock_toast_changed_on_disk), ClockActions.message(ClockAction.OUT, ClockResult.NotFound))
        assertNull(ClockActions.message(ClockAction.IN, ClockResult.NeedsSwitch(running)))
    }

    @Test
    fun `runningClosedMinutes is the running heading's closed total, null when that clock is gone`() {
        val doc = OrgParser.parse(
            "* TODO Write\n:LOGBOOK:\nCLOCK: [2026-10-30 Fri 10:00]\n" +
                "CLOCK: [2026-10-30 Fri 08:00]--[2026-10-30 Fri 09:40] =>  1:40\n:END:\n",
            OrgKeywords.parse("TODO | DONE"),
        )
        val now = LocalDateTime.parse("2026-10-30T10:25")
        assertEquals(100, ClockActions.runningClosedMinutes(doc, LocalDateTime.parse("2026-10-30T10:00"), now))
        assertNull(ClockActions.runningClosedMinutes(doc, LocalDateTime.parse("2026-10-30T11:00"), now))
        assertNull(ClockActions.runningClosedMinutes(null, LocalDateTime.parse("2026-10-30T10:00"), now))
    }
}
