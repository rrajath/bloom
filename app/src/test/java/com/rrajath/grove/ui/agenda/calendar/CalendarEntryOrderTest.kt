package com.rrajath.grove.ui.agenda.calendar

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalTime
import kotlin.random.Random

class CalendarEntryOrderTest {

    private fun e(
        title: String,
        kind: CalendarKind = CalendarKind.SCHEDULED,
        start: String? = null,
        line: Int = 0,
        file: String = "a.org",
    ) = CalendarEntry(file, line, title, kind, isDone = false, isRepeat = false, start = start?.let(LocalTime::parse), end = null)

    @Test
    fun `spec scenario - timed first, then untimed deadline before scheduled`() {
        val day = listOf(
            e("Alpha", CalendarKind.SCHEDULED, line = 1),
            e("Zeta", CalendarKind.DEADLINE, line = 2),
            e("Mid", CalendarKind.ACTIVE, start = "09:00", line = 3),
        )
        assertEquals(listOf("Mid", "Zeta", "Alpha"), day.sortedWith(CalendarEntry.ORDER).map { it.title })
    }

    @Test
    fun `untimed kinds rank deadline, scheduled, active and ties go by title ignoring case`() {
        val day = listOf(
            e("b", CalendarKind.ACTIVE),
            e("a", CalendarKind.ACTIVE),
            e("B", CalendarKind.SCHEDULED),
            e("a", CalendarKind.SCHEDULED),
            e("x", CalendarKind.DEADLINE),
        )
        assertEquals(
            listOf("x" to CalendarKind.DEADLINE, "a" to CalendarKind.SCHEDULED, "B" to CalendarKind.SCHEDULED, "a" to CalendarKind.ACTIVE, "b" to CalendarKind.ACTIVE),
            day.sortedWith(CalendarEntry.ORDER).map { it.title to it.kind },
        )
    }

    @Test
    fun `timed entries go by start, then title regardless of kind`() {
        val day = listOf(e("Zeta", CalendarKind.DEADLINE, "09:00"), e("alpha", CalendarKind.ACTIVE, "09:00"), e("Early", start = "08:59"))
        assertEquals(listOf("Early", "alpha", "Zeta"), day.sortedWith(CalendarEntry.ORDER).map { it.title })
    }

    @Test
    fun `shuffled inputs always produce the same order`() {
        val random = Random(20261207)
        val titles = listOf("alpha", "Alpha", "beta", "Gamma", "gamma")
        val times = listOf(null, "00:00", "09:00", "09:00", "23:59")
        val pool = List(60) {
            CalendarEntry(
                fileName = "f${random.nextInt(3)}.org",
                lineIndex = random.nextInt(4),
                title = titles.random(random),
                kind = CalendarKind.entries.random(random),
                isDone = random.nextBoolean(),
                isRepeat = random.nextBoolean(),
                start = times.random(random)?.let(LocalTime::parse),
                end = listOf(null, LocalTime.of(10, 0), LocalTime.MAX).random(random),
                allDayLabel = listOf(AllDayLabel.None, AllDayLabel.StartOnly(LocalTime.NOON), AllDayLabel.EndOnly(LocalTime.NOON)).random(random),
            )
        }
        val expected = pool.sortedWith(CalendarEntry.ORDER)
        repeat(200) {
            assertEquals(expected, pool.shuffled(random).sortedWith(CalendarEntry.ORDER))
        }
    }
}
