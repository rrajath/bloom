package com.rrajath.grove.ui.agenda.calendar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

/** Placement rules of the agenda-calendar spec: one test per scenario. */
class CalendarProjectionTest {

    private fun project(vararg notes: com.rrajath.grove.search.NoteMeta, today: LocalDate, showDone: Boolean = false, hourly: Boolean = false) =
        CalendarProjection.entries(notes.toList(), DECEMBER, today, showDone, allHourStarts = hourly)

    /** Days an entry for [title] lands on, in order. */
    private fun Map<LocalDate, List<CalendarEntry>>.daysOf(title: String) =
        filterValues { list -> list.any { it.title == title } }.keys.sorted()

    // --- Physical-calendar placement ---

    @Test
    fun `overdue task stays on its scheduled date`() {
        val byDay = project(note("Pay rent", scheduled = "<2026-12-01 Tue>"), today = d(12, 7))
        assertEquals(listOf(d(12, 1)), byDay.daysOf("Pay rent"))
    }

    @Test
    fun `delay cookie is ignored`() {
        val byDay = project(note("Delayed", scheduled = "<2026-12-10 Thu -2d>"), today = d(11, 29))
        assertEquals(listOf(d(12, 10)), byDay.daysOf("Delayed"))
    }

    @Test
    fun `missed deadline is not carried to today`() {
        val byDay = project(note("Late", deadline = "<2026-12-03 Thu>"), today = d(12, 7))
        assertEquals(listOf(d(12, 3)), byDay.daysOf("Late"))
        assertEquals(CalendarKind.DEADLINE, byDay.getValue(d(12, 3)).single().kind)
    }

    // --- Scheduled and deadline on separate days ---

    @Test
    fun `scheduled and deadline on different days give one entry each`() {
        val byDay = project(note("Report", scheduled = "<2026-12-02 Wed>", deadline = "<2026-12-04 Fri>"), today = d(12, 1))
        assertEquals(listOf(CalendarKind.SCHEDULED), byDay.getValue(d(12, 2)).map { it.kind })
        assertEquals(listOf(CalendarKind.DEADLINE), byDay.getValue(d(12, 4)).map { it.kind })
    }

    @Test
    fun `scheduled and deadline on the same day both appear`() {
        val byDay = project(note("Both", scheduled = "<2026-12-04 Fri>", deadline = "<2026-12-04 Fri>"), today = d(12, 1))
        assertEquals(listOf(CalendarKind.DEADLINE, CalendarKind.SCHEDULED), byDay.getValue(d(12, 4)).map { it.kind })
    }

    // --- Active timestamp de-duplication ---

    @Test
    fun `active stamp on the scheduled day adds no second entry`() {
        val byDay = project(
            note("Sync", scheduled = "<2026-12-03 Thu>", active = "<2026-12-03 Thu 14:00>"),
            today = d(12, 1),
        )
        val dec3 = byDay.getValue(d(12, 3))
        assertEquals(1, dec3.size)
        assertEquals(CalendarKind.SCHEDULED, dec3.single().kind)
    }

    @Test
    fun `active stamp on another day still shows`() {
        val byDay = project(
            note("Sync", scheduled = "<2026-12-03 Thu>", active = "<2026-12-05 Sat 14:00>"),
            today = d(12, 1),
        )
        assertEquals(listOf(d(12, 3), d(12, 5)), byDay.daysOf("Sync"))
        assertEquals(LocalTime.of(14, 0), byDay.getValue(d(12, 5)).single().start)
    }

    @Test
    fun `de-dup is per heading, not per day`() {
        val byDay = project(
            note("A", scheduled = "<2026-12-03 Thu>", lineIndex = 1),
            note("B", active = "<2026-12-03 Thu 09:00>", lineIndex = 2),
            today = d(12, 1),
        )
        assertEquals(setOf("A", "B"), byDay.getValue(d(12, 3)).map { it.title }.toSet())
    }

    // --- Done items toggle ---

    @Test
    fun `done heading shows on its planned date with done styling when the toggle is on`() {
        val byDay = project(note("Shipped", scheduled = "<2026-12-02 Wed>", done = true), today = d(12, 7), showDone = true)
        val entry = byDay.getValue(d(12, 2)).single()
        assertTrue(entry.isDone)
        assertEquals(CalendarKind.SCHEDULED, entry.kind)
    }

    @Test
    fun `done heading is hidden when the toggle is off`() {
        val byDay = project(note("Shipped", scheduled = "<2026-12-02 Wed>", done = true), today = d(12, 7), showDone = false)
        assertTrue(byDay.isEmpty())
    }

