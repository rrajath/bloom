package com.rrajath.grove.testing.lifecycle

import android.app.Application
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.data.RoomNoteIndex
import com.rrajath.grove.sync.SyncEngine
import com.rrajath.grove.vault.JvmFileStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * M5: the first launch after an index schema bump. Room finds an older
 * `grove-index.db`, drops everything (`fallbackToDestructiveMigration`), and the
 * app re-indexes the whole vault from the files. On a 2,000-file vault (the
 * `scripts/gen-roam-perf-vault.py --scale 2k` size, generated here) the index
 * must converge: every file, every heading, and the open clocks.
 *
 * Slow (a full parse of 2k files), so opt-in: `-Pgrove.slowTests=true`, which
 * `scripts/release.sh` passes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SchemaBumpReindexTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private var db: GroveDatabase? = null

    private val fileCount = 2_000
    private val headingsPerFile = 6
    /** Files holding an open clock (one each). */
    private val clockedFiles = setOf(17, 1_234)

    @Before
    fun slowTestsOnly() {
        assumeTrue("opt-in: -Pgrove.slowTests=true", System.getProperty("grove.slowTests") == "true")
    }

    @After
    fun tearDown() {
        db?.close()
    }

    /** A roam-style vault: files spread over 20 folders, each with an `:ID:` and a few headings. */
    private fun generateVault(root: File) {
        for (i in 0 until fileCount) {
            val dir = File(root, "notes/area-${i % 20}").apply { mkdirs() }
            val text = buildString {
                append(":PROPERTIES:\n:ID: perf-$i\n:END:\n#+title: Note $i\n\n")
                for (h in 0 until headingsPerFile) {
                    append("* ${if (h % 2 == 0) "TODO" else "DONE"} Heading $h of note $i :area${i % 20}:\n")
                    if (h == 0 && i in clockedFiles) append(":LOGBOOK:\nCLOCK: [2026-11-30 Mon 09:00]\n:END:\n")
                    append("Body of heading $h, linking [[id:perf-${(i + 1) % fileCount}][the next note]].\n")
                }
            }
            File(dir, "note-$i.org").writeText(text)
        }
    }

    /** An index left by an older app version: same file name, older schema version. */
    private fun writeOlderIndex() {
        val path = context.getDatabasePath("grove-index.db").apply { parentFile?.mkdirs() }
        BundledSQLiteDriver().open(path.absolutePath).apply {
            execSQL("CREATE TABLE notes (key TEXT PRIMARY KEY, title TEXT)")
            execSQL("INSERT INTO notes VALUES ('stale', 'from the old schema')")
            execSQL("PRAGMA user_version = 1")
            close()
        }
    }

    @Test
    fun `a 2k vault re-indexes fully after a schema bump wipes the index`() = runBlocking {
        val vaultDir = tmp.newFolder("vault")
        generateVault(vaultDir)
        writeOlderIndex()

        val database = GroveDatabase.build(context).also { db = it }
        val started = System.nanoTime()
        val result = SyncEngine(JvmFileStore(vaultDir), RoomNoteIndex(database), clock = System::currentTimeMillis).sync()
        val seconds = (System.nanoTime() - started) / 1e9
        println("SchemaBumpReindexTest: $fileCount files re-indexed in %.1f s".format(seconds))

        assertNotNull("the sync ran", result)
        val notebooks = database.indexDao().notebooks()
        assertEquals(fileCount, notebooks.size)
        assertTrue("every file parsed, not just stubbed", notebooks.all { it.isIndexed })
        assertEquals(fileCount * headingsPerFile, notebooks.sumOf { it.noteCount })
        val clocks = database.indexDao().runningClocks().first()
        assertEquals(clockedFiles.map { "notes/area-${it % 20}/note-$it.org" }.toSet(), clocks.map { it.fileName }.toSet())
    }
}
