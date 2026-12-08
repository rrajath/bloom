package com.rrajath.grove.ui.agenda

import com.rrajath.grove.testing.support.english

import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.org.OrgTimestamp
import com.rrajath.grove.org.PlanningKind
import com.rrajath.grove.search.NoteMeta
import com.rrajath.grove.settings.GroveSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Regression coverage for tag inheritance in the agenda: a heading's row must
 * show its own tags *and* every ancestor's tags (org-mode tag inheritance),
 * not just its own. [com.rrajath.grove.org.OrgParserTest] already locks in
 * `OrgDocument.inheritedTags` itself; this locks in that [AgendaViewModel.row]
 * actually renders that field rather than the headline's own-only tags.
 */
class AgendaViewModelRowTest {

    private val today = LocalDate.of(2025, 6, 11)

    /** Mirrors [com.rrajath.grove.data.NoteMetaMapping.toNoteMeta] without Room. */
    private fun note(
        title: String,
        tags: List<String>,
        inheritedTags: List<String>,
        scheduled: String? = null,
        deadline: String? = null,
        keyword: String? = "TODO",
    ) = NoteMeta(
        fileName = "notes.org",
        lineIndex = 0,
        title = title,
        keyword = keyword,
        isDoneKeyword = false,
        priority = null,
        tags = tags,
        inheritedTags = inheritedTags,
        scheduled = scheduled,
        deadline = deadline,
        closed = null,
        createdAt = null,
        lastModified = 0L,
        searchText = title,
    )

    @Test
    fun `agenda row shows own tags plus every ancestor's tags`() {
        val text = """
            * Maintenance Projects              :maintenance:
            ** TODO Car Service Maintenance     :service:
            SCHEDULED: <2025-06-11 Wed>
        """.trimIndent()

        val doc = OrgParser.parse(text)
        val carService = doc.headlines.single { it.title == "Car Service Maintenance" }

        // Sanity check on the underlying computation this test relies on.
        assertEquals(listOf("service"), carService.tags)
        assertEquals(listOf("service", "maintenance"), doc.inheritedTags(carService))

        val meta = note(
            title = carService.title,
            tags = carService.tags,
            inheritedTags = doc.inheritedTags(carService),
            scheduled = "<2025-06-11 Wed>",
        )

        val row = AgendaViewModel.row(meta, today, showDate = false, p = GroveSettings())

        val tagChip = row.meta.single { it.tone == AgendaMetaTone.TAG }
        assertEquals(":service:maintenance:", tagChip.text.english())
    }

    @Test
    fun `agenda row for a top-level heading shows only its own tags`() {
        val meta = note(
            title = "Standalone task",
            tags = listOf("urgent"),
            inheritedTags = listOf("urgent"),
            scheduled = "<2025-06-11 Wed>",
        )

        val row = AgendaViewModel.row(meta, today, showDate = false, p = GroveSettings())

        val tagChip = row.meta.single { it.tone == AgendaMetaTone.TAG }
        assertEquals(":urgent:", tagChip.text.english())
    }

    @Test
    fun `an event row renders its own time range and no overdue styling`() {
        val meta = note(title = "Team offsite", tags = emptyList(), inheritedTags = emptyList())
        val ts = OrgTimestamp.parse("<2025-06-13 Fri 09:00-17:00>")!!

        val row = AgendaViewModel.row(
            meta, today, showDate = false, p = GroveSettings(),
            activeTs = ts, eventDay = LocalDate.of(2025, 6, 13),
        )

        assertEquals(ts, row.activeTs)
        assertTrue(row.meta.any { it.text.english() == "09:00–17:00" })
        // Events never carry overdue / deadline styling.
        assertTrue(row.meta.none { it.tone == AgendaMetaTone.DANGER })
        assertNull(row.scheduledTs)
    }

    @Test
    fun `the event day chip shows only when the row is not under a day section`() {
        val meta = note(title = "Team offsite", tags = emptyList(), inheritedTags = emptyList())
        val ts = OrgTimestamp.parse("<2025-06-13 Fri>")!!

        // Under a day section (eventDay set): the header names the day, so no chip.
        val grouped = AgendaViewModel.row(
            meta, today, showDate = false, p = GroveSettings(),
            activeTs = ts, eventDay = LocalDate.of(2025, 6, 13),
        )
        assertTrue(grouped.meta.none { it.tone == AgendaMetaTone.EVENT })

        // No day section (eventDay null): the row carries the day itself.
        val loose = AgendaViewModel.row(meta, today, showDate = false, p = GroveSettings(), activeTs = ts)
        assertEquals("Friday", loose.meta.single { it.tone == AgendaMetaTone.EVENT }.text.english())
    }

