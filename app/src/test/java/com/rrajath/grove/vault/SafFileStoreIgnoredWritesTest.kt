package com.rrajath.grove.vault

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.CaptureWriter
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.settings.GroveSettings
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Ignore rules decide only what [SafFileStore.list] shows. A capture into an ignored
 * file, or a new file inside an ignored folder, must land in the real file or folder:
 * not throw "File not found in vault", not wipe the file, and not leave an
 * `inbox (1).org` / `daily (1)` copy behind. Run on both provider shapes: path
 * document ids (local storage, what Syncthing uses) and opaque ids.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SafFileStoreIgnoredWritesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val context get() = ApplicationProvider.getApplicationContext<Application>()

    private fun store(rules: String, authority: String): SafFileStore {
        FakeDocumentsProvider.install(tmp.root, authority)
        return SafFileStore(context, FakeDocumentsProvider.treeUri(authority), IgnorePatterns(rules))
    }

    private val template = CaptureTemplate(
        id = "inbox", name = "Inbox", targetFile = "inbox.org",
        location = TargetLocation.BottomOfFile, template = "* %?",
    )

    private val today = LocalDate.of(2026, 12, 19)

    /** Every file and folder under the vault root, relative, sorted. */
    private fun onDisk(): List<String> =
        tmp.root.walkTopDown().filter { it != tmp.root }.map { it.relativeTo(tmp.root).invariantSeparatorsPath }
            .sorted().toList()

    private fun captureIntoIgnoredFile(authority: String) = runTest {
        File(tmp.root, "inbox.org").writeText("* Existing\n")
        File(tmp.root, "notes.org").writeText("* Notes\n")
        val saf = store("inbox.org", authority)
        saf.list() // a sync already ran: the store's caches are authoritative
        val vault = Vault(saf)

        CaptureWriter.upsert(vault, template, "* Captured", today, bodyOnly = false, previous = null, Dispatchers.Unconfined)

        assertEquals("* Existing\n* Captured\n", File(tmp.root, "inbox.org").readText())
        assertEquals(listOf("inbox.org", "notes.org"), onDisk())
        assertEquals(listOf("notes.org"), saf.list().map { it.name })
    }

    @Test
    fun `capture into an ignored existing file writes it in place, path ids`() =
        captureIntoIgnoredFile(FakeDocumentsProvider.AUTHORITY)

    @Test
    fun `capture into an ignored existing file writes it in place, opaque ids`() =
        captureIntoIgnoredFile(FakeDocumentsProvider.OPAQUE_AUTHORITY)

    private fun newFileInIgnoredFolder(authority: String) = runTest {
        File(tmp.root, "daily").mkdirs()
        File(tmp.root, "daily/2026-12-18.org").writeText("* Yesterday\n")
        File(tmp.root, "notes.org").writeText("* Notes\n")
        val saf = store("daily", authority)
        saf.list()
        val vault = Vault(saf)

        val created = vault.withWriteLock {
            vault.save("daily/2026-12-19.org", "* Today\n")
        }

        assertEquals(null, created) // no parse passed, so no entry back; the bytes are what count
        assertEquals("* Today\n", File(tmp.root, "daily/2026-12-19.org").readText())
        assertEquals(
            listOf("daily", "daily/2026-12-18.org", "daily/2026-12-19.org", "notes.org"),
            onDisk(),
        )
        assertEquals(listOf("notes.org"), saf.list().map { it.name })
    }

    @Test
    fun `new file inside an ignored folder lands in that folder, path ids`() =
        newFileInIgnoredFolder(FakeDocumentsProvider.AUTHORITY)

    @Test
    fun `new file inside an ignored folder lands in that folder, opaque ids`() =
        newFileInIgnoredFolder(FakeDocumentsProvider.OPAQUE_AUTHORITY)

    @Test
    fun `new file in a missing folder under an ignored folder creates both once`() = runTest {
        File(tmp.root, "archive").mkdirs()
        val saf = store("archive", FakeDocumentsProvider.OPAQUE_AUTHORITY)
        saf.list()

        assertTrue(saf.create("archive/2026/log.org"))
        saf.write("archive/2026/log.org", "* Log\n")

        assertEquals("* Log\n", File(tmp.root, "archive/2026/log.org").readText())
        assertEquals(listOf("archive", "archive/2026", "archive/2026/log.org"), onDisk())
        assertTrue(saf.list().isEmpty())
    }

    @Test
    fun `auto-archive into an ignored archive file keeps what it already held`() = runTest {
        File(tmp.root, "todo.org").writeText("* TODO Task\n")
        File(tmp.root, "archive.org").writeText("* Done\n** DONE Older task\n")
        val saf = store("archive.org", FakeDocumentsProvider.OPAQUE_AUTHORITY)
        saf.list()
        val vault = Vault(saf)
        val doc = vault.open("todo.org")!!
        val settings = GroveSettings(autoArchiveDoneItems = true, autoArchiveFile = "archive.org", autoArchiveHeadingPath = "Done")

        // What the Agenda/Search/Editor ViewModels do with an Archived result.
        val result = vault.withWriteLock {
            AutoArchive.apply(vault, settings, doc, "todo.org", doc.headlines.first(), "DONE", LocalDateTime.of(2026, 12, 19, 9, 0))
                .also { r ->
                    r as StateChangeResult.Archived
                    vault.save(r.sourceFile, r.sourceText)
                    vault.save(r.destFile, r.destText)
                }
        }

        assertTrue(result is StateChangeResult.Archived)
        assertEquals("archive.org", (result as StateChangeResult.Archived).destFile)
        val archived = File(tmp.root, "archive.org").readText()
        assertTrue(archived, archived.startsWith("* Done\n** DONE Older task\n"))
        assertTrue(archived, archived.contains("** DONE Task"))
        assertEquals("", File(tmp.root, "todo.org").readText().trim())
        assertEquals(listOf("archive.org", "todo.org"), onDisk())
        assertEquals(listOf("todo.org"), saf.list().map { it.name })
    }

    @Test
    fun `stat, read and exists see an ignored file before any listing`() = runTest {
        File(tmp.root, "inbox.org").writeText("* Existing\n")
        val saf = store("inbox.org", FakeDocumentsProvider.OPAQUE_AUTHORITY)

        assertTrue(saf.exists("inbox.org"))
        assertEquals("* Existing\n", saf.read("inbox.org"))
        assertEquals(11L, saf.stat("inbox.org")?.size)
        assertFalse(saf.create("inbox.org"))
        assertEquals(listOf("inbox.org"), onDisk())
    }

    @Test
    fun `an ignored file deleted elsewhere reads as missing, not stale`() = runTest {
        File(tmp.root, "inbox.org").writeText("* Existing\n")
        val saf = store("inbox.org", FakeDocumentsProvider.OPAQUE_AUTHORITY)
        saf.list()
        assertTrue(saf.exists("inbox.org"))
        File(tmp.root, "inbox.org").delete()

        assertEquals(null, saf.stat("inbox.org"))
        assertFalse(saf.exists("inbox.org"))
    }
}
