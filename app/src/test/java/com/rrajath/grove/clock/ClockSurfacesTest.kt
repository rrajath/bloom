package com.rrajath.grove.clock

import com.rrajath.grove.org.OrgParser
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

/** [ClockSurfaces] without the Application: what it hands the notification and widget. */
@OptIn(ExperimentalCoroutinesApi::class)
class ClockSurfacesTest {

    private val start = LocalDateTime.parse("2026-10-30T09:00")
    private val clock = RunningClock(ClockId("work.org", start), lineIndex = 0, title = "Alpha", keyword = "TODO")
    private val other = RunningClock(
        ClockId("home.org", LocalDateTime.parse("2026-10-30T08:00")), lineIndex = 0, title = "Gamma", keyword = null,
    )
    private val work = OrgParser.parse(
        "* TODO Alpha\n:PROPERTIES:\n:LAST_REPEAT: [2026-10-29 Thu 12:00]\n:END:\n:LOGBOOK:\n" +
            "CLOCK: [2026-10-30 Fri 09:00]\n" +
            "CLOCK: [2026-10-29 Thu 13:00]--[2026-10-29 Thu 13:20] =>  0:20\n" +
            "CLOCK: [2026-10-29 Thu 10:00]--[2026-10-29 Thu 11:00] =>  1:00\n:END:\n",
    )
    private val rendered = mutableListOf<ClockSurfaceState>()

    private fun surfaces(running: kotlinx.coroutines.flow.Flow<List<RunningClock>>, enabled: kotlinx.coroutines.flow.Flow<Boolean>) =
        ClockSurfaces(
            running = running,
            notificationEnabled = enabled,
            openDoc = { if (it == "work.org") work else null },
            renderer = { rendered += it },
            now = { LocalDateTime.parse("2026-10-30T09:30") },
        )

    @Test
    fun `refresh draws the running clock with its mode-line prior minutes`() = runTest {
        surfaces(flowOf(listOf(clock, other)), flowOf(true)).refresh()
        val s = rendered.single()
        assertEquals(clock, s.clock)
        // Since LAST_REPEAT: the 13:00 clock only, not the 10:00 one.
        assertEquals(20, s.priorMinutes)
        assertEquals(1, s.others)
    }

    @Test
    fun `follow redraws on index and setting changes, and hides when off`() = runTest {
        val running = MutableStateFlow(listOf(clock))
        val enabled = MutableStateFlow(true)
        val job = launch { surfaces(running, enabled).follow() }
        advanceUntilIdle()
        enabled.value = false
        advanceUntilIdle()
        running.value = emptyList()
        advanceUntilIdle()
        job.cancel()

        assertEquals(listOf(true, false, false), rendered.map { it.notify })
        assertEquals(20, rendered[0].priorMinutes)
        assertEquals(0, rendered[1].priorMinutes)
        assertNull(rendered[2].clock)
    }

    @Test
    fun `a clock whose file is gone has no prior minutes`() = runTest {
        assertEquals(0, surfaces(flowOf(listOf(other)), flowOf(true)).priorMinutes(other.id))
    }
}
