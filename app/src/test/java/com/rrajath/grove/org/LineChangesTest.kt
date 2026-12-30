package com.rrajath.grove.org

import org.junit.Assert.assertEquals
import org.junit.Test

/** How an open editor takes over the cookie lines a save rewrote. */
class LineChangesTest {

    private val saved = "* Project [1/2]\n** DONE Alpha"
    private val written = "* Project [2/2]\n** DONE Alpha"

    @Test
    fun `text typed while the save ran is kept, wherever it moved the heading`() {
        val typed = "intro\n$saved typed"
        assertEquals("intro\n$written typed", typed.withChanges(lineChanges(saved, written, 0)))
    }

    @Test
    fun `changes are placed relative to where the buffer sits in the file`() {
        val changes = lineChanges("* Above\n$saved", "* Above\n$written", 1)
        assertEquals(written, saved.withChanges(changes))
    }

    @Test
    fun `the cursor stays by the same text when a cookie grows`() {
        val before = "* Project [0%]\nbody"
        val after = "* Project [50%]\nbody"
        assertEquals(after.length, cursorAfterLineEdits(before, after, before.length))
        assertEquals(after.indexOf("] ") + 1, cursorAfterLineEdits(before, after, before.indexOf("] ") + 1))
        assertEquals(2, cursorAfterLineEdits(before, after, 2))
        assertEquals(before.indexOf('\n') + 1, cursorAfterLineEdits(before, after, before.indexOf('\n') + 1) - 1)
    }
}
