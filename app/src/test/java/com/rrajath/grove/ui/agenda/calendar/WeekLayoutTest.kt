package com.rrajath.grove.ui.agenda.calendar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

class WeekLayoutTest {

    private var line = 0

    private fun e(title: String, start: String, end: String? = null) = CalendarEntry(
        "w.org", line++, title, CalendarKind.ACTIVE, isDone = false, isRepeat = false,
        start = LocalTime.parse(start), end = end?.let { if (it == "24:00") LocalTime.MAX else LocalTime.parse(it) },
    )

    private fun blocks(items: List<WeekItem>) = items.filterIsInstance<WeekItem.Block>().associateBy { it.entry.title }

    @Test
    fun `overlapping ranged entries sit side by side`() {
        val items = WeekLayout.lay(listOf(e("A", "09:00", "10:30"), e("B", "10:00", "11:00")))
        val b = blocks(items)
        assertEquals(0, b.getValue("A").lane)
        assertEquals(1, b.getValue("B").lane)
        assertTrue(items.all { it.laneCount == 2 })
        assertEquals(9 * 60 to (10 * 60 + 30), b.getValue("A").top to b.getValue("A").bottom)
    }

    @Test
    fun `single-time entry is a one-hour outlined block, ranged is filled`() {
        val b = blocks(WeekLayout.lay(listOf(e("Event", "09:00", "10:30"), e("Task", "14:00"))))
        assertTrue(b.getValue("Event").isRanged)
        assertFalse(b.getValue("Task").isRanged)
        assertEquals(14 * 60 to 15 * 60, b.getValue("Task").top to b.getValue("Task").bottom)
        assertEquals(1, b.getValue("Task").laneCount)
        assertEquals(1, b.getValue("Event").laneCount)
    }

    @Test
    fun `five-way overlap shows three lanes and a plus-two block`() {
        val items = WeekLayout.lay(List(5) { e("E$it", "09:00", "10:00") })
        val shown = items.filterIsInstance<WeekItem.Block>()
        val overflow = items.filterIsInstance<WeekItem.Overflow>().single()
        assertEquals(3, shown.size)
        assertEquals(listOf(0, 1, 2), shown.map { it.lane }.sorted())
        assertEquals(2, overflow.count)
        assertEquals(3, overflow.lane)
        assertTrue(items.all { it.laneCount == 4 })
        assertEquals(9 * 60 to 10 * 60, overflow.top to overflow.bottom)
    }

    @Test
    fun `back-to-back entries do not overlap`() {
        val items = WeekLayout.lay(listOf(e("A", "09:00", "10:00"), e("B", "10:00", "11:00")))
        assertTrue(items.all { it.lane == 0 && it.laneCount == 1 })
    }

    @Test
    fun `a chain of overlaps forms one cluster and reuses freed lanes`() {
        val b = blocks(WeekLayout.lay(listOf(e("A", "09:00", "10:00"), e("B", "09:30", "11:00"), e("C", "10:30", "12:00"))))
        assertEquals(0, b.getValue("A").lane)
        assertEquals(1, b.getValue("B").lane)
        assertEquals(0, b.getValue("C").lane)
        assertTrue(b.values.all { it.laneCount == 2 })
    }

    @Test
    fun `midnight start and late-evening entries stay inside the day`() {
        val b = blocks(
            WeekLayout.lay(
                listOf(e("Midnight", "00:00"), e("Late", "23:30"), e("Latest", "23:50", "23:55"), e("Overnight", "23:00", "24:00")),
            ),
        )
        assertEquals(0 to 60, b.getValue("Midnight").top to b.getValue("Midnight").bottom)
        assertEquals(1410 to 1440, b.getValue("Late").top to b.getValue("Late").bottom)
        // Shorter than the 24dp minimum and too close to midnight: grows upward.
        assertEquals(1410 to 1440, b.getValue("Latest").top to b.getValue("Latest").bottom)
        assertEquals(1380 to 1440, b.getValue("Overnight").top to b.getValue("Overnight").bottom)
    }

    @Test
    fun `short ranged entries get the minimum height`() {
        val b = blocks(WeekLayout.lay(listOf(e("Quick", "09:00", "09:05"))))
        assertEquals(540 to 570, b.getValue("Quick").top to b.getValue("Quick").bottom)
    }

    @Test
    fun `untimed entries are left to the all-day tray`() {
        val untimed = CalendarEntry("w.org", 99, "Allday", CalendarKind.SCHEDULED, false, false, null, null)
        assertTrue(WeekLayout.lay(listOf(untimed)).isEmpty())
    }

    @Test
    fun `layout ignores input order`() {
        val input = listOf(e("A", "09:00", "10:00"), e("B", "09:00", "11:00"), e("C", "09:15"), e("D", "13:00"), e("E", "09:20", "09:40"))
        val expected = WeekLayout.lay(input)
        repeat(20) { assertEquals(expected.toSet(), WeekLayout.lay(input.shuffled()).toSet()) }
    }
}