    @Test
    fun `a ranged active timestamp's day chip names the occurrence day, not the range start`() {
        val meta = note(title = "Learning elisp", tags = emptyList(), inheritedTags = emptyList())
        // Range spans Jun 10-12; today (Jun 12) falls inside it, so the chip
        // must read "Today", not dayLabel of the range's start (Jun 10).
        val ts = OrgTimestamp(date = LocalDate.of(2025, 6, 10), rangeEnd = LocalDate.of(2025, 6, 12))
        val todayInRange = LocalDate.of(2025, 6, 12)

        val row = AgendaViewModel.row(
            meta, todayInRange, showDate = false, p = GroveSettings(agendaShowTimestamps = true),
            activeTs = ts, eventDay = todayInRange,
        )

        assertEquals("Today", row.meta.single { it.tone == AgendaMetaTone.EVENT }.text.english())
    }

    @Test
    fun `isEvent is true for any keyword-less agenda heading`() {
        val ts = OrgTimestamp.parse("<2025-06-13 Fri>")!!
        val eventDay = LocalDate.of(2025, 6, 13)

        val event = AgendaViewModel.row(
            note("Team offsite", emptyList(), emptyList(), keyword = null),
            today, showDate = false, p = GroveSettings(), activeTs = ts, eventDay = eventDay,
        )
        assertTrue(event.isEvent)

        // Same heading, but it carries a keyword: still a task.
        val keyworded = AgendaViewModel.row(
            note("Review PR", emptyList(), emptyList(), keyword = "NEXT"),
            today, showDate = false, p = GroveSettings(), activeTs = ts, eventDay = eventDay,
        )
        assertEquals(false, keyworded.isEvent)

        // A scheduled heading with no keyword is also an event: nothing to complete.
        val scheduled = AgendaViewModel.row(
            note("Just scheduled", emptyList(), emptyList(), scheduled = "<2025-06-11 Wed>", keyword = null),
            today, showDate = false, p = GroveSettings(),
        )
        assertTrue(scheduled.isEvent)
    }

    @Test
    fun `repeaterKind and hasDoneAffordance for a keyword-less repeating SCHEDULED row`() {
        val row = AgendaViewModel.row(
            note("Take out compost", emptyList(), emptyList(), scheduled = "<2025-06-09 Mon +1w>", keyword = null),
            today, showDate = false, p = GroveSettings(),
        )
        assertTrue(row.isEvent)
        assertEquals(PlanningKind.SCHEDULED, row.repeaterKind)
        assertTrue(row.hasDoneAffordance)
    }

    @Test
    fun `repeaterKind and hasDoneAffordance for a keyword-less repeating DEADLINE row`() {
        val row = AgendaViewModel.row(
            note("Renew passport", emptyList(), emptyList(), deadline = "<2025-06-20 Fri +1y>", keyword = null),
            today, showDate = false, p = GroveSettings(),
        )
        assertEquals(PlanningKind.DEADLINE, row.repeaterKind)
        assertTrue(row.hasDoneAffordance)
    }

    @Test
    fun `repeaterKind and hasDoneAffordance for a keyword-less repeating bare active row`() {
        val ts = OrgTimestamp.parse("<2025-06-13 Fri +1w>")!!
        val row = AgendaViewModel.row(
            note("Standup", emptyList(), emptyList(), keyword = null),
            today, showDate = false, p = GroveSettings(),
            activeTs = ts, eventDay = LocalDate.of(2025, 6, 13),
        )
        assertEquals(PlanningKind.ACTIVE, row.repeaterKind)
        assertTrue(row.hasDoneAffordance)
    }

    @Test
    fun `repeaterKind is null and hasDoneAffordance is false for a plain keyword-less event`() {
        val ts = OrgTimestamp.parse("<2025-06-13 Fri>")!!
        val row = AgendaViewModel.row(
            note("Team offsite", emptyList(), emptyList(), keyword = null),
            today, showDate = false, p = GroveSettings(),
            activeTs = ts, eventDay = LocalDate.of(2025, 6, 13),
        )
        assertNull(row.repeaterKind)
        assertTrue(!row.hasDoneAffordance)
    }

