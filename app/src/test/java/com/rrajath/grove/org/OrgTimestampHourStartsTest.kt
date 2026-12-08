package com.rrajath.grove.org

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

/** [hourStartsOn]: the hourly starts of a `+Nh` repeater on one day, for the calendar's Week view. */
class OrgTimestampHourStartsTest {

    private fun ts(raw: String) = OrgTimestamp.parse(raw)!!

    private fun t(raw: String) = LocalTime.parse(raw)

    @Test
    fun `four-hourly repeater starts every four hours from its stored time`() {
        val stamp = ts("<2026-12-08 Tue 08:00 +4h>")
        assertEquals(
            listOf(t("08:00"), t("12:00"), t("16:00"), t("20:00")),
            stamp.hourStartsOn(LocalDate.of(2026, 12, 8)),
        )
    }

    @Test
    fun `hourly repeater is capped at 24 starts on a full day`() {
        val starts = ts("<2026-12-08 Tue 00:00 +1h>").hourStartsOn(LocalDate.of(2026, 12, 9))
        assertEquals(MAX_HOUR_STARTS_PER_DAY, starts.size)
        assertEquals(t("00:00"), starts.first())
        assertEquals(t("23:00"), starts.last())
        assertTrue(starts.zipWithNext().all { (a, b) -> a < b })
    }

    @Test
    fun `starts carry across the day boundary without leaking into the previous day`() {
        val stamp = ts("<2026-12-08 Tue 22:00 +5h>")
        assertEquals(listOf(t("22:00")), stamp.hourStartsOn(LocalDate.of(2026, 12, 8)))
        assertEquals(
            listOf(t("03:00"), t("08:00"), t("13:00"), t("18:00"), t("23:00")),
            stamp.hourStartsOn(LocalDate.of(2026, 12, 9)),
        )
        assertEquals(emptyList<LocalTime>(), stamp.hourStartsOn(LocalDate.of(2026, 12, 7)))
    }

    @Test
    fun `golden cases`() {
        val lines = javaClass.getResourceAsStream("/golden/timestamps/hour-starts.tsv")!!
            .readBytes().toString(Charsets.UTF_8).lines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
        assertTrue(lines.size >= 10)
        lines.forEach { line ->
            val (stamp, day, expected) = line.split('\t')
            val want = if (expected == "-") emptyList() else expected.split(',').map(::t)
            assertEquals("$stamp on $day", want, ts(stamp).hourStartsOn(LocalDate.parse(day)))
        }
    }

    @Test
    fun `every start agrees with occurrenceCovering on that day`() {
        // Invariant: a day has starts exactly when the existing projection says it has an occurrence.
        listOf("<2026-12-08 Tue 10:00 +36h>", "<2026-12-08 Tue 23:30 +1h>", "<2026-12-08 Tue 07:15 +7h>").forEach { raw ->
            val stamp = ts(raw)
            generateSequence(LocalDate.of(2026, 12, 6)) { it.plusDays(1) }.take(12).forEach { day ->
                assertEquals("$raw on $day", stamp.occurrenceCovering(day) != null, stamp.hourStartsOn(day).isNotEmpty())
            }
        }
    }
}
