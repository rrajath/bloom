package com.rrajath.grove.org

import com.rrajath.grove.attach.AttachFileContext
import com.rrajath.grove.attach.AttachOwner
import com.rrajath.grove.attach.BufferInFile
import com.rrajath.grove.attach.ownerOf
import com.rrajath.grove.attach.relocateOwner
import com.rrajath.grove.attach.renameAttachmentLinks
import com.rrajath.grove.capture.CaptureInserter
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.clock.ClockId
import com.rrajath.grove.clock.RunningClock
import com.rrajath.grove.data.ReminderEntity
import com.rrajath.grove.reminders.ReminderClockIn
import com.rrajath.grove.reminders.reminderClockIn
import com.rrajath.grove.ui.editor.LinkHeadingHit
import com.rrajath.grove.ui.vault.RefileUiState
import com.rrajath.grove.ui.vault.findHeadlineByTitle
import com.rrajath.grove.ui.vault.relocateHeadline
import com.rrajath.grove.ui.vault.withSearchHit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.time.LocalDateTime

/** A recount between reading a title and using it must not lose the heading. */
class CookieIdentityTest {

    private fun doc(text: String) = OrgParser.parse(text)

    private val before = doc("* Work [0/2]\n** TODO Ship [%]\n** TODO Test\n")
    private val after = doc("* Work [1/2]\n** DONE Ship [50%]\n** TODO Test\n")

    @Test
    fun `strip removes cookies and the space around them`() {
        assertEquals("Work", StatisticsCookies.strip("Work [1/2]"))
        assertEquals("Work", StatisticsCookies.strip("[%] Work [/]"))
        assertEquals("Buy milk", StatisticsCookies.strip("Buy [33%] milk"))
        assertEquals("Index a[1]", StatisticsCookies.strip("Index a[1]"))
        assertEquals("Type =[/]= here", StatisticsCookies.strip("Type =[/]= here"))
        assertEquals("[[id:x][1/2]]", StatisticsCookies.strip("[[id:x][1/2]]"))
        assertEquals("Work/Ship", StatisticsCookies.stripPath("Work [1/2]/Ship [%]"))
    }

    @Test
    fun `sameTitleAs agrees with sameTitle on every pair`() {
        val titles = listOf(
            "Work", "Work [1/2]", "[%] Work [/]", "Work  [50%]", "Buy [33%] milk", "Buy milk",
            "Index a[1]", "Type =[/]= here", "Type here", "[[id:x][1/2]]", "[[id:x][Link]] [0/1]",
            "[[id:x][Link]]", "- [ ] box", "", "[/]", "=a= [1/3] ~b~",
        )
        for (wanted in titles) {
            val matches = sameTitleAs(wanted)
            for (title in titles) {
                assertEquals("'$title' vs '$wanted'", sameTitle(title, wanted), matches(title))
            }
        }
    }

    @Test
    fun `a row built before a recount still finds its heading`() {
        assertEquals(0, after.relocateHeadline(5, "Work [0/2]")?.lineIndex)
        assertEquals(1, after.relocateHeadline(1, "Ship [%]")?.lineIndex)
    }

    @Test
    fun `line diff follows headings whose cookies changed`() {
        assertEquals(1, LineDiff(before, after).heading(1))
        val shifted = doc("# note\n* Work [1/2]\n** DONE Ship [50%]\n** TODO Test\n")
        assertEquals(2, headingRemap(before, shifted)(1))
    }

    @Test
    fun `a link naming the heading without its current cookie resolves`() {
        assertEquals(0, after.findByTitle("Work")?.lineIndex)
        assertEquals(0, findHeadlineByTitle(after, "Work [0/2]")?.lineIndex)
        assertEquals(0, findHeadlineByTitle(after, "work")?.lineIndex)
    }

    @Test
    fun `capture targets match without the cookie`() {
        assertNotNull(CaptureInserter.findTarget(after, TargetLocation.UnderHeading(path = listOf("Work", "Ship"))))
        assertNotNull(CaptureInserter.findTarget(after, TargetLocation.UnderHeading(title = "Work [9/9]")))
        assertNotNull(CaptureInserter.insertUnderPath(after.text, listOf("Work [0/2]"), "* New"))
    }

    @Test
    fun `an archive path reuses the heading instead of duplicating it`() {
        val (result, parent) = ArchiveLocation.findOrCreateHeadingPath(after, listOf("Work", "Ship"))
        assertEquals(after.text, result.text)
        assertEquals(1, parent?.lineIndex)
    }

    @Test
    fun `an attachment owner is re-found after its cookie changes`() {
        val owner = before.ownerOf(before.headlines[1])
        val moved = relocateOwner(after, owner) as AttachOwner.Heading
        assertEquals(1, moved.lineIndex)

        val linked = doc(after.text.replace("** DONE Ship [50%]", "** DONE Ship [50%]\n[[attachment:a.png]]"))
        val renamed = renameAttachmentLinks(linked, listOf(owner to mapOf("a.png" to "b.png")))
        assertEquals(linked.text.replace("a.png", "b.png"), renamed)
    }

    @Test
    fun `an editor buffer with a newer cookie resolves against the whole file`() {
        val file = "* Top\n:PROPERTIES:\n:DIR: files\n:END:\n** Work [0/1]\n"
        val placed = BufferInFile.of("** Work [1/1]\n", AttachFileContext(file, 4..4, placed = true))
        assertEquals("files", (placed.ownerAtLine(0) as AttachOwner.Heading).dirProperty)
    }

    @Test
    fun `a stale refile search hit still picks its heading`() {
        val hit = LinkHeadingHit("a.org", 0, "Work [0/2]", "a")
        assertNotNull(RefileUiState(sourceLine = 0).withSearchHit(hit, after, emptyList()))
    }

    @Test
    fun `the running clock is recognised on a reminder with an older cookie`() {
        val reminder = ReminderEntity(
            key = "k", fileName = "a.org", headingPath = "Work", headingTitle = "Work [0/2]", headingLevel = 1,
            planningType = "SCHEDULED", triggerAtMillis = 0, notificationId = 1, isTask = true,
        )
        val running = RunningClock(ClockId("a.org", LocalDateTime.parse("2026-12-29T10:00")), 0, "Work [1/2]", "TODO")
        assertEquals(ReminderClockIn.HIDDEN, reminderClockIn(reminder, listOf(running)))
    }
}
