package com.rrajath.grove.org

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LineMatchTest {

    private val lines = listOf("* A", "body", "* B", "b body", "* C")

    @Test
    fun `matches at the hint`() {
        assertEquals(2, findLines(lines, listOf("* B", "b body"), hint = 2))
    }

    @Test
    fun `finds the single other occurrence when the lines moved`() {
        assertEquals(2, findLines(lines, listOf("* B", "b body"), hint = 0))
    }

    @Test
    fun `misses when the lines are gone`() {
        assertNull(findLines(lines, listOf("* B", "edited"), hint = 2))
    }

    @Test
    fun `misses when the lines moved and appear more than once`() {
        val twice = listOf("* X", "* B", "* Y", "* B")
        assertNull(findLines(twice, listOf("* B"), hint = 0))
    }

    @Test
    fun `prefers the hint even when the lines appear elsewhere too`() {
        val twice = listOf("* X", "* B", "* Y", "* B")
        assertEquals(3, findLines(twice, listOf("* B"), hint = 3))
    }

    @Test
    fun `misses for empty target and an out of range hint past the end`() {
        assertNull(findLines(lines, emptyList(), hint = 0))
        assertEquals(4, findLines(lines, listOf("* C"), hint = 99))
        assertNull(findLines(listOf("* A"), listOf("* A", "body"), hint = 0))
    }
}
