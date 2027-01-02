package com.rrajath.grove.org

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * org-habit's slash repeater (`.+2d/7d`: next repeat two days after completion,
 * overdue after seven). Bloom has no habit view yet, but the stamp must parse
 * as a normal repeater and the `/7d` must survive every rewrite (issue #153).
 */
class HabitRepeaterTest {

    private val habit = """
        * TODO Example
        SCHEDULED: <2025-04-27 Sun .+2d/7d>
        :PROPERTIES:
        :STYLE: habit
        :END:
    """.trimIndent() + "\n"

    @Test
    fun `slash repeater parses with its max interval`() {
        val ts = OrgTimestamp.parse("<2025-04-27 Sun .+2d/7d>")
        assertNotNull(ts)
        assertEquals(LocalDate.of(2025, 4, 27), ts!!.date)
        assertEquals(Repeater(RepeaterType.FUTURE, 2, 'd', RepeatInterval(7, 'd')), ts.repeater)
    }

    @Test
    fun `slash repeater round trips byte for byte with every marker, time and cookie`() {
        for (raw in listOf(
            "<2025-04-27 Sun .+2d/7d>",
            "<2025-04-27 Sun +1w/2w>",
            "<2025-04-27 Sun ++1d/3d>",
            "<2025-04-27 Sun 08:00 .+2d/7d>",
            "<2025-04-27 Sun 08:00-08:30 .+2d/1w -1d>",
            "[2025-04-27 Sun .+1m/2m]",
        )) {
            assertEquals(raw, OrgTimestamp.parse(raw)!!.format())
        }
    }

    @Test
    fun `parser gives the habit heading its scheduled repeater`() {
        val h = OrgParser.parse(habit).headlines.single()
        val scheduled = h.planning.scheduled
        assertNotNull("habit SCHEDULED was dropped", scheduled)
        assertEquals(".+2d/7d", scheduled!!.repeater.toString())
    }

    @Test
    fun `habit stamp shows on its repeat days like any repeater`() {
        val ts = OrgTimestamp.parse("<2025-04-27 Sun +2d/7d>")!!
        assertEquals(LocalDate.of(2025, 4, 29), ts.occurrenceCovering(LocalDate.of(2025, 4, 29)))
        assertEquals(null, ts.occurrenceCovering(LocalDate.of(2025, 4, 30)))
    }

    @Test
    fun `reader text keeps the max interval`() {
        val ts = OrgTimestamp.parse("<2025-04-27 Sun .+2d/7d>")!!
        assertEquals("Apr 27 .+2d/7d", ts.formatHuman(today = LocalDate.of(2025, 1, 1)))
    }

    @Test
    fun `marking a habit done writes exactly what a plain repeater does, plus its max`() {
        // Invariant: the slash suffix changes nothing but itself in the stored bytes.
        val now = LocalDateTime.of(2025, 5, 1, 9, 30)
        fun done(text: String): String {
            val doc = OrgParser.parse(text)
            return OrgMutations.markDone(doc, doc.headlines.single(), "DONE", now)
        }
        val plain = done(habit.replace(".+2d/7d", ".+2d"))
        val withMax = done(habit)
        assertEquals(plain.replace(".+2d>", ".+2d/7d>"), withMax)
        assertEquals(
            "SCHEDULED: <2025-05-03 Sat .+2d/7d>",
            withMax.lines().single { it.startsWith("SCHEDULED:") },
        )
    }

    @Test
    fun `editing the interval keeps the max and removing the repeater drops it`() {
        val ts = OrgTimestamp.parse("<2025-04-27 Sun .+2d/7d>")!!
        // How the Dates screen's repeater editor changes one part of the repeater.
        val edited = ts.copy(repeater = ts.repeater!!.copy(value = 3, type = RepeaterType.CUMULATIVE))
        assertEquals("<2025-04-27 Sun +3d/7d>", edited.format())
        assertEquals("<2025-04-27 Sun>", ts.copy(repeater = null).format())
    }
}
