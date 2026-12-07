package com.rrajath.grove.ui.capture

import com.rrajath.grove.capture.ShareIntake
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.ui.vault.NoteRef
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * "Open in Editor" on the share sheet's confirmation opens the entry the
 * one-tap save wrote, found again in the file as it is now ([savedEntryNoteRef]),
 * not whatever heading now sits at the saved line.
 */
class SavedEntryRelocationTest {

    private val saved = ShareIntake.SavedEntry("bookmarks.org", 2, "[[https://example.com/a][A good read]]", null)

    @Test
    fun `a heading synced in above the saved entry doesn't change which entry opens`() {
        val now = OrgParser.parse(
            "#+TITLE: Bookmarks\n* Synced from the laptop\n* Older link\n* [[https://example.com/a][A good read]]\n",
        )

        assertEquals(NoteRef("bookmarks.org", 3, null), savedEntryNoteRef(now, saved))
    }

    @Test
    fun `an unchanged file opens the saved line`() {
        val now = OrgParser.parse("#+TITLE: Bookmarks\n* Older link\n* [[https://example.com/a][A good read]]\n")

        assertEquals(NoteRef("bookmarks.org", 2, null), savedEntryNoteRef(now, saved))
    }

    @Test
    fun `an entry with an ID is found by it even after its title changed`() {
        val withId = saved.copy(title = "Old title", id = "entry-id")
        val now = OrgParser.parse("* New heading\n* Renamed\n:PROPERTIES:\n:ID: entry-id\n:END:\n")

        assertEquals(NoteRef("bookmarks.org", 1, "entry-id"), savedEntryNoteRef(now, withId))
    }
}
