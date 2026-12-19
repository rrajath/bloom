package com.rrajath.grove.ui.vault

import com.rrajath.grove.attach.AttachConfig
import com.rrajath.grove.data.NoteOutlineRow
import com.rrajath.grove.data.NotebookEntity
import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.linkednotes.LinkedNotesState
import com.rrajath.grove.linkednotes.LookupSection
import com.rrajath.grove.ui.editor.AutoLinkFileSuggestion
import com.rrajath.grove.ui.editor.AutoLinkHeadingSuggestion
import com.rrajath.grove.ui.editor.AutoLinkSuggestion
import com.rrajath.grove.ui.editor.buildAutoLinkIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** Sectioning, ordering and filtering of the Linked Notes Lookup sheet (`linked-notes-lookup` spec, design D4). */
class LinkedNotesLookupSectionsTest {

    private val collator = lookupCollator(Locale.ENGLISH)
    private val scope = LinkedNotesScope(LinkedNotesState.Active("roam"), AttachConfig.Default)

    private fun file(path: String, title: String, id: String) = AutoLinkFileSuggestion(path, title, id)
    private fun heading(path: String, line: Int, title: String, id: String) = AutoLinkHeadingSuggestion(path, line, title, id)

    private val bayes = file("roam/bayes.org", "Bayesian stats", "f-bayes")
    private val priors = heading("roam/bayes.org", 4, "Priors", "h-priors")
    private val daily = file("roam/daily/2026-12-18.org", "2026-12-18", "f-daily")
    private val index: List<AutoLinkSuggestion> = listOf(priors, daily, bayes)
    private val titles = mapOf("roam/bayes.org" to "Bayesian stats", "roam/daily/2026-12-18.org" to "2026-12-18")

    private fun content(
        index: List<AutoLinkSuggestion> = this.index,
        folder: String = "roam",
        dailies: String? = "roam/daily",
        recent: List<String> = emptyList(),
        query: String = "",
        collapsed: Set<LookupSection> = emptySet(),
    ) = sectionNodes(index, folder, dailies, titles, recent, query, collapsed, collator)

    private fun LookupContent.section(s: LookupSection) = sections.firstOrNull { it.section == s }
    private fun LookupContent.titles(s: LookupSection) = section(s)?.rows?.map { it.node.title }

    @Test
    fun `only nodes are listed - a heading without an id or a file outside the folder is not`() {
        val notebooks = listOf(
            NotebookEntity("roam/a.org", "r", 1, 0L, null, title = "A file", orgId = "f-a"),
            NotebookEntity("elsewhere/b.org", "r", 0, 0L, null, title = "Outside", orgId = "f-b"),
        )
        val headings = listOf(
            NoteOutlineRow("roam/a.org", 3, 1, "No id here"),
            NoteOutlineRow("roam/a.org", 7, 1, "Has id", orgId = "h-a"),
            NoteOutlineRow("roam/a.org", 9, 1, "Excluded", orgId = "h-x", roamExclude = true),
        )
        val c = sectionNodes(buildAutoLinkIndex(notebooks, headings, scope), "roam", null, emptyMap(), emptyList(), "", emptySet(), collator)
        assertEquals(listOf("A file", "Has id"), c.titles(LookupSection.FOLDER))
    }

    @Test
    fun `sections are Recent, the folder and Dailies, and a daily note is only under Dailies`() {
        val c = content(recent = listOf("f-bayes"))
        assertEquals(listOf(LookupSection.RECENT, LookupSection.FOLDER, LookupSection.DAILIES), c.sections.map { it.section })
        assertEquals(LookupSectionTitle.Folder("roam"), c.section(LookupSection.FOLDER)!!.title)
        assertEquals(LookupSectionTitle.Dailies("daily"), c.section(LookupSection.DAILIES)!!.title)
        assertEquals(listOf("2026-12-18"), c.titles(LookupSection.DAILIES))
        assertFalse("2026-12-18" in c.titles(LookupSection.FOLDER)!!)
    }

    @Test
    fun `Whole vault labels the folder section Linked notes`() {
        assertEquals(LookupSectionTitle.Folder(null), content(folder = "", dailies = null).section(LookupSection.FOLDER)!!.title)
    }

