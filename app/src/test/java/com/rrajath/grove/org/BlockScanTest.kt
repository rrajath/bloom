package com.rrajath.grove.org

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class BlockScanTest {

    @Test
    fun `each BEGIN maps to the END of its own type, case-insensitively`() {
        val lines = listOf(
            "#+BEGIN_QUOTE", // 0
            "  #+begin_src kotlin", // 1
            "  #+end_src", // 2
            "#+END_QUOTE", // 3
            "#+BEGIN_EXAMPLE", // 4: unterminated
            "text", // 5
        )
        assertArrayEquals(intArrayOf(3, 2, -1, -1, -1, -1), BlockScan.closingLines(lines))
    }

    @Test
    fun `a block never closes past a boundary line`() {
        val lines = listOf("#+BEGIN_SRC", "x", "* Heading", "#+END_SRC")
        assertEquals(-1, BlockScan.closingLines(lines, isBoundary = { it == 2 })[0])
        assertEquals(3, BlockScan.closingLines(lines)[0])
    }

    @Test
    fun `the marker regexes are the ones Read mode and the block editor use`() {
        val doc = OrgParser.parse("* H\n#+NAME: x\n#+BEGIN_SRC sh\necho\n#+END_SRC\n")
        assertEquals(1..4, OrgMutations.blockRange(doc, 2))
        val block = BlockParser.parse(doc.lines.subList(1, 5)).single() as OrgBlock.Block
        assertEquals("SRC", block.kind)
        assertEquals(listOf("#+NAME: x"), block.affiliated)
    }
}
