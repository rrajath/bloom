package com.rrajath.grove.ai

import com.rrajath.grove.org.OrgKeywords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class InboxAppenderTest {

    private val entry = """
        * TODO 搭建CI流程 :planning:@computer:
        ** TODO 需求澄清与范围
        *** 与干系人确认目标
        """.trimIndent()

    @Test
    fun `creates a new inbox with just the subtree`() {
        assertEquals("inbox.org", InboxAppender.TARGET_FILE)
        assertEquals(entry + "\n", InboxAppender.append("", entry))
    }

    @Test
    fun `appends after exactly one blank line and keeps earlier content`() {
        val existing = "* TODO 旧任务\n** TODO 旧子任务\n"
        val result = InboxAppender.append(existing, entry)
        assertTrue(result.startsWith("* TODO 旧任务\n** TODO 旧子任务\n\n"))
        assertTrue(result.endsWith(entry + "\n"))
        assertEquals(2, result.split("\n\n").size)
    }

    @Test
    fun `normalizes CRLF input so the vault can restore its own convention`() {
        val existing = "* TODO 旧任务\r\n\r\n"
        val result = InboxAppender.append(existing, entry)
        assertTrue(!result.contains("\r"))
        assertEquals("* TODO 旧任务\n\n" + entry + "\n", result)
    }

    @Test
    fun `appends to a currently open file just as it does to inbox`() {
        // From a note/file screen the capture target is the open file, not
        // inbox.org. append() is target-agnostic: it preserves that file's
        // existing headings and adds the new subtree at the end.
        val currentFile = "* TODO 当前文件已有任务\n** TODO 子任务\n"
        val result = InboxAppender.append(currentFile, entry)
        assertTrue(result.startsWith(currentFile.trimEnd('\n') + "\n\n"))
        assertTrue(result.endsWith(entry + "\n"))
    }

    @Test
    fun `blank entries are rejected`() {
        try {
            InboxAppender.append("", "   \n\n")
            fail("expected AiException")
        } catch (error: AiException) {
            assertTrue(error.message!!.isNotBlank())
        }
    }

    // --- insert(): the widget's quick-add target can be a heading in a file ---

    private val targetFile = "* Inbox\n** TODO 旧任务\n* Archive\n** TODO 旧档案\n"

    @Test
    fun `inserts under the target heading instead of the end of the file`() {
        val lines = InboxAppender.insert(targetFile, entry, listOf("Inbox"), OrgKeywords.DEFAULT).lines()
        val inserted = lines.indexOfFirst { it.startsWith("** TODO 搭建CI流程") }
        assertTrue("block should be under the heading", inserted > 0)
        assertTrue("block should stay inside the Inbox subtree", inserted < lines.indexOf("* Archive"))
        // Demoted one level: nothing may escape to a top-level task.
        assertTrue(lines.none { it.startsWith("* TODO") })
        assertEquals("*** TODO 需求澄清与范围", lines[inserted + 1])
        assertEquals("**** 与干系人确认目标", lines[inserted + 2])
    }

    @Test
    fun `several generated trees stay siblings under the heading`() {
        val twoTasks = "* TODO 一\n\n* TODO 二\n"
        val lines = InboxAppender.insert(targetFile, twoTasks, listOf("Inbox"), OrgKeywords.DEFAULT).lines()
        val first = lines.indexOf("** TODO 一")
        assertTrue(first > 0)
        assertEquals("", lines[first + 1])
        assertEquals("** TODO 二", lines[first + 2])
        assertTrue(lines.none { it.startsWith("* TODO") })
    }

    @Test
    fun `a heading that no longer exists falls back to the end of the file`() {
        // Renamed or not synced yet: the capture must never be dropped.
        assertEquals(
            InboxAppender.append(targetFile, entry),
            InboxAppender.insert(targetFile, entry, listOf("Gone"), OrgKeywords.DEFAULT),
        )
    }

    @Test
    fun `no heading target appends exactly like inbox capture`() {
        assertEquals(
            InboxAppender.append(targetFile, entry),
            InboxAppender.insert(targetFile, entry, emptyList(), OrgKeywords.DEFAULT),
        )
    }
}
