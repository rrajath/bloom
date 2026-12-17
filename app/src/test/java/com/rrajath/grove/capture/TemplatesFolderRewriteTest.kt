package com.rrajath.grove.capture

import androidx.datastore.preferences.core.stringPreferencesKey
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.SettingsSerialization
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The first-pick rewrite and the later-change reset of Roam node template folders
 * (tasks 7.3 and 9.6, design §5), keyed on the `folders_relative_to` marker and asserted
 * on what the templates DataStore holds: each test reads the stored list back through a
 * fresh [TemplatesRepository] over the same store, so nothing cached in memory counts.
 */
class TemplatesFolderRewriteTest {

    private val store = IsolatedPreferencesDataStore()

    @After
    fun tearDown() = store.close()

    private fun repo() = TemplatesRepository(store.store) { DefaultTemplates.all }

    private fun node(id: String, folder: String) = CaptureTemplate(
        id = id, name = id.replaceFirstChar { it.uppercase() }, targetFile = "", location = TargetLocation.BottomOfFile,
        template = "", kind = TemplateKind.ROAM_NODE, roamDirectory = folder, filenamePattern = "%(slug)",
        newFileTemplate = "#+title: %?",
    )

    private val org = CaptureTemplate(
        id = "todo", name = "TODO", targetFile = "work/tasks.org", location = TargetLocation.BottomOfFile, template = "* TODO %?",
    )
    private val daily = CaptureTemplate(
        id = "journal", name = "Journal", targetFile = "", location = TargetLocation.BottomOfFile, template = "",
        kind = TemplateKind.DAILY, roamDirectory = "work/daily", filenamePattern = "%<%Y-%m-%d>", newFileTemplate = "",
    )

    private val saved = listOf(
        org,
        node("refs", "org-roam/refs"),
        node("same", "org-roam"),
        node("root", ""),
        node("meeting", "work/meetings"),
        node("lookalike", "org-roam2/x"),
        daily,
    )

    private fun stored(): Map<String, String> = runBlocking {
        repo().templates.first().filter { it.kind == TemplateKind.ROAM_NODE }.associate { it.id to it.roamDirectory }
    }

    private fun storedAll(): List<CaptureTemplate> = runBlocking { repo().templates.first() }
    private fun marker(): String? = runBlocking { store.store.data.first()[stringPreferencesKey("folders_relative_to")] }
    private fun notice(): List<TemplateFolderReset> = runBlocking { repo().folderResetNotice.first() }

    @Test
    fun `the first pick makes folders inside it relative and resets the rest to its root`() = runBlocking {
        repo().save(saved)

        repo().relativizeFolders("org-roam")

        assertEquals(
            mapOf("refs" to "refs", "same" to "", "root" to "", "meeting" to "", "lookalike" to ""),
            stored(),
        )
        assertEquals("org-roam", marker())
        assertEquals(
            listOf(
                TemplateFolderReset("Meeting", "work/meetings", "org-roam"),
                TemplateFolderReset("Lookalike", "org-roam2/x", "org-roam"),
            ),
            notice(),
        )
    }

    @Test
    fun `only node template folders change`() = runBlocking {
        repo().save(saved)

        repo().relativizeFolders("org-roam")

        val after = storedAll()
        assertEquals(saved.map { it.id }, after.map { it.id })
        assertEquals(org, after.single { it.id == "todo" })
        assertEquals(daily, after.single { it.id == "journal" })
        for ((before, now) in saved.zip(after)) {
            assertEquals(before.copy(roamDirectory = ""), now.copy(roamDirectory = ""))
        }
    }

    @Test
    fun `whole vault keeps every folder and lists nothing`() = runBlocking {
        repo().save(saved)

        repo().relativizeFolders("")

        assertEquals(saved, storedAll())
        assertEquals("", marker())
        assertEquals(emptyList<TemplateFolderReset>(), notice())
    }

    @Test
    fun `the first pick runs once, so a repeat changes nothing`() = runBlocking {
        repo().save(saved)
        repo().relativizeFolders("org-roam")
        val once = storedAll()

        repo().relativizeFolders("org-roam")

        assertEquals(once, storedAll())
        assertEquals("org-roam", marker())
        assertEquals(2, notice().size)
    }

    @Test
    fun `a confirmed later change resets every node folder to the new root, with no notice`() = runBlocking {
        repo().save(saved)
        repo().relativizeFolders("org-roam")
        repo().dismissFolderResetNotice()

        repo().relativizeFolders("notes")

        assertEquals(
            mapOf("refs" to "", "same" to "", "root" to "", "meeting" to "", "lookalike" to ""),
            stored(),
        )
        assertEquals("notes", marker())
        assertEquals(emptyList<TemplateFolderReset>(), notice())
        val after = storedAll()
        assertEquals("org templates are untouched", org, after.single { it.id == "todo" })
        assertEquals("Dailies templates are untouched", daily, after.single { it.id == "journal" })
    }