    @Test
    fun `no Dailies section when the location is not set or is the folder itself`() {
        for (dailies in listOf(null, "roam")) {
            val c = content(dailies = dailies)
            assertEquals(null, c.section(LookupSection.DAILIES))
            assertEquals(3, c.section(LookupSection.FOLDER)!!.rows.size)
        }
    }

    @Test
    fun `no Recent section before any pick`() {
        assertEquals(null, content().section(LookupSection.RECENT))
    }

    @Test
    fun `Recent resolves by id, shows current titles and drops stale ids`() {
        val renamed = listOf(file("roam/moved/bayes.org", "Bayes renamed", "f-bayes"), priors)
        val c = content(index = renamed, recent = listOf("gone", "f-bayes", "h-priors", "f-bayes"))
        assertEquals(listOf("Bayes renamed", "Priors"), c.titles(LookupSection.RECENT))
        assertEquals("roam/moved/bayes.org", c.section(LookupSection.RECENT)!!.rows.first().node.fileName)
    }

    @Test
    fun `order ignores case, sorts files and headings together and breaks ties by path`() {
        val nodes = listOf(
            file("roam/z.org", "beta", "1"),
            heading("roam/a.org", 2, "Gamma", "2"),
            file("roam/b.org", "Alpha", "3"),
            file("roam/a.org", "alpha", "4"),
        )
        val rows = content(index = nodes, dailies = null).section(LookupSection.FOLDER)!!.rows
        assertEquals(listOf("alpha", "Alpha", "beta", "Gamma"), rows.map { it.node.title })
        assertEquals(listOf("roam/a.org", "roam/b.org"), rows.take(2).map { it.node.fileName })
    }

    @Test
    fun `heading rows carry their file's title`() {
        val row = content().section(LookupSection.FOLDER)!!.rows.single { it.isHeading }
        assertEquals("Bayesian stats", row.fileTitle)
    }

    @Test
    fun `a query expands a collapsed section and clearing it collapses again`() {
        val collapsed = setOf(LookupSection.DAILIES)
        assertFalse(content(collapsed = collapsed).section(LookupSection.DAILIES)!!.expanded)
        val typed = content(collapsed = collapsed, query = "12-18")
        assertEquals(listOf(LookupSection.DAILIES), typed.sections.map { it.section })
        assertTrue(typed.section(LookupSection.DAILIES)!!.expanded)
        assertFalse(content(collapsed = collapsed, query = "").section(LookupSection.DAILIES)!!.expanded)
    }

    @Test
    fun `a query filters every section, Recent included, ignoring case`() {
        val c = content(recent = listOf("h-priors", "f-bayes"), query = "PRI")
        assertEquals(listOf("Priors"), c.titles(LookupSection.RECENT))
        assertEquals(listOf("Priors"), c.titles(LookupSection.FOLDER))
        assertEquals(null, c.section(LookupSection.DAILIES))
    }

    @Test
    fun `no match is the empty state`() {
        assertTrue(content(query = "zzz").isEmpty)
    }

    @Test
    fun `invariant - every node appears exactly once across the folder and Dailies sections`() {
        val random = java.util.Random(3)
        val dirs = listOf("roam", "roam/daily", "roam/daily/old", "roam/dailyish", "roam/x")
        repeat(30) { round ->
            val nodes = (0 until 40).map { i ->
                val dir = dirs[random.nextInt(dirs.size)]
                if (random.nextBoolean()) file("$dir/f$i.org", "t${random.nextInt(9)}", "id$round-$i")
                else heading("$dir/f$i.org", i, "t${random.nextInt(9)}", "id$round-$i")
            }
            for (dailies in listOf(null, "roam", "roam/daily")) {
                val c = content(index = nodes, dailies = dailies)
                val listed = listOfNotNull(c.section(LookupSection.FOLDER), c.section(LookupSection.DAILIES))
                    .flatMap { it.rows }.map { it.node.key }
                assertEquals("dailies=$dailies", nodes.map { it.key }.sorted(), listed.sorted())
                if (dailies == "roam/daily") {
                    // A sibling folder that merely shares the prefix is not Dailies.
                    assertTrue(c.section(LookupSection.DAILIES)!!.rows.all { it.node.fileName.startsWith("roam/daily/") })
                }
            }
        }
    }
}
