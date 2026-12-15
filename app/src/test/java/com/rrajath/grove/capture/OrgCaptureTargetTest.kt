package com.rrajath.grove.capture

import org.junit.Assert.assertEquals
import org.junit.Test

class OrgCaptureTargetTest {

    @Test
    fun `top and bottom of file`() {
        assertEquals(""":target (file "tasks.org") :prepend t""", orgCaptureTarget("tasks.org", TargetLocation.TopOfFile))
        assertEquals(""":target (file "tasks.org")""", orgCaptureTarget("tasks.org", TargetLocation.BottomOfFile))
    }

    @Test
    fun `under heading prefers id, then outline path, then title`() {
        assertEquals(
            """:target (id "ABC")""",
            orgCaptureTarget("t.org", TargetLocation.UnderHeading(id = "ABC", path = listOf("Tasks"))),
        )
        assertEquals(
            """:target (file+olp "t.org" "Work" "Tasks")""",
            orgCaptureTarget("t.org", TargetLocation.UnderHeading(path = listOf("Work", "Tasks"))),
        )
        assertEquals(
            """:target (file+headline "t.org" "Tasks")""",
            orgCaptureTarget("t.org", TargetLocation.UnderHeading(title = "Tasks")),
        )
    }

    @Test
    fun `datetree with heading and tree type`() {
        assertEquals(""":target (file+datetree "w.org")""", orgCaptureTarget("w.org", TargetLocation.Datetree()))
        assertEquals(
            """:target (file+olp+datetree "w.org" "Meetings") :tree-type week""",
            orgCaptureTarget("w.org", TargetLocation.Datetree(path = listOf("Meetings"), treeType = DatetreeType.WEEK)),
        )
        assertEquals(
            """:target (file+datetree "w.org") :tree-type month""",
            orgCaptureTarget("w.org", TargetLocation.Datetree(treeType = DatetreeType.MONTH)),
        )
    }

    @Test
    fun `quotes and backslashes are escaped`() {
        assertEquals(
            """:target (file+olp "a.org" "Say \"hi\" \\ bye")""",
            orgCaptureTarget("a.org", TargetLocation.UnderHeading(path = listOf("Say \"hi\" \\ bye"))),
        )
    }

    @Test
    fun `empty lines use the shorthand when both sides match`() {
        val bottom = """:target (file "t.org")"""
        fun target(before: Int, after: Int) = orgCaptureTarget("t.org", TargetLocation.BottomOfFile, before, after)
        assertEquals("$bottom :empty-lines 1", target(1, 1))
        assertEquals("$bottom :empty-lines-before 2", target(2, 0))
        assertEquals("$bottom :empty-lines-after 1", target(0, 1))
        assertEquals("$bottom :empty-lines-before 1 :empty-lines-after 2", target(1, 2))
        assertEquals(bottom, target(0, 0))
    }
}
