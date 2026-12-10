package com.rrajath.grove.sync

import android.app.Application
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.data.RoomNoteIndex
import com.rrajath.grove.data.rawQuery
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.vault.FileStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A sync writes the index in batches ([INDEX_BATCH_SIZE] files per transaction), so
 * Room invalidates `notes` once per batch instead of once per file, and every agenda,
 * calendar and widget query re-runs that much less (PERFORMANCE_AUDIT_2026-12-09).
 * Real [SyncEngine] over a real [RoomNoteIndex] and an in-memory Room database.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SyncBatchedIndexTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val databases = mutableListOf<GroveDatabase>()

    private fun newDb(): GroveDatabase =
        InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher).also { databases += it }

    @After
    fun tearDown() = databases.forEach { it.close() }

    private fun file(i: Int) = "notes/f-%03d.org".format(i)

    /** [count] files, each with a planned task (what the agenda and widgets query) and a plain note. */
    private fun vault(count: Int): Map<String, String> = (1..count).associate { i ->
        file(i) to "#+TITLE: File $i\n* TODO Task $i :work:\nSCHEDULED: <2026-12-10 Thu>\nbody $i\n* Note $i\ntext\n"
    }

    private suspend fun GroveDatabase.allNotes() =
        indexDao().notesMatching(rawQuery("SELECT * FROM notes")).sortedWith(compareBy({ it.fileName }, { it.lineIndex }))

    private suspend fun GroveDatabase.allNotebooks() = indexDao().notebooks().sortedBy { it.fileName }

    @Test
    fun `a sync of many new files reaches planned-notes observers once per batch, not once per file`() = runTest {
        val count = 120
        val db = newDb()
        val emissions = MutableStateFlow(emptyList<Int>())
        // Stopped inside the test so Room drops its observer before tearDown closes the database.
        val collector = launch { db.indexDao().plannedNotes().collect { rows -> emissions.update { it + rows.size } } }
        runCurrent()

        SyncEngine(FakeFileStore(vault(count)), RoomNoteIndex(db)) { 0L }.sync()
        // Room finishes its last refresh on a pool thread; wait for the full table to arrive.
        val seen = emissions.first { it.lastOrNull() == count }

        // The first emission is the empty table, then at most one per batch.
        val batches = (count + INDEX_BATCH_SIZE - 1) / INDEX_BATCH_SIZE
        collector.cancelAndJoin()
        assertTrue("emissions: ${seen.size} $seen", seen.size <= 1 + batches)
    }

    @Test
    fun `removing many files reaches planned-notes observers once per batch and leaves no rows`() = runTest {
        val count = 120
        val keep = "keep.org"
        val store = FakeFileStore(vault(count) + (keep to "* TODO Stays\nSCHEDULED: <2026-12-10 Thu>\n"))
        val db = newDb()
        SyncEngine(store, RoomNoteIndex(db)) { 0L }.sync()
        (1..count).forEach { store.delete(file(it)) }

        val emissions = MutableStateFlow(emptyList<Int>())
        // Stopped inside the test so Room drops its observer before tearDown closes the database.
        val collector = launch { db.indexDao().plannedNotes().collect { rows -> emissions.update { it + rows.size } } }
        emissions.first { it.lastOrNull() == count + 1 }

        SyncEngine(store, RoomNoteIndex(db)) { 0L }.sync()
        val seen = emissions.first { it.lastOrNull() == 1 }

        // The first emission is the full table, then at most one per batch of removals.
        val batches = (count + INDEX_BATCH_SIZE - 1) / INDEX_BATCH_SIZE
        collector.cancelAndJoin()
        assertTrue("emissions: ${seen.size} $seen", seen.size <= 1 + batches)
        assertEquals(setOf(keep), db.allNotes().map { it.fileName }.toSet())
        assertEquals(listOf(keep), db.allNotebooks().map { it.fileName })
        // The search mirror and its rowid map keep only the remaining file's one heading.
        assertTrue(db.indexDao().ftsAvailable)
        assertEquals(1, db.indexDao().ftsRowCount())
        assertEquals(1, db.indexDao().ftsMapRowCount())
    }

    @Test
    fun `a batched sync leaves exactly the rows a file-by-file index writes`() = runTest {
        val files = vault(120) + mapOf(
            "empty.org" to "",
            "intro-only.org" to "Just an intro, no headings.\n",
            "nested/deep/clock.org" to "* DONE Clocked\n:LOGBOOK:\nCLOCK: [2026-12-01 Tue 09:00]--[2026-12-01 Tue 10:00] =>  1:00\n:END:\n",
        )
        val store = FakeFileStore(files)
        val batched = newDb()
        SyncEngine(store, RoomNoteIndex(batched)) { 0L }.sync()

        val oneByOne = newDb()
        val reference = RoomNoteIndex(oneByOne)
        val engine = SyncEngine(store, reference) { 0L }
        store.list().filter { it.name.endsWith(".org") }.forEach {
            reference.indexNotebook(it.name, engine.revision(it), store.read(it.name), it.lastModified, null)
        }

        assertEquals(oneByOne.allNotebooks(), batched.allNotebooks())
        assertEquals(oneByOne.allNotes(), batched.allNotes())
        assertTrue(batched.indexDao().notebookSyncStates().all { it.isIndexed })
    }

    @Test
    fun `a batch lost to process death is re-indexed by the next sync`() = runTest {
        val count = 120
        val files = vault(count)
        val stuck = file(99)
        val never = CompletableDeferred<String>()
        // One read never returns, so the sync is still running when the process dies.
        val inner = FakeFileStore(files)
        val hanging = object : FileStore by inner {
            override suspend fun read(name: String): String = if (name == stuck) never.await() else inner.read(name)
        }
        val db = newDb()
        val firstSync = launch { SyncEngine(hanging, RoomNoteIndex(db)) { 0L }.sync() }
        runCurrent()
        // The first full batch is written; the files parsed after it wait in memory for the window.
        firstSync.cancel()
        runCurrent()

        val states = db.indexDao().notebookSyncStates().associateBy { it.fileName }
        assertEquals(count, states.size)
        val indexed = states.values.filter { it.isIndexed }.map { it.fileName }.toSet()
        // Only whole batches were written: the stuck file and the parsed files after the
        // last full batch were still in memory.
        assertTrue(indexed.isNotEmpty() && indexed.size % INDEX_BATCH_SIZE == 0)
        assertTrue(stuck !in indexed && indexed.size < count - 1)
        // A file not marked indexed has no rows: nothing half-written survives.
        assertEquals(indexed, db.allNotes().map { it.fileName }.toSet())

        SyncEngine(FakeFileStore(files), RoomNoteIndex(db)) { 0L }.sync()

        assertTrue(db.indexDao().notebookSyncStates().all { it.isIndexed })
        assertEquals((1..count).map(::file).toSet(), db.allNotes().map { it.fileName }.toSet())
    }
}