    @Test
    fun `a CLOSED-only heading never appears`() {
        val byDay = project(note("Closed", closed = "[2026-12-02 Wed 10:00]", done = true), today = d(12, 7), showDone = true)
        assertTrue(byDay.isEmpty())
    }

    @Test
    fun `inactive body timestamps are ignored`() {
        val byDay = project(note("Logged", active = "[2026-12-02 Wed]"), today = d(12, 1))
        assertTrue(byDay.isEmpty())
    }

    // --- Repeating timestamps ---

    @Test
    fun `weekly repeater shows its stored date and occurrences from today, none in between`() {
        val byDay = project(note("Standup", scheduled = "<2026-12-01 Tue +1w>"), today = d(12, 9))
        assertEquals(listOf(d(12, 1), d(12, 15), d(12, 22), d(12, 29), d(1, 5, 2027)), byDay.daysOf("Standup"))
        assertEquals(false, byDay.getValue(d(12, 1)).single().isRepeat)
        assertTrue(listOf(d(12, 15), d(12, 22), d(12, 29)).all { byDay.getValue(it).single().isRepeat })
    }

    @Test
    fun `an occurrence on today shows as a repeat`() {
        val byDay = project(note("Standup", scheduled = "<2026-12-01 Tue +1w>"), today = d(12, 8))
        assertEquals(listOf(d(12, 1), d(12, 8), d(12, 15), d(12, 22), d(12, 29), d(1, 5, 2027)), byDay.daysOf("Standup"))
        assertTrue(byDay.getValue(d(12, 8)).single().isRepeat)
    }

    @Test
    fun `the same notes give different repeats on Dec 8 and Dec 9`() {
        val notes = arrayOf(note("Standup", scheduled = "<2026-12-01 Tue +1w>"), note("Gym", active = "<2026-12-02 Wed +1w>"))
        val on8 = project(*notes, today = d(12, 8))
        val on9 = project(*notes, today = d(12, 9))
        assertTrue(on8.daysOf("Standup").contains(d(12, 8)))
        assertTrue(!on9.daysOf("Standup").contains(d(12, 8)))
        assertTrue(on8.daysOf("Gym").contains(d(12, 9)) && on9.daysOf("Gym").contains(d(12, 9)))
    }

    @Test
    fun `catch-up and restart repeaters project from the stored date like plus`() {
        val plus = project(note("T", scheduled = "<2026-12-01 Tue +1w>"), today = d(12, 9)).daysOf("T")
        val catchUp = project(note("T", scheduled = "<2026-12-01 Tue ++1w>"), today = d(12, 9)).daysOf("T")
        val restart = project(note("T", scheduled = "<2026-12-01 Tue .+1w>"), today = d(12, 9)).daysOf("T")
        assertEquals(plus, catchUp)
        assertEquals(plus, restart)
    }

    @Test
    fun `repeating deadline and active stamps repeat too`() {
        val byDay = project(
            note("Due", deadline = "<2026-12-01 Tue +1w>", lineIndex = 1),
            note("Event", active = "<2026-12-01 Tue 18:00 +1w>", lineIndex = 2),
            today = d(12, 9),
        )
        assertEquals(listOf(d(12, 1), d(12, 15), d(12, 22), d(12, 29), d(1, 5, 2027)), byDay.daysOf("Due"))
        assertEquals(byDay.daysOf("Due"), byDay.daysOf("Event"))
        assertTrue(byDay.getValue(d(12, 22)).first { it.title == "Event" }.isRepeat)
    }

    @Test
    fun `done headings never repeat`() {
        val byDay = project(note("Done", scheduled = "<2026-12-01 Tue +1w>", done = true), today = d(12, 9), showDone = true)
        assertEquals(listOf(d(12, 1)), byDay.daysOf("Done"))
    }

    @Test
    fun `a future stored date repeats from the stored date on`() {
        val byDay = project(note("Later", scheduled = "<2026-12-20 Sun +1w>"), today = d(12, 7))
        assertEquals(listOf(d(12, 20), d(12, 27), d(1, 3, 2027)), byDay.daysOf("Later"))
    }

    // --- Hour repeaters ---

    @Test
    fun `four-hourly repeater gives blocks per start in Week and one entry per day in Month`() {
        val n = note("Meds", scheduled = "<2026-12-08 Tue 08:00 +4h>")
        val week = project(n, today = d(12, 8), hourly = true)
        assertEquals(
            listOf("08:00", "12:00", "16:00", "20:00").map(LocalTime::parse),
            week.getValue(d(12, 8)).map { it.start },
        )
        assertEquals(listOf(false, true, true, true), week.getValue(d(12, 8)).map { it.isRepeat })
        assertEquals(6, week.getValue(d(12, 9)).size)

        val month = project(n, today = d(12, 8), hourly = false)
        assertEquals(listOf(LocalTime.of(8, 0)), month.getValue(d(12, 8)).map { it.start })
        assertEquals(listOf(LocalTime.MIDNIGHT), month.getValue(d(12, 9)).map { it.start })
        assertTrue(d(12, 7) !in month)
    }

