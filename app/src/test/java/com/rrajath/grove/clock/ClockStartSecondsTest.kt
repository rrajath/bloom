package com.rrajath.grove.clock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class ClockStartSecondsTest {

    private val stamp = LocalDateTime.parse("2026-10-30T09:00")
    private val exact = LocalDateTime.parse("2026-10-30T09:00:45")
    private val id = ClockId("work.org", stamp)

    @Test
    fun `a recorded clock counts from its exact second`() {
        val starts = ClockStartSeconds()
        starts.record(id, exact)
        assertEquals(exact, starts.displayStart(stamp, "work.org"))
    }

    @Test
    fun `an unknown clock counts from its stamp`() {
        val starts = ClockStartSeconds()
        starts.record(id, exact)
        val other = LocalDateTime.parse("2026-10-30T09:05")
        assertEquals(other, starts.displayStart(other, "work.org"))
    }

    @Test
    fun `without a file name any clock with the stamp matches`() {
        val starts = ClockStartSeconds()
        // A capture draft's clock, recorded before it had a file.
        starts.record(ClockId(ClockService.BUFFER_FILE, stamp), exact)
        assertEquals(exact, starts.displayStart(stamp))
        assertEquals(exact, starts.displayStart(stamp, "inbox.org"))
    }

    @Test
    fun `a moment outside the stamp's minute is never used`() {
        val starts = ClockStartSeconds()
        starts.record(id, LocalDateTime.parse("2026-10-30T09:01:10"))
        assertEquals(stamp, starts.displayStart(stamp, "work.org"))
        assertEquals(stamp, ClockStartSeconds.displayStart(mapOf(id to stamp.minusSeconds(5)), stamp, "work.org"))
    }

    @Test
    fun `prune keeps running clocks and recent ones, drops old stopped ones`() {
        val store = ClockStartSeconds.Store.InMemory()
        val starts = ClockStartSeconds(store)
        val old = ClockId("old.org", LocalDateTime.parse("2026-10-28T09:00"))
        val oldRunning = ClockId("run.org", LocalDateTime.parse("2026-10-27T09:00"))
        starts.record(old, old.start.plusSeconds(3))
        starts.record(oldRunning, oldRunning.start.plusSeconds(4))
        starts.record(id, exact)

        starts.prune(running = listOf(oldRunning), now = LocalDateTime.parse("2026-10-30T09:10"))

        assertEquals(setOf(oldRunning, id), starts.exact.value.keys)
        assertEquals(setOf(oldRunning, id), store.load().keys)
    }

    @Test
    fun `entries survive a new instance over the same store`() {
        val store = ClockStartSeconds.Store.InMemory()
        ClockStartSeconds(store).record(id, exact)
        val again = ClockStartSeconds(store)
        assertEquals(exact, again.displayStart(stamp, "work.org"))
        assertTrue(again.exact.value.containsKey(id))
    }
}
