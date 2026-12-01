package com.rrajath.grove.testing.invariant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pins what [WriteSafety] catches, so a lenient harness can't pass a damaging write. */
class WriteSafetyTest {

    private val lf = "#+TITLE: T\n* A\nbody a\n* B\nbody b\n"

    @Test
    fun `an edit inside the range passes`() {
        assertNull(WriteSafety.violation(lf, lf.replace("body a", "body A"), Expect.Within(1 until 3)))
    }

    @Test
    fun `an edit outside the range fails`() {
        val msg = WriteSafety.violation(lf, lf.replace("body b", "body B"), Expect.Within(1 until 3))
        assertNotNull(msg)
        assertTrue(msg, msg!!.contains("line 5"))
    }

    @Test
    fun `an edit above the range fails`() {
        assertNotNull(WriteSafety.violation(lf, lf.replace("T\n", "U\n"), Expect.Within(1 until 3)))
    }

    @Test
    fun `deleting exactly the range passes`() {
        assertNull(WriteSafety.violation(lf, "#+TITLE: T\n* B\nbody b\n", Expect.Within(1 until 3)))
    }

    @Test
    fun `a CRLF line turned LF outside the range fails`() {
        val crlf = lf.replace("\n", "\r\n")
        val after = crlf.replace("body a", "body A").replace("body b\r\n", "body b\n")
        assertNotNull(WriteSafety.violation(crlf, after, Expect.Within(1 until 3)))
    }

    @Test
    fun `losing or gaining the final newline outside the range fails`() {
        assertNotNull(WriteSafety.violation(lf, lf.removeSuffix("\n"), Expect.Within(1 until 3)))
        val bare = lf.removeSuffix("\n")
        assertNotNull(WriteSafety.violation(bare, "$bare\n", Expect.Within(1 until 3)))
    }

    @Test
    fun `a dropped byte-order mark fails`() {
        assertNotNull(WriteSafety.violation("﻿$lf", lf, Expect.Within(1 until 3)))
    }

    @Test
    fun `trailing whitespace stripped outside the range fails`() {
        val before = lf.replace("body b", "body b  ")
        assertNotNull(WriteSafety.violation(before, lf, Expect.Within(1 until 3)))
    }

    @Test
    fun `a pure insertion at an allowed point passes`() {
        val after = lf.replace("* B", "* New\n* B")
        assertNull(WriteSafety.violation(lf, after, Expect.Insertion(3 until 3)))
        assertNull(WriteSafety.violation(lf, after, Expect.Insertion()))
    }

    @Test
    fun `an insertion at the wrong point fails`() {
        val after = lf.replace("* B", "* New\n* B")
        assertNotNull(WriteSafety.violation(lf, after, Expect.Insertion(5 until 6)))
    }

    @Test
    fun `an insertion that also edits a line fails`() {
        val after = lf.replace("* B", "* New\n* B").replace("body a", "body A")
        assertNotNull(WriteSafety.violation(lf, after, Expect.Insertion()))
    }

    @Test
    fun `appending to a file without a final newline may terminate its last line`() {
        val bare = lf.removeSuffix("\n")
        assertNull(WriteSafety.violation(bare, "$bare\n* New\n", Expect.Insertion(5 until 6)))
        val crlf = bare.replace("\n", "\r\n")
        assertNull(WriteSafety.violation(crlf, "$crlf\r\n* New\r\n", Expect.Insertion(5 until 6)))
    }

    @Test
    fun `terminating the last line is not allowed when the write wasn't at the end`() {
        val bare = lf.removeSuffix("\n")
        assertNotNull(WriteSafety.violation(bare, "$bare\n", Expect.Within(1 until 3)))
    }

    @Test
    fun `unchanged means byte-identical`() {
        assertNull(WriteSafety.violation(lf, lf, Expect.Unchanged))
        assertNotNull(WriteSafety.violation(lf, lf.replace("\n", "\r\n"), Expect.Unchanged))
    }

    @Test
    fun `invisible characters are spelled out in messages`() {
        assertEquals("\"<BOM>a\\tb\\r\"", WriteSafety.show("﻿a\tb\r"))
    }

    @Test
    fun `mixed line endings are judged against the uniform baseline`() {
        val mixed = Variant.MIXED_CRLF_FIRST.apply(lf)
        assertEquals(lf.replace("\n", "\r\n"), WriteSafetyCorpus.baseline(mixed, Variant.MIXED_CRLF_FIRST))
        val lfFirst = Variant.MIXED_LF_FIRST.apply(lf)
        assertEquals(lf, WriteSafetyCorpus.baseline(lfFirst, Variant.MIXED_LF_FIRST))
    }

    @Test
    fun `the corpus includes the hostile fixtures in every variant`() {
        val files = WriteSafetyCorpus.files
        assertTrue(files.any { it.source.endsWith("write-safety/odd-drawers.org") && it.variant == Variant.CRLF })
        assertTrue(files.any { it.source.endsWith("write-safety/empty.org") })
        assertTrue(files.any { it.variant == Variant.BOM })
    }
}