    @Test
    fun `hour repeater keeps its duration and skips missed days`() {
        val n = note("Shift", active = "<2026-12-01 Tue 22:00-23:30 +12h>")
        val week = project(n, today = d(12, 5), hourly = true)
        assertEquals(listOf(LocalTime.of(22, 0)), week.getValue(d(12, 1)).map { it.start })
        assertTrue((2..4).none { d(12, it) in week })
        assertEquals(
            listOf(LocalTime.of(10, 0) to LocalTime.of(11, 30), LocalTime.of(22, 0) to LocalTime.of(23, 30)),
            week.getValue(d(12, 5)).map { it.start to it.end },
        )
    }

    // --- Multi-day ranges ---

    @Test
    fun `timed multi-day range is all-day on every covered day with start and end labels`() {
        val byDay = project(note("Conf", active = "<2026-12-01 Tue 09:00>--<2026-12-03 Thu 12:00>"), today = d(11, 30))
        assertEquals(listOf(d(12, 1), d(12, 2), d(12, 3)), byDay.daysOf("Conf"))
        assertTrue(listOf(d(12, 1), d(12, 2), d(12, 3)).all { !byDay.getValue(it).single().isTimed })
        assertEquals(AllDayLabel.StartOnly(LocalTime.of(9, 0)), byDay.getValue(d(12, 1)).single().allDayLabel)
        assertEquals(AllDayLabel.None, byDay.getValue(d(12, 2)).single().allDayLabel)
        assertEquals(AllDayLabel.EndOnly(LocalTime.of(12, 0)), byDay.getValue(d(12, 3)).single().allDayLabel)
    }

    @Test
    fun `untimed multi-day range has no labels`() {
        val byDay = project(note("Trip", active = "<2026-12-30 Wed>--<2027-01-02 Sat>"), today = d(12, 1))
        assertEquals(listOf(d(12, 30), d(12, 31), d(1, 1, 2027), d(1, 2, 2027)), byDay.daysOf("Trip"))
        assertTrue(byDay.values.flatten().all { it.allDayLabel == AllDayLabel.None && it.start == null })
    }

    @Test
    fun `range clipped at the window still labels only its real ends`() {
        val byDay = project(note("Long", active = "<2026-11-27 Fri 09:00>--<2026-12-02 Wed 17:00>"), today = d(11, 1))
        assertEquals(listOf(d(11, 29), d(11, 30), d(12, 1), d(12, 2)), byDay.daysOf("Long"))
        assertEquals(AllDayLabel.None, byDay.getValue(d(11, 29)).single().allDayLabel)
        assertEquals(AllDayLabel.EndOnly(LocalTime.of(17, 0)), byDay.getValue(d(12, 2)).single().allDayLabel)
    }

    @Test
    fun `inverted same-day range is clamped to the end of the day`() {
        val byDay = project(note("Late show", active = "<2026-12-08 Tue 23:00-01:00>"), today = d(12, 1))
        val e = byDay.getValue(d(12, 8)).single()
        assertEquals(LocalTime.of(23, 0), e.start)
        assertEquals(LocalTime.MAX, e.end)
        assertTrue(d(12, 9) !in byDay)
    }

    // --- Display title ---

    @Test
    fun `every entry carries its title with org markup stripped, built by the projection`() {
        val raw = "Call [[https://example.com][the bank]] about *rent*"
        val byDay = project(
            note(raw, scheduled = "<2026-12-08 Tue +1d>"),
            note("Plain title", deadline = "<2026-12-09 Wed>"),
            today = d(12, 8),
        )
        val entries = byDay.values.flatten()
        assertTrue(entries.count { it.title == raw } > 1)
        entries.forEach { e -> assertEquals(com.rrajath.grove.ui.components.orgInlinePlainText(e.title), e.plainTitle) }
        assertEquals("Call the bank about rent", entries.first { it.title == raw }.plainTitle)
    }

    @Test
    fun `an event whose stamp is in its title shows the title without the stamp`() {
        val raw = "<2026-12-03 Thu 01:45-02:30> Appointment"
        val byDay = project(note(raw, active = "<2026-12-03 Thu 01:45-02:30>"), today = d(12, 1))
        val entry = byDay.getValue(d(12, 3)).single()
        assertEquals(raw, entry.title)
        assertEquals("Appointment", entry.plainTitle)
        assertEquals(LocalTime.of(1, 45), entry.start)
    }
}
