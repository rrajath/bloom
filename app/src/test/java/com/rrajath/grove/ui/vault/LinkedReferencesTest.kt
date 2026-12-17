package com.rrajath.grove.ui.vault

import com.rrajath.grove.attach.AttachConfig
import com.rrajath.grove.data.BacklinkRow
import com.rrajath.grove.data.NoteOutlineRow
import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.settings.LinkedNotesSystem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkedReferencesTest {

    private fun note(
        fileName: String,
        lineIndex: Int,
        title: String,
        body: String,
        orgId: String? = null,
        customId: String? = null,
        roamExclude: Boolean = false,
    ) = BacklinkRow(
        fileName = fileName,
        lineIndex = lineIndex,
        title = title,
        body = body,
        orgId = orgId,
        customId = customId,
        roamExclude = roamExclude,
    )

    // --- split by the linked notes folder (design §3) ---------------

    private fun scope(folder: String?, system: LinkedNotesSystem = LinkedNotesSystem.ORG_ROAM) =
        LinkedNotesScope.of(system, folder, folderExists = { true }, attach = AttachConfig.Default)

    /** Files that link to `idea` and files that mention "Idea", one per vault location worth telling apart. */
    private val sourceFiles = listOf(
        "org-roam/a.org", // in the folder
        "org-roam/sub/b.org", // in a subfolder
        "inbox.org", // vault root, outside
        "org-roam2/c.org", // a sibling folder whose name starts with the folder's
        "org-roam/a.sync-conflict-20261201-120000-ABC.org", // Syncthing conflict copy
        ".stversions/org-roam/a.org", // Syncthing history
        "org-roam/data/ab/cdef/notes.org", // attachment folder
    )

    private fun referencesFromEverywhere(): LinkedReferencesResult {
        val links = sourceFiles.mapIndexed { i, f -> note(f, i + 1, "Linker $i", "See [[id:idea][Idea]].") }
        val mentions = sourceFiles.mapIndexed { i, f -> note(f, 100 + i, "Mention $i", "Talked about Idea today.") }
        return computeLinkedReferences(
            targetId = "idea",
            title = "Idea",
            selfKey = "org-roam/idea.org" to -1,
            linkCandidates = links,
            mentionCandidates = mentions,
            crumbs = emptyMap(),
        )
    }

    @Test
    fun `links split into in-folder groups and an outside group, mentions keep only the folder`() {
        val result = scopeLinkedReferences(referencesFromEverywhere(), scope("org-roam"))

        assertEquals(listOf("org-roam/a.org", "org-roam/sub/b.org"), result.linkedByFile.map { it.fileName })
        assertEquals(listOf("inbox.org", "org-roam2/c.org"), result.outsideLinked.map { it.fileName })
        assertEquals("org-roam", result.folder)
        assertEquals("outside links count in the Linked pill", 4, result.linkedCount)
        assertEquals(listOf("org-roam/a.org", "org-roam/sub/b.org"), result.unlinked.map { it.fileName })
    }

    @Test
    fun `whole vault never yields an outside group`() {
        val result = scopeLinkedReferences(referencesFromEverywhere(), scope(""))

        assertTrue(result.outsideLinked.isEmpty())
        assertEquals(
            listOf("inbox.org", "org-roam/a.org", "org-roam/sub/b.org", "org-roam2/c.org"),
            result.linkedByFile.map { it.fileName },
        )
        assertEquals(4, result.linkedCount)
        assertEquals(4, result.unlinkedCount)
    }

    @Test
    fun `every linked hit lands in exactly one place, and only excluded files are dropped`() {
        val all = referencesFromEverywhere()
        for (folder in listOf("org-roam", "org-roam/sub", "")) {
            val s = scope(folder)
            val result = scopeLinkedReferences(all, s)
            val kept = result.linkedByFile.map { it.fileName } + result.outsideLinked.map { it.fileName }
            assertEquals("no file in both groups ($folder)", kept.size, kept.toSet().size)
            val dropped = all.linkedByFile.map { it.fileName } - kept.toSet()
            assertEquals(
                "dropped only conflict copies, .stversions and attachments ($folder)",
                setOf(
                    "org-roam/a.sync-conflict-20261201-120000-ABC.org",
                    ".stversions/org-roam/a.org",
                    "org-roam/data/ab/cdef/notes.org",
                ),
                dropped.toSet(),
            )
            assertTrue("in-folder group holds only in-scope files ($folder)", result.linkedByFile.all { s.inScope(it.fileName) })
        }
    }

    @Test
    fun `an inactive scope yields nothing`() {
        val all = referencesFromEverywhere()
        assertEquals(LinkedReferencesResult.EMPTY, scopeLinkedReferences(all, scope(null)))
        assertEquals(LinkedReferencesResult.EMPTY, scopeLinkedReferences(all, scope("org-roam", LinkedNotesSystem.OFF)))
    }

    @Test
    fun `a ROAM_EXCLUDE heading is neither a backlink nor a mention source`() {
        val result = computeLinkedReferences(
            targetId = "idea",
            title = "Idea",
            selfKey = "org-roam/idea.org" to -1,
            linkCandidates = listOf(note("org-roam/journal.org", 3, "Private", "See [[id:idea][Idea]].", roamExclude = true)),
            mentionCandidates = listOf(note("org-roam/journal.org", 9, "Private too", "Idea again.", roamExclude = true)),
            crumbs = emptyMap(),
        )
        assertEquals(LinkedReferencesResult.EMPTY, result)
    }

    @Test
    fun `a linked id reference is grouped by file and excludes the note's own body`() {
        val target = note("kyoto.org", 0, "Kyoto — Day 2", "Temple loop.", orgId = "ABC123")
        val referrer = note(
            "journal.org", 3, "Jun 11",
            "Dinner follows the plan in [[id:ABC123][Kyoto — Day 2]].",
        )
        val result = computeLinkedReferences(
            targetId = "ABC123",
            title = target.title,
            selfKey = target.fileName to target.lineIndex,
            linkCandidates = listOf(target, referrer),
            mentionCandidates = emptyList(),
            crumbs = emptyMap(),
        )
        assertEquals(1, result.linkedCount)
        assertEquals("journal.org", result.linkedByFile.single().fileName)
        assertEquals("id:ABC123", result.linkedByFile.single().hits.single().matchedTarget)
    }

    @Test
    fun `a coincidental id substring that isn't inside link brackets doesn't count`() {
        val referrer = note("journal.org", 3, "Note", "See id:ABC123 in the properties drawer, no brackets.")
        val result = computeLinkedReferences(
            targetId = "ABC123",
            title = "Kyoto",
            selfKey = "kyoto.org" to 0,
            linkCandidates = listOf(referrer),
            mentionCandidates = emptyList(),
            crumbs = emptyMap(),
        )
        assertTrue(result.linkedByFile.isEmpty())
    }

    @Test
    fun `an unlinked mention is excluded once the same note already counted as linked`() {
        val referrer = note(
            "journal.org", 3, "Note",
            "Mentions [[id:ABC123][Kyoto]] and later just says Kyoto again in passing.",
        )
        val result = computeLinkedReferences(
            targetId = "ABC123",
            title = "Kyoto",
            selfKey = "kyoto.org" to 0,
            linkCandidates = listOf(referrer),
            mentionCandidates = listOf(referrer),
            crumbs = emptyMap(),
        )
        assertEquals(1, result.linkedCount)
        assertEquals(0, result.unlinkedCount)
    }

    @Test
    fun `a mention holding a coincidental id stays unlinked, in lookup order`() {
        val first = note("a.org", 0, "First", "Kyoto again.")
        val coincidental = note("b.org", 0, "Second", "Kyoto, see id:ABC123 in the drawer, no brackets.")
        val linking = note("c.org", 0, "Third", "[[id:ABC123][Kyoto]] trip.")
        val last = note("d.org", 0, "Fourth", "Kyoto at last.")
        val mentions = listOf(first, coincidental, linking, last)
        val result = computeLinkedReferences(
            targetId = "ABC123",
            title = "Kyoto",
            selfKey = "kyoto.org" to 0,
            linkCandidates = listOf(coincidental, linking),
            mentionCandidates = mentions,
            crumbs = emptyMap(),
        )
        assertEquals(listOf("c.org"), result.linkedByFile.map { it.fileName })
        assertEquals(listOf("a.org", "b.org", "d.org"), result.unlinked.map { it.fileName })
    }

    @Test
    fun `a plain-text title mention with no link is reported as unlinked`() {
        val referrer = note("journal.org", 3, "Note", "honestly kyoto day 2 was the best of the trip")
        val result = computeLinkedReferences(
            targetId = null,
            title = "kyoto day 2",
            selfKey = "kyoto.org" to 0,
            linkCandidates = emptyList(),
            mentionCandidates = listOf(referrer),
            crumbs = emptyMap(),
        )
        assertEquals(0, result.linkedCount)
        assertEquals(1, result.unlinkedCount)
        assertEquals(9 until 20, result.unlinked.single().plainTextRange)
    }

    @Test
    fun `a link in a heading title counts as linked, shown from the title`() {
        val referrer = note("research.org", 4, "Research boundary [[id:ABC123][Kyoto]]", "Nothing about it here.")
        val result = computeLinkedReferences(
            targetId = "ABC123",
            title = "Kyoto",
            selfKey = "kyoto.org" to 0,
            linkCandidates = listOf(referrer),
            mentionCandidates = listOf(referrer),
            crumbs = emptyMap(),
        )
        val hit = result.linkedByFile.single().hits.single()
        assertTrue(hit.inTitle)
        assertEquals(referrer.title, hit.snippet)
        assertEquals("id:ABC123", hit.matchedTarget)
        // Already linked, so not also an unlinked mention.
        assertEquals(0, result.unlinkedCount)
    }

    @Test
    fun `a link in both title and body is shown from the body`() {
        val referrer = note("research.org", 4, "About [[id:ABC123][Kyoto]]", "More on [[id:ABC123][Kyoto]].")
        val result = computeLinkedReferences(
            targetId = "ABC123",
            title = "Kyoto",
            selfKey = "kyoto.org" to 0,
            linkCandidates = listOf(referrer),
            mentionCandidates = emptyList(),
            crumbs = emptyMap(),
        )
        val hit = result.linkedByFile.single().hits.single()
        assertEquals(false, hit.inTitle)
        assertEquals(referrer.body, hit.snippet)
    }

    @Test
    fun `a plain mention in a heading title is unlinked, ranged within the title text`() {
        val referrer = note("trip.org", 2, "Notes on *Kyoto* temples", "")
        val result = computeLinkedReferences(
            targetId = "ABC123",
            title = "kyoto",
            selfKey = "kyoto.org" to 0,
            linkCandidates = emptyList(),
            mentionCandidates = listOf(referrer),
            crumbs = emptyMap(),
        )
        val hit = result.unlinked.single()
        assertTrue(hit.inTitle)
        // Within orgInlinePlainText(title) = "Notes on Kyoto temples".
        assertEquals(9 until 14, hit.plainTextRange)
    }

    @Test
    fun `a crumb shows a linked heading title as its text`() {
        val crumbs = buildOwnPathCrumbs(
            listOf(
                NoteOutlineRow("trip.org", 0, level = 1, title = "Japan", orgId = null),
                NoteOutlineRow("trip.org", 1, level = 2, title = "See [[id:ABC123][Kyoto]]", orgId = null),
            ),
        )
        assertEquals("Japan › See Kyoto", crumbs["trip.org" to 1])
    }

    @Test
    fun `own path crumb includes ancestors down to and including the row itself`() {
        val headings = listOf(
            NoteOutlineRow("trip.org", 0, level = 1, title = "Japan", orgId = null),
            NoteOutlineRow("trip.org", 1, level = 2, title = "Kyoto", orgId = null),
            NoteOutlineRow("trip.org", 2, level = 3, title = "Day 2", orgId = null),
            NoteOutlineRow("trip.org", 3, level = 2, title = "Osaka", orgId = null),
        )
        val crumbs = buildOwnPathCrumbs(headings)
        assertEquals("Japan › Kyoto › Day 2", crumbs["trip.org" to 2])
        assertEquals("Japan › Osaka", crumbs["trip.org" to 3])
    }

    @Test
    fun `crumbs built from only the hit files fill every hit`() {
        val linkedRow = note("journal.org", 1, "Jun 11", "See [[id:ABC123][Kyoto]].")
        val mentionRow = note("notes.org", 0, "Misc", "Kyoto was lovely.")
        val bare = computeLinkedReferences(
            targetId = "ABC123",
            title = "Kyoto",
            selfKey = "kyoto.org" to 0,
            linkCandidates = listOf(linkedRow),
            mentionCandidates = listOf(linkedRow, mentionRow),
            crumbs = emptyMap(),
        )
        assertEquals(listOf("journal.org", "notes.org"), hitFiles(bare))

        val outlines = listOf(
            NoteOutlineRow("journal.org", 0, level = 1, title = "June", orgId = null),
            NoteOutlineRow("journal.org", 1, level = 2, title = "Jun 11", orgId = null),
            NoteOutlineRow("notes.org", 0, level = 1, title = "Misc", orgId = null),
        )
        val result = withCrumbs(bare, buildOwnPathCrumbs(outlines))

        assertEquals("June › Jun 11", result.linkedByFile.single().hits.single().crumb)
        assertEquals("Misc", result.unlinked.single().crumb)
    }

    @Test
    fun `escapeLikeNeedle escapes percent underscore and backslash`() {
        assertEquals("50\\% off", escapeLikeNeedle("50% off"))
        assertEquals("a\\_b", escapeLikeNeedle("a_b"))
        assertEquals("a\\\\b", escapeLikeNeedle("a\\b"))
    }
}