    @Test
    fun `repeaterKind is null for a keyworded task even when its SCHEDULED repeats`() {
        val row = AgendaViewModel.row(
            note("Water plants", emptyList(), emptyList(), scheduled = "<2025-06-09 Mon +1w>", keyword = "TODO"),
            today, showDate = false, p = GroveSettings(),
        )
        // A real task's done affordance is the ordinary checkbox, not advanceRepeater.
        assertNull(row.repeaterKind)
        assertTrue(row.hasDoneAffordance)
    }

    @Test
    fun `agendaShowTimestamps is off by default, so a scheduled row under a day section shows no date chip`() {
        val meta = note(title = "Standalone task", tags = emptyList(), inheritedTags = emptyList(), scheduled = "<2025-06-11 Wed>")

        val row = AgendaViewModel.row(meta, today, showDate = false, p = GroveSettings())

        assertTrue(row.meta.none { it.tone == AgendaMetaTone.NORMAL || it.tone == AgendaMetaTone.DANGER })
    }

    @Test
    fun `agendaShowTimestamps adds the scheduled date chip even under a day section`() {
        val meta = note(title = "Standalone task", tags = emptyList(), inheritedTags = emptyList(), scheduled = "<2025-06-11 Wed>")

        val row = AgendaViewModel.row(meta, today, showDate = false, p = GroveSettings(agendaShowTimestamps = true))

        val chip = row.meta.single { it.tone == AgendaMetaTone.NORMAL }
        assertEquals("Today", chip.text.english())
        assertEquals(AgendaMetaIcon.CALENDAR, chip.icon)
    }

    @Test
    fun `agendaShowTimestamps adds the scheduled chip alongside the existing deadline chip, not instead of it`() {
        val meta = note(
            title = "Both dates", tags = emptyList(), inheritedTags = emptyList(),
            scheduled = "<2025-06-11 Wed>", deadline = "<2025-06-13 Fri>",
        )

        val row = AgendaViewModel.row(meta, today, showDate = false, p = GroveSettings(agendaShowTimestamps = true))

        val scheduledChip = row.meta.single { it.tone == AgendaMetaTone.NORMAL }
        assertEquals("Today", scheduledChip.text.english())
        assertEquals(AgendaMetaIcon.CALENDAR, scheduledChip.icon)
        val deadlineChip = row.meta.single { it.tone == AgendaMetaTone.DANGER }
        assertTrue(deadlineChip.text.english().startsWith("⚑"))
        assertEquals(AgendaMetaIcon.NONE, deadlineChip.icon)
    }

    @Test
    fun `agendaShowTimestamps leaves a deadline-only row's chip untouched, with no icon`() {
        val meta = note(title = "Deadline only", tags = emptyList(), inheritedTags = emptyList(), deadline = "<2025-06-20 Fri>")

        val row = AgendaViewModel.row(meta, today, showDate = false, p = GroveSettings(agendaShowTimestamps = true))

        val chip = row.meta.single { it.tone == AgendaMetaTone.DANGER }
        assertEquals("⚑ due", chip.text.english())
        assertEquals(AgendaMetaIcon.NONE, chip.icon)
    }

    @Test
    fun `agendaShowTimestamps shows the event day chip even under a day section, with the event-dot icon`() {
        val meta = note(title = "Team offsite", tags = emptyList(), inheritedTags = emptyList())
        val ts = OrgTimestamp.parse("<2025-06-13 Fri>")!!

        val row = AgendaViewModel.row(
            meta, today, showDate = false, p = GroveSettings(agendaShowTimestamps = true),
            activeTs = ts, eventDay = LocalDate.of(2025, 6, 13),
        )

        val chip = row.meta.single { it.tone == AgendaMetaTone.EVENT }
        assertEquals("Friday", chip.text.english())
        assertEquals(AgendaMetaIcon.EVENT_DOT, chip.icon)
    }

    // --- issue #116: past SCHEDULED is carried over, past DEADLINE is late ---

    private fun plain(scheduled: String? = null, deadline: String? = null) =
        note(title = "Task", tags = emptyList(), inheritedTags = emptyList(), scheduled = scheduled, deadline = deadline)