    @Test
    fun `a cancelled change leaves the folder setting, so the node folders stay`() = runBlocking {
        repo().save(saved)
        repo().relativizeFolders("org-roam")
        val before = storedAll()

        // Cancel stores nothing, so the folder setting re-emits the same folder (or nothing).
        repo().relativizeFolders("org-roam")

        assertEquals(before, storedAll())
        assertEquals("refs", stored()["refs"])
        assertEquals("org-roam", marker())
    }

    @Test
    fun `a crash after a later change was stored re-runs the reset once on a fresh repository`() = runBlocking {
        repo().save(saved)
        repo().relativizeFolders("org-roam")
        repo().dismissFolderResetNotice()
        // The new folder was written to settings, then the process died before the reset:
        // the marker still names the old folder.
        assertEquals("org-roam", marker())
        assertEquals("refs", stored()["refs"])

        // Next start: fresh repositories over the same store see the mismatch.
        repo().relativizeFolders("notes")
        val reset = storedAll()
        repo().relativizeFolders("notes")

        assertEquals("", stored()["refs"])
        assertEquals("notes", marker())
        assertEquals("the second emission changes nothing", reset, storedAll())
        assertEquals(emptyList<TemplateFolderReset>(), notice())
    }

    @Test
    fun `no folder picked leaves the vault paths and sets no marker`() = runBlocking {
        repo().save(saved)

        repo().relativizeFolders(null)

        assertEquals(saved, storedAll())
        assertNull(marker())
    }

    @Test
    fun `a crash after the folder was stored is repaired once by a fresh repository`() = runBlocking {
        // The folder setting was written, then the process died before the rewrite ran:
        // the templates store still has vault paths and no marker.
        repo().save(saved)
        assertNull(marker())

        // Next start: a new repository over the same store, the folder setting emits.
        repo().relativizeFolders("org-roam")
        // ... and emits again (settings re-read), on yet another repository.
        repo().relativizeFolders("org-roam")

        assertEquals("refs", stored()["refs"])
        assertEquals("", stored()["meeting"])
        assertEquals("one notice entry per reset template, not two", 2, notice().size)
    }

    @Test
    fun `an untouched default list keeps following the defaults`() = runBlocking {
        repo().relativizeFolders("org-roam")

        assertNull(store.store.data.first()[stringPreferencesKey("templates_json")])
        assertEquals("org-roam", marker())
    }

    @Test
    fun `dismissing the notice clears it and leaves the templates`() = runBlocking {
        repo().save(saved)
        repo().relativizeFolders("org-roam")
        val after = storedAll()

        repo().dismissFolderResetNotice()

        assertEquals(emptyList<TemplateFolderReset>(), notice())
        assertEquals(after, storedAll())
    }

    @Test
    fun `a backup carries the marker, so restoring it does not rewrite relative folders again`() = runBlocking {
        repo().save(saved)
        repo().relativizeFolders("org-roam")
        val text = SettingsSerialization.export(
            GroveSettings(orgRoamFolder = "org-roam"),
            captureTemplates = repo().templates.first(),
            captureTemplatesFoldersRelativeTo = repo().foldersRelativeTo(),
        )
        repo().dismissFolderResetNotice()

        // Another device: nothing picked yet, so no marker.
        val other = IsolatedPreferencesDataStore()
        try {
            val otherRepo = { TemplatesRepository(other.store) { DefaultTemplates.all } }
            val backup = SettingsSerialization.parse(text)
            otherRepo().restore(backup.captureTemplates!!, backup.captureTemplatesFoldersRelativeTo)
            otherRepo().relativizeFolders(backup.settings.orgRoamFolder)

            val restored = otherRepo().templates.first().filter { it.kind == TemplateKind.ROAM_NODE }
            assertEquals("refs", restored.single { it.id == "refs" }.roamDirectory)
            assertEquals(emptyList<TemplateFolderReset>(), otherRepo().folderResetNotice.first())
            assertEquals("org-roam", otherRepo().foldersRelativeTo())
        } finally {
            other.close()
        }
    }

    @Test
    fun `a backup with vault paths clears the marker, so the next pick rewrites them`() = runBlocking {
        repo().save(listOf(node("refs", "refs")))
        repo().relativizeFolders("org-roam")
        val oldBackup = SettingsSerialization.export(GroveSettings(), captureTemplates = saved)

        val backup = SettingsSerialization.parse(oldBackup)
        assertNull(backup.captureTemplatesFoldersRelativeTo)
        repo().restore(backup.captureTemplates!!, backup.captureTemplatesFoldersRelativeTo)
        repo().relativizeFolders("org-roam")

        assertEquals("refs", stored()["refs"])
        assertEquals("", stored()["meeting"])
    }
}
