package com.rrajath.grove.org

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LineDiffTest {

    private val before = OrgParser.parse(
        """
        * TODO A
        - [ ] one
        - [ ] two
        * B
        * C
        """.trimIndent() + "\n"
    )

    private fun diff(after: String) = LineDiff(before, OrgParser.parse(after))

    private fun line(title: String) = before.headlines.first { it.title == title }.lineIndex

    @Test
    fun `lines before and after an insertion carry over, the later ones shifted`() {
        val d = diff(before.text.replace("* TODO A\n", "* TODO A\nCLOSED: [2026-10-30 Fri]\n"))
        assertEquals(line("A"), d.heading(line("A")))
        assertEquals(line("B") + 1, d.heading(line("B")))
        assertEquals(2, d.bodyLine(1))
    }

    @Test
    fun `a heading whose own line changed is followed by its title`() {
        val d = diff(before.text.replace("* TODO A\n", "* DONE A\nCLOSED: [2026-10-30 Fri]\n"))
        assertEquals(line("A"), d.heading(line("A")))
        assertEquals(line("C") + 1, d.heading(line("C")))
    }

    @Test
    fun `reordered headings inside the changed run are not followed`() {
        val d = diff(before.text.replace("* B\n* C\n", "* C\n* B\n"))
        assertNull(d.heading(line("B")))
        assertNull(d.heading(line("C")))
        assertEquals(line("A"), d.heading(line("A")))
    }

    @Test
    fun `a toggled checklist item is still followed, a rewritten line is not`() {
        assertEquals(1, diff(before.text.replace("- [ ] one", "- [X] one")).bodyLine(1))
        assertNull(diff(before.text.replace("- [ ] one", "- [ ] uno")).bodyLine(1))
    }

    @Test
    fun `headingRemap follows every heading through changes in two places`() {
        val was = OrgParser.parse("* TODO A\n:LOGBOOK:\nCLOCK: [2026-10-30 Fri 09:00]\n:END:\n* TODO B\nBody.\n")
        val now = OrgParser.parse("* TODO A\n* TODO B\n:LOGBOOK:\nCLOCK: [2026-10-30 Fri 09:00]\n:END:\nBody.\n")
        val remap = headingRemap(was, now)
        assertEquals(0, remap(0))
        assertEquals(1, remap(4))
        assertNull("a body line is not a heading", remap(5))
    }

    @Test
    fun `headingRemap falls back to the line diff when headings changed`() {
        val after = OrgParser.parse(before.text.lines().filterNot { it.startsWith("* ") && it.contains(before.headlines.last().title) }.joinToString("\n"))
        val remap = headingRemap(before, after)
        val expected = LineDiff(before, after)
        assertEquals(expected.heading(line("A")), remap(line("A")))
        assertEquals(expected.heading(line("B")), remap(line("B")))
        assertNull(remap(line("C")))
    }
}