    @Test
    fun `a carried-over row shows a calm calendar ago chip, never red`() {
        val row = AgendaViewModel.row(plain(scheduled = "<2025-06-09 Mon>"), today, showDate = false, p = GroveSettings())

        val chip = row.meta.single()
        assertEquals("2d ago", chip.text.english())
        assertEquals(AgendaMetaTone.NORMAL, chip.tone)
        assertEquals(AgendaMetaIcon.CALENDAR, chip.icon)
    }

    @Test
    fun `a carried-over row with a deadline ahead shows how far off it is`() {
        val row = AgendaViewModel.row(
            plain(scheduled = "<2025-06-09 Mon>", deadline = "<2025-06-14 Sat>"), today, showDate = false, p = GroveSettings(),
        )

        assertEquals(listOf("2d ago", "⚑ Jun 14 · in 3d"), row.meta.map { it.text.english() })
        assertEquals(AgendaMetaTone.DANGER, row.meta[1].tone)
    }

    @Test
    fun `a carried-over row with a deadline today says due`() {
        val row = AgendaViewModel.row(
            plain(scheduled = "<2025-06-09 Mon>", deadline = "<2025-06-11 Wed>"), today, showDate = false, p = GroveSettings(),
        )

        assertEquals(listOf("2d ago", "⚑ due"), row.meta.map { it.text.english() })
    }

    @Test
    fun `a missed deadline row reads late with the scheduled date as a muted calendar chip`() {
        val row = AgendaViewModel.row(
            plain(scheduled = "<2025-06-05 Thu>", deadline = "<2025-06-09 Mon>"), today, showDate = true, p = GroveSettings(),
        )

        assertEquals(listOf("⚑ Jun 9 · 2d late", "Jun 5"), row.meta.map { it.text.english() })
        assertEquals(AgendaMetaTone.DANGER, row.meta[0].tone)
        assertEquals(AgendaMetaIcon.NONE, row.meta[0].icon)
        assertEquals(AgendaMetaTone.MUTED, row.meta[1].tone)
        assertEquals(AgendaMetaIcon.CALENDAR, row.meta[1].icon)
    }

    @Test
    fun `a deadline-only missed row reads late with no scheduled chip`() {
        val row = AgendaViewModel.row(plain(deadline = "<2025-06-08 Sun>"), today, showDate = true, p = GroveSettings())

        assertEquals(listOf("⚑ Jun 8 · 3d late"), row.meta.map { it.text.english() })
    }

    // --- clock format (12h / 24h) ---

    private fun <T> inEnglish(block: () -> T): T {
        val previous = com.rrajath.grove.org.DateLocales.uiOverride
        com.rrajath.grove.org.DateLocales.uiOverride = java.util.Locale.US
        return try {
            block()
        } finally {
            com.rrajath.grove.org.DateLocales.uiOverride = previous
        }
    }

    private fun timeChip(row: AgendaRow): String =
        row.meta.single { it.tone == AgendaMetaTone.NORMAL && it.icon == AgendaMetaIcon.NONE }.text.english()

    @Test
    fun `a timed scheduled row follows the device clock format`() = inEnglish {
        val m = plain(scheduled = "<2025-06-11 Wed 14:05-15:30>")
        assertEquals("14:05–15:30", timeChip(AgendaViewModel.row(m, today, showDate = false, p = GroveSettings(), is24Hour = true)))
        assertEquals("2:05 PM–3:30 PM", timeChip(AgendaViewModel.row(m, today, showDate = false, p = GroveSettings(), is24Hour = false)))
    }

    @Test
    fun `an event row's time range follows the device clock format`() = inEnglish {
        val ts = OrgTimestamp.parse("<2025-06-11 Wed 09:00-10:30>")!!
        val m = note("Standup", emptyList(), emptyList(), keyword = null)
        val twelve = AgendaViewModel.row(m, today, showDate = false, p = GroveSettings(), activeTs = ts, eventDay = today, is24Hour = false)
        val twentyFour = AgendaViewModel.row(m, today, showDate = false, p = GroveSettings(), activeTs = ts, eventDay = today, is24Hour = true)
        assertEquals("9:00 AM–10:30 AM", timeChip(twelve))
        assertEquals("09:00–10:30", timeChip(twentyFour))
    }

