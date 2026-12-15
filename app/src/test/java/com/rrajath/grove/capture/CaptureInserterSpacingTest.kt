package com.rrajath.grove.capture

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/**
 * A template's empty lines before/after the entry, matching Emacs's
 * `:empty-lines-before` / `:empty-lines-after`: the blank run next to the
 * entry becomes exactly N, and removing a draft puts the file back.
 */
class CaptureInserterSpacingTest {

    private val today = LocalDate.of(2025, 6, 11)

    private fun ins(
        doc: String,
        location: TargetLocation,
        entry: String,
        before: Int = 0,
        after: Int = 0,
        bodyOnly: Boolean = false,
    ) = CaptureInserter.insert(
        doc, location, entry, today, bodyOnly = bodyOnly, emptyLinesBefore = before, emptyLinesAfter = after,
    )

    @Test
    fun `bottom of file adds one empty line after`() {
        assertEquals("* a\n* e\n\n", ins("* a\n", TargetLocation.BottomOfFile, "* e", after = 1).newText)
    }

    @Test
    fun `before collapses a longer blank run to exactly N`() {
        assertEquals("* a\n\n* e\n", ins("* a\n\n\n\n", TargetLocation.BottomOfFile, "* e", before = 1).newText)
    }

    @Test
    fun `before adds missing empty lines`() {
        assertEquals("* a\n\n\n* e\n", ins("* a\n", TargetLocation.BottomOfFile, "* e", before = 2).newText)
    }

    @Test
    fun `whitespace-only lines count as blank`() {
        assertEquals("* a\n\n* e\n", ins("* a\n  \n\t\n", TargetLocation.BottomOfFile, "* e", before = 1).newText)
    }

    @Test
    fun `after only leaves the blank lines above alone`() {
        assertEquals("* a\n\n\n* e\n\n", ins("* a\n\n\n", TargetLocation.BottomOfFile, "* e", after = 1).newText)
    }

    @Test
    fun `before_atStartOfFile_addsNothing`() {
        assertEquals("* e\n\n* a\n", ins("* a\n", TargetLocation.TopOfFile, "* e", before = 1, after = 1).newText)
    }

    @Test
    fun `top of file after a preamble gets both sides`() {
        assertEquals(
            "#+TITLE: X\n\n* e\n\n* a\n",
            ins("#+TITLE: X\n* a\n", TargetLocation.TopOfFile, "* e", before = 1, after = 1).newText,
        )
    }

    @Test
    fun `after_atEofWithoutNewline_terminates`() {
        assertEquals("* a\n* e\n\n", ins("* a", TargetLocation.BottomOfFile, "* e", after = 1).newText)
    }

    @Test
    fun `empty file gets the entry and the empty lines after`() {
        assertEquals("* e\n\n", ins("", TargetLocation.BottomOfFile, "* e", before = 1, after = 1).newText)
    }

    @Test
    fun `under heading collapses the gap before the next sibling`() {
        val doc = "* P\n** c\n\n\n\n* Q\n"
        assertEquals(
            "* P\n** c\n\n** e\n\n* Q\n",
            ins(doc, TargetLocation.UnderHeading(title = "P"), "* e", before = 1, after = 1).newText,
        )
    }

    @Test
    fun `body-only item gets spacing on both sides`() {
        val doc = "* Shop\n- [ ] a\n\n* Q\n"
        assertEquals(
            "* Shop\n- [ ] a\n\n- [ ] b\n\n* Q\n",
            ins(doc, TargetLocation.UnderHeading(title = "Shop"), "- [ ] b", before = 1, after = 1, bodyOnly = true).newText,
        )
    }

    @Test
    fun `datetree spaces the entry but not the headings it creates`() {
        val month = CaptureInserter.monthTitle(today)
        val day = CaptureInserter.dayTitle(today)
        assertEquals(
            "* 2025\n** $month\n*** $day\n\n**** e\n\n",
            ins("", TargetLocation.Datetree(), "e", before = 1, after = 1).newText,
        )
    }

    @Test
    fun `insertedAtLine_pointsAtEntry`() {
        val result = ins("* a\n", TargetLocation.BottomOfFile, "* e\nbody", before = 2)
        assertEquals(3, result.insertedAtLine)
        assertEquals(listOf("* e", "body"), result.entryLines)
    }

    private val removalCases: List<Triple<String, TargetLocation, Boolean>> = listOf(
        Triple("* a\n\n\n\n", TargetLocation.BottomOfFile, false),
        Triple("* a\n  \n", TargetLocation.BottomOfFile, false),
        Triple("* a", TargetLocation.BottomOfFile, false),
        Triple("#+TITLE: X\n\n\n* a\n", TargetLocation.TopOfFile, false),
        Triple("* a\n", TargetLocation.TopOfFile, false),
        Triple("* P\n** c\n\n\n\n* Q\n", TargetLocation.UnderHeading(title = "P"), false),
        Triple("* P\n\n\n** c\n", TargetLocation.UnderHeading(title = "P", appendLast = false), false),
        Triple("* Shop\n- [ ] a\n\n\n* Q\n", TargetLocation.UnderHeading(title = "Shop"), true),
        Triple("* 2025\n** 2025-06 June\n*** 2025-06-11 Wednesday\n\n\n", TargetLocation.Datetree(), false),
        Triple("#+TITLE: J\n\n\n", TargetLocation.Datetree(), false),
    )

    @Test
    fun `remove_restoresCollapsedBlanks`() {
        for ((doc, loc, bodyOnly) in removalCases) {
            for ((before, after) in listOf(1 to 0, 0 to 1, 1 to 1, 2 to 3)) {
                val result = ins(doc, loc, "* e\nbody", before, after, bodyOnly)
                // A file without a final newline gains one when the entry's spacing lands at the end.
                val expected = if (!doc.endsWith("\n") && after > 0) "$doc\n" else doc
                assertEquals("$doc / $loc / $before,$after", expected, CaptureInserter.removeInsertion(result.newText, result))
            }
        }
    }

    @Test
    fun `reinsert_isIdempotent`() {
        for ((doc, loc, bodyOnly) in removalCases) {
            val first = ins(doc, loc, "* e\nbody", 1, 2, bodyOnly)
            val again = ins(CaptureInserter.removeInsertion(first.newText, first), loc, "* e\nbody", 1, 2, bodyOnly)
            assertEquals("$doc / $loc", first.newText, again.newText)
        }
    }

    @Test
    fun `remove keeps the spacing when a pad line was typed into`() {
        val result = ins("* a\n", TargetLocation.BottomOfFile, "* e", before = 1)
        val edited = result.newText.replace("* a\n\n", "* a\nnote\n")
        // The pad line is no longer blank: only the entry goes, the user's line stays.
        assertEquals("* a\nnote\n", CaptureInserter.removeInsertion(edited, result))
    }
}
