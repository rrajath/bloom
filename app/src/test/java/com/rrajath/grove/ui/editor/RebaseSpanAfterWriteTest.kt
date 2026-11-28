package com.rrajath.grove.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RebaseSpanAfterWriteTest {

    private fun lines(vararg l: String) = l.toList()

    @Test
    fun `a change after the span leaves it`() {
        val before = lines("* A", "body", "* B", "CLOCK: open")
        val after = lines("* A", "body", "* B", "CLOCK: closed")
        assertEquals(0..1, rebaseSpanAfterWrite(before, after, 0..1))
    }

    @Test
    fun `lines removed above the span shift it up`() {
        val before = lines("* A", ":LOGBOOK:", "CLOCK: x", ":END:", "* B", "body")
        val after = lines("* A", "* B", "body")
        assertEquals(1..2, rebaseSpanAfterWrite(before, after, 4..5))
    }

    @Test
    fun `lines inserted above the span shift it down`() {
        val before = lines("* A", "* B", "body")
        val after = lines("* A", ":LOGBOOK:", "CLOCK: x", ":END:", "* B", "body")
        assertEquals(4..5, rebaseSpanAfterWrite(before, after, 1..2))
    }

    @Test
    fun `a change inside the span gives null`() {
        val before = lines("* A", "* B", "CLOCK: open")
        val after = lines("* A", "* B", "CLOCK: closed")
        assertNull(rebaseSpanAfterWrite(before, after, 1..2))
    }

    @Test
    fun `no change keeps the span`() {
        val l = lines("* A", "* B")
        assertEquals(1..1, rebaseSpanAfterWrite(l, l, 1..1))
    }
}