    @Test
    fun `a repeat preview row's time follows the device clock format`() = inEnglish {
        val ts = OrgTimestamp.parse("<2025-06-18 Wed 18:00 +1w>")!!
        val m = plain(scheduled = "<2025-06-11 Wed 18:00 +1w>")
        val row = AgendaViewModel.row(
            m, today, showDate = false, p = GroveSettings(),
            placement = RowPlacement.Repeat(PlanningKind.SCHEDULED, ts), is24Hour = false,
        )
        assertEquals("6:00 PM", timeChip(row))
    }

    // ---------------------------------------------------------------- Calendar Day Detail rows (RowPlacement.CalendarDay)

    private fun calendarNote(line: Int, title: String, scheduled: String? = null, deadline: String? = null) = NoteMeta(
        fileName = "cal.org",
        lineIndex = line,
        title = title,
        keyword = "TODO",
        isDoneKeyword = false,
        priority = null,
        tags = emptyList(),
        inheritedTags = emptyList(),
        scheduled = scheduled,
        deadline = deadline,
        closed = null,
        createdAt = null,
        lastModified = 0L,
        searchText = title,
    )

    private fun AgendaRow.metaText(): List<String> = meta.map { it.text.english() }

    @Test
    fun `calendar day row on a past deadline shows the deadline without a late chip`() {
        val today = LocalDate.of(2026, 12, 7)
        val notes = listOf(calendarNote(3, "Pay rent", deadline = "<2026-12-03 Thu>"))

        val rows = AgendaViewModel.calendarDayRows(notes, LocalDate.of(2026, 12, 3), today, GroveSettings(), is24Hour = true)

        val row = rows.single()
        assertEquals("Pay rent", row.title)
        val danger = row.meta.filter { it.tone == AgendaMetaTone.DANGER }.map { it.text.english() }
        assertEquals("only the deadline marker reads red", 1, danger.size)
        assertTrue("the marker names the deadline: $danger", danger.single().contains("due"))
        assertTrue("no lateness or age on a physical calendar: ${row.metaText()}", row.metaText().none { "late" in it || "ago" in it })
        // And the overdue deadline is not carried onto today.
        assertTrue(AgendaViewModel.calendarDayRows(notes, today, today, GroveSettings(), is24Hour = true).isEmpty())
    }

    @Test
    fun `calendar day row for a heading scheduled and due the same day is a single row`() {
        val today = LocalDate.of(2026, 12, 1)
        val notes = listOf(calendarNote(5, "Ship it", scheduled = "<2026-12-04 Fri 09:30>", deadline = "<2026-12-04 Fri>"))

        val rows = AgendaViewModel.calendarDayRows(notes, LocalDate.of(2026, 12, 4), today, GroveSettings(), is24Hour = true)

        val row = rows.single()
        assertEquals(1, row.meta.count { it.tone == AgendaMetaTone.DANGER })
        assertTrue("its own time range: ${row.metaText()}", "09:30" in row.metaText())
    }

    @Test
    fun `calendar day row on a schedule-only day has no deadline marker`() {
        val today = LocalDate.of(2026, 12, 1)
        val notes = listOf(calendarNote(5, "Draft", scheduled = "<2026-12-02 Wed>", deadline = "<2026-12-04 Fri>"))

        val row = AgendaViewModel.calendarDayRows(notes, LocalDate.of(2026, 12, 2), today, GroveSettings(), is24Hour = true).single()

        assertTrue("the deadline is another day: ${row.metaText()}", row.meta.none { it.tone == AgendaMetaTone.DANGER })
    }

    @Test
    fun `calendar day row for a repeat occurrence carries the repeat marker and its 12-hour time`() {
        val today = LocalDate.of(2026, 12, 9)
        val notes = listOf(calendarNote(7, "Water plants", scheduled = "<2026-12-01 Tue 09:00 +1w>"))

        val row = AgendaViewModel.calendarDayRows(notes, LocalDate.of(2026, 12, 15), today, GroveSettings(), is24Hour = false).single()

        assertTrue(row.metaText().toString(), "9:00 AM" in row.metaText())
        assertTrue(row.metaText().toString(), "↻ +1w" in row.metaText())
        assertEquals(PlanningKind.SCHEDULED, row.previewKind)
        // Dec 8 lies between the stored date and today: no row there.
        assertTrue(AgendaViewModel.calendarDayRows(notes, LocalDate.of(2026, 12, 8), today, GroveSettings(), is24Hour = false).isEmpty())
    }
}
