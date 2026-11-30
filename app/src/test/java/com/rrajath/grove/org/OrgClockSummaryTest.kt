package com.rrajath.grove.org

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * [OrgClock.summarize]: every heading's own, subtree, running and mode-line
 * figures from one pass, matching the per-heading sums it replaces, and growing
 * linearly with the file (B12).
 */
class OrgClockSummaryTest {

    private val utc = ZoneId.of("UTC")
    private fun at(s: String) = LocalDateTime.parse(s)

    private val tree = OrgParser.parse(
        """
        * Project
        :LOGBOOK:
        CLOCK: [2026-10-30 Fri 08:00]--[2026-10-30 Fri 08:30] =>  0:30
        :END:
        ** Task A
        :LOGBOOK:
        CLOCK: [2026-10-30 Fri 09:00]--[2026-10-30 Fri 10:00] =>  1:00
        :END:
        *** Sub
        :LOGBOOK:
        CLOCK: [2026-10-30 Fri 11:00]
        CLOCK: => 0:15
        :END:
        ** Task B
        :PROPERTIES:
        :LAST_REPEAT: [2026-10-29 Thu 12:00]
        :END:
        :LOGBOOK:
        CLOCK: [2026-10-29 Thu 10:00]--[2026-10-29 Thu 11:00] =>  1:00
        CLOCK: [2026-10-29 Thu 13:00]--[2026-10-29 Thu 13:20] =>  0:20
        :END:
        * Other
        """.trimIndent(),
    )
    private val summary = OrgClock.summarize(tree, zone = utc)
    private fun h(title: String) = tree.headlines.first { it.title == title }

    @Test
    fun `own and subtree minutes match the per-heading sums`() {
        for (x in tree.headlines) {
            assertEquals(x.title, tree.clockedMinutes(x, zone = utc, includeSubtree = false), summary.ownMinutes(x))
            assertEquals(x.title, tree.clockedMinutes(x, zone = utc), summary.subtreeMinutes(x))
        }
        assertEquals(30 + 60 + 15 + 80, summary.subtreeMinutes(h("Project")))
        assertEquals(0, summary.subtreeMinutes(h("Other")))
    }

    @Test
    fun `a running clock marks every ancestor and adds its elapsed time`() {
        assertTrue(summary.isRunningInSubtree(h("Sub")))
        assertTrue(summary.isRunningInSubtree(h("Task A")))
        assertTrue(summary.isRunningInSubtree(h("Project")))
        assertFalse(summary.isRunningInSubtree(h("Task B")))
        assertFalse(summary.isRunningInSubtree(h("Other")))
        val now = at("2026-10-30T11:40")
        assertEquals(60 + 15 + 40, summary.displayMinutes(h("Task A"), now))
    }

    @Test
    fun `the mode-line total counts from LAST_REPEAT, or all time without one`() {
        val now = at("2026-10-30T11:40")
        // Only the 13:00 clock is after the 12:00 repeat.
        assertEquals(20, summary.modeLineClosedMinutes(h("Task B"), now))
        assertEquals(
            tree.clockedMinutes(h("Task B"), from = clockTotalStart(h("Task B"), now), zone = utc),
            summary.modeLineClosedMinutes(h("Task B"), now),
        )
        assertEquals(60 + 15, summary.modeLineClosedMinutes(h("Task A"), now))
        assertEquals(60 + 15 + 40, summary.modeLineMinutes(h("Task A"), now))
    }

    @Test
    fun `a CLOCK line inside a terminated block is text, an unterminated block is not skipped`() {
        val doc = OrgParser.parse(
            """
            * Task
            #+BEGIN_EXAMPLE
            CLOCK: [2026-10-30 Fri 09:00]--[2026-10-30 Fri 10:00] =>  1:00
            #+END_EXAMPLE
            #+begin_src
            CLOCK: [2026-10-30 Fri 11:00]--[2026-10-30 Fri 11:30] =>  0:30
            * Next
            #+END_SRC
            """.trimIndent(),
        )
        val s = OrgClock.summarize(doc, zone = utc)
        // The src block's #+END_SRC is under the next heading, so it doesn't close it.
        assertEquals(30, s.ownMinutes(doc.headlines[0]))
        assertEquals(0, s.ownMinutes(doc.headlines[1]))
    }

    @Test
    fun `the work grows linearly with the file, unterminated blocks included`() {
        val small = work(headings = 2_500)
        val large = work(headings = 5_000)
        // Doubling the file at most doubles the work, plus a little slack.
        assertTrue("work grew from ${small.visits} to ${large.visits}", large.visits <= small.visits * 2 + 100)
        // A small constant number of visits per line.
        assertTrue("visits ${large.visits} for ${large.lines} lines", large.visits <= large.lines * 3)
    }

    private data class Work(val lines: Int, val visits: Int)

    private fun work(headings: Int): Work {
        val text = buildString {
            for (i in 0 until headings) {
                val level = 1 + i % 4
                append("*".repeat(level)).append(" Heading ").append(i).append('\n')
                append(":LOGBOOK:\nCLOCK: [2026-10-30 Fri 09:00]--[2026-10-30 Fri 09:10] =>  0:10\n:END:\n")
                // The B12 trap: an unterminated block used to rescan the rest of its section.
                append("#+BEGIN_QUOTE\nsome text\n")
            }
        }
        val doc = OrgParser.parse(text)
        var visits = 0
        val s = OrgClock.summarize(doc, zone = utc, onVisit = { visits++ })
        assertEquals(10 * headings, doc.headlines.filter { it.level == 1 }.sumOf { s.subtreeMinutes(it) })
        return Work(doc.lines.size, visits)
    }
}
