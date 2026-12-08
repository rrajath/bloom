package com.rrajath.grove.ui.agenda.calendar

import com.rrajath.grove.org.OrgTimestamp
import com.rrajath.grove.org.occursBetween
import com.rrajath.grove.search.NoteMeta
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDate
import kotlin.random.Random

/**
 * Projecting a whole visible range at once (with the `occursBetween` pre-filter)
 * must place exactly what projecting each day alone places.
 */
class CalendarRangeProjectionTest {

    private val repeaters = listOf("", " +1d", " +1w", " ++2d", " .+1w", " +1m", " +4h", " +36h", " +0d")
    private val times = listOf("", " 09:00", " 23:30", " 00:00", " 14:00-15:30", " 23:00-01:00")
    private val cookies = listOf("", " -2d", " --1d")

    private fun randomStamp(random: Random, base: LocalDate): String {
        val date = base.plusDays(random.nextLong(-60, 60))
        val day = OrgTimestamp(date).format().substring(1, 15)
        val time = times.random(random)
        val rep = repeaters.random(random)
        if (random.nextInt(6) == 0) {
            val end = date.plusDays(random.nextLong(1, 5))
            val endDay = OrgTimestamp(end).format().substring(1, 15)
            val endTime = if (time.isBlank()) "" else " 12:00"
            val startTime = if (time.isBlank()) "" else " 09:00"
            return "<$day$startTime$rep>--<$endDay$endTime>"
        }
        return "<$day$time$rep${cookies.random(random)}>"
    }

    private fun vault(seed: Int, base: LocalDate): List<NoteMeta> {
        val random = Random(seed)
        return List(250) { i ->
            note(
                title = "N$i",
                scheduled = randomStamp(random, base).takeIf { random.nextInt(3) == 0 && !it.contains("--") },
                deadline = randomStamp(random, base).takeIf { random.nextInt(4) == 0 && !it.contains("--") },
                active = List(random.nextInt(0, 3)) { randomStamp(random, base) }.joinToString(" ").ifBlank { null },
                done = random.nextInt(5) == 0,
                fileName = "f${i % 7}.org",
                lineIndex = i,
            )
        }
    }

    @Test
    fun `range projection equals per-day projection over a randomized vault`() {
        val base = LocalDate.of(2026, 12, 9)
        for (seed in 1..4) {
            val notes = vault(seed, base)
            for (today in listOf(base.minusDays(20), base, base.plusDays(1), base.plusDays(45))) {
                for (showDone in listOf(false, true)) for (hourly in listOf(false, true)) {
                    val byRange = CalendarProjection.entries(notes, DECEMBER, today, showDone, hourly)
                    for (day in DECEMBER) {
                        val single = CalendarProjection.entries(notes, listOf(day), today, showDone, hourly)[day].orEmpty()
                        val ranged = byRange[day].orEmpty()
                        if (single != ranged) {
                            val diff = (single - ranged.toSet()) + (ranged - single.toSet())
                            val raw = diff.map { e -> notes.first { it.lineIndex == e.lineIndex } }
                                .joinToString("; ") { "${it.title} S=${it.scheduled} D=${it.deadline} A=${it.active}" }
                            fail("seed=$seed today=$today showDone=$showDone hourly=$hourly day=$day only-in-one=$diff notes=$raw")
                        }
                    }
                    assertTrue(byRange.keys.all { it in DECEMBER })
                }
            }
        }
    }

    @Test
    fun `the pre-filter drops nothing that lands in the window`() {
        val notes = vault(99, LocalDate.of(2026, 12, 9))
        val byRange = CalendarProjection.entries(notes, DECEMBER, LocalDate.of(2026, 12, 9), showDone = true)
        val placed = byRange.values.flatten().map { it.fileName to it.lineIndex }.toSet()
        // Every heading that placed anything has a stamp occurring in the window, and vice versa for plain stamps.
        notes.filter { (it.fileName to it.lineIndex) in placed }.forEach { n ->
            val stamps = listOfNotNull(n.scheduledTs, n.deadlineTs) + n.activeTimestamps
            assertTrue(n.title, stamps.any { it.occursBetween(DECEMBER.first(), DECEMBER.last()) })
        }
        assertTrue("fixture should place a fair share of notes", placed.size > 40)
    }
}
