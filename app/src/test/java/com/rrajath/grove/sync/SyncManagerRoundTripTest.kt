package com.rrajath.grove.sync

import kotlinx.coroutines.launch
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.testing.support.assertWaitsForVaultLock
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.data.rawQuery
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.OrgFixtures
import com.rrajath.grove.testing.support.MainDispatcherRule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The wired [SyncManager.requestSync] path: a [FakeFileStore] on "disk" and an
 * in-memory Room index, exercised through the real [SyncEngine] +
 * [com.rrajath.grove.data.RoomNoteIndex]. Complements [SyncEngineTest], which
 * tests the diff algorithm in isolation.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SyncManagerRoundTripTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val store = FakeFileStore(OrgFixtures.all)
    private val db: GroveDatabase =
        InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)

    @Volatile
    private var keywords = OrgKeywords.DEFAULT

    /** Every file (re)indexed during a sync, in order — reset between phases. */
    private val indexed = mutableListOf<String>()

    /** [SyncManager]'s home scope: shares the test scheduler (so `advanceUntilIdle`
     *  drives its coalescer + engine) but is not a child of the `runTest` job, so
     *  its infinite coalescer consumer does not keep `runTest` from completing. */
    private val syncScope = CoroutineScope(mainDispatcherRule.dispatcher)

    private fun manager() = SyncManager(
        context = app,
        scope = syncScope,
        database = db,
        keywords = { keywords },
        onNotebookIndexed = { fileName, _ -> indexed += fileName },
    )

    @After
    fun tearDown() {
        syncScope.cancel()
        db.close()
    }

    private suspend fun noteFileNames(): Set<String> =
        db.indexDao().notesMatching(rawQuery("SELECT * FROM notes")).map { it.fileName }.toSet()

    @Test
    fun `first sync indexes every file on disk into Room`() = runTest {
        val mgr = manager()
        mgr.attach(store)
        advanceUntilIdle()

        assertEquals(OrgFixtures.all.keys, db.indexDao().notebooks().map { it.fileName }.toSet())
        assertTrue(noteFileNames().contains("reading-list.org"))
        assertTrue(indexed.contains("reading-list.org"))
    }

    @Test
    fun `deleting a file on disk removes its rows on the next sync`() = runTest {
        val mgr = manager()
        mgr.attach(store)
        advanceUntilIdle()
        assertTrue(noteFileNames().contains("reading-list.org"))

        store.delete("reading-list.org")
        mgr.requestSync("file removed")
        advanceUntilIdle()

        assertFalse(noteFileNames().contains("reading-list.org"))
        assertFalse(db.indexDao().notebooks().map { it.fileName }.contains("reading-list.org"))
    }

    @Test
    fun `a sync with nothing changed on disk reindexes nothing`() = runTest {
        val mgr = manager()
        mgr.attach(store)
        advanceUntilIdle()
        assertTrue(indexed.isNotEmpty())

        indexed.clear()
        mgr.requestSync("no-op pass")
        advanceUntilIdle()

        assertTrue("unchanged revisions must not be re-indexed", indexed.isEmpty())
    }

    @Test
    fun `clearAndResync rebuilds the whole index from disk`() = runTest {
        val mgr = manager()
        mgr.attach(store)
        advanceUntilIdle()

        indexed.clear()
        keywords = OrgKeywords.parse("TODO NEXT | DONE")
        mgr.clearAndResync("todo keywords applied")
        advanceUntilIdle()

        // Every file is parsed again under the new keyword config.
        assertEquals(OrgFixtures.all.keys, indexed.toSet())
        assertEquals(OrgFixtures.all.keys, db.indexDao().notebooks().map { it.fileName }.toSet())
    }

    @Test
    fun `a vault that takes another one's place is indexed from its own files`() = runTest {
        // Same name, age and length, so the revision can't tell the two apart.
        val old = FakeFileStore(mapOf("same.org" to "* Old\n", "gone.org" to "* Gone\n"))
        val new = FakeFileStore(mapOf("same.org" to "* New\n"))
        assertEquals(old.stat("same.org"), new.stat("same.org"))
        val mgr = manager()
        mgr.attach(old)
        advanceUntilIdle()

        var cleared = false
        mgr.startOver(new) { cleared = true }
        advanceUntilIdle()

        assertTrue(cleared)
        val notes = db.indexDao().notesMatching(rawQuery("SELECT * FROM notes"))
        assertEquals(listOf("same.org" to "New"), notes.map { it.fileName to it.title })
        assertEquals(listOf("same.org"), db.indexDao().notebooks().map { it.fileName })
    }

    @Test
    fun `resolving a conflict waits for the vault write lock`() = runTest {
        val copyName = "reading-list.sync-conflict-20261130-120000-DEVICE.org"
        store.write(copyName, "* From the other device\n")
        val vault = Vault(store, parseDispatcher = mainDispatcherRule.dispatcher)
        val mgr = SyncManager(
            context = app,
            scope = syncScope,
            database = db,
            keywords = { keywords },
            withVaultWriteLock = { block -> vault.withWriteLock { block() } },
        )
        mgr.attach(store)
        advanceUntilIdle()

        assertWaitsForVaultLock(vault, { store.snapshot() }) {
            launch { mgr.resolveConflict("reading-list.org", ConflictResolution.KEEP_CONFLICT_COPY) }
        }

        assertEquals("* From the other device\n", store.read("reading-list.org"))
        assertFalse(store.exists(copyName))
    }

    // --- characterization: stored bytes of each conflict resolution ---

    private val mainText = "* Heading\nshared\nmine\n"
    private val copyText = "* Heading\nshared\ntheirs\n"

    /** Writes a conflicted pair, resolves it, and returns the vault before and after. */
    private suspend fun kotlinx.coroutines.test.TestScope.resolve(
        resolution: ConflictResolution,
    ): Pair<Map<String, String>, Map<String, String>> {
        val copyName = "reading-list.sync-conflict-20261130-120000-DEVICE.org"
        store.write("reading-list.org", mainText)
        store.write(copyName, copyText)
        val mgr = manager()
        mgr.attach(store)
        advanceUntilIdle()
        val before = store.snapshot() - copyName

        assertTrue(mgr.resolveConflict("reading-list.org", resolution))
        advanceUntilIdle()

        assertTrue(mgr.lastResult.value!!.conflicts.isEmpty())
        return before to store.snapshot()
    }

    @Test
    fun `keep current leaves every notebook as it was and removes the copy`() = runTest {
        val (before, after) = resolve(ConflictResolution.KEEP_CURRENT)

        assertEquals(before, after)
    }

    @Test
    fun `keep conflict copy replaces only the notebook with the copy's bytes`() = runTest {
        val (before, after) = resolve(ConflictResolution.KEEP_CONFLICT_COPY)

        assertEquals(before + ("reading-list.org" to copyText), after)
    }

    @Test
    fun `keep both writes both versions into only that notebook`() = runTest {
        val (before, after) = resolve(ConflictResolution.KEEP_BOTH)

        assertEquals(before + ("reading-list.org" to "* Heading\nshared\nmine\ntheirs\n"), after)
    }

    @Test
    fun `restoring an orphaned copy changes nothing but that pair`() = runTest {
        val mgr = orphanedManager()
        val before = store.snapshot()

        assertTrue(mgr.resolveOrphanedConflict("reading-list.org", OrphanResolution.RESTORE))
        advanceUntilIdle()

        assertEquals(
            before - orphanCopy + ("reading-list.org" to "* Edited on the laptop\n"),
            store.snapshot(),
        )
    }

    @Test
    fun `discarding an orphaned copy changes nothing but the copy`() = runTest {
        val mgr = orphanedManager()
        val before = store.snapshot()

        assertTrue(mgr.resolveOrphanedConflict("reading-list.org", OrphanResolution.DISCARD))
        advanceUntilIdle()

        assertEquals(before - orphanCopy, store.snapshot())
    }

    // --- orphaned conflict copies (notebook deleted here, changed elsewhere) ---

    private val orphanCopy = "reading-list.sync-conflict-20261201-014416-DEVICE.org"

    /** Deletes reading-list.org but leaves a conflict copy of it, then syncs. */
    private suspend fun kotlinx.coroutines.test.TestScope.orphanedManager(
        vault: Vault? = null,
    ): SyncManager {
        store.write(orphanCopy, "* Edited on the laptop\n")
        store.delete("reading-list.org")
        val mgr = SyncManager(
            context = app,
            scope = syncScope,
            database = db,
            keywords = { keywords },
            withVaultWriteLock = { block -> vault?.withWriteLock { block() } ?: block() },
        )
        mgr.attach(store)
        advanceUntilIdle()
        return mgr
    }

    @Test
    fun `a conflict copy without its notebook is reported as orphaned`() = runTest {
        val mgr = orphanedManager()

        val result = mgr.lastResult.value!!
        assertEquals(mapOf("reading-list.org" to orphanCopy), result.orphanedConflicts)
        assertTrue(result.conflicts.isEmpty())
        assertEquals(OrphanedConflictCopy(orphanCopy, "* Edited on the laptop\n"), mgr.orphanedConflict("reading-list.org"))
    }

    @Test
    fun `restoring an orphaned copy recreates the notebook and removes the copy`() = runTest {
        val mgr = orphanedManager()

        assertTrue(mgr.resolveOrphanedConflict("reading-list.org", OrphanResolution.RESTORE))
        advanceUntilIdle()

        assertEquals("* Edited on the laptop\n", store.read("reading-list.org"))
        assertFalse(store.exists(orphanCopy))
        assertTrue(mgr.lastResult.value!!.orphanedConflicts.isEmpty())
        assertTrue(db.indexDao().notebooks().map { it.fileName }.contains("reading-list.org"))
    }

    @Test
    fun `discarding an orphaned copy deletes only the copy`() = runTest {
        val mgr = orphanedManager()

        assertTrue(mgr.resolveOrphanedConflict("reading-list.org", OrphanResolution.DISCARD))
        advanceUntilIdle()

        assertFalse(store.exists(orphanCopy))
        assertFalse(store.exists("reading-list.org"))
        assertTrue(mgr.lastResult.value!!.orphanedConflicts.isEmpty())
    }

    @Test
    fun `restore refuses to overwrite a notebook that came back meanwhile`() = runTest {
        val mgr = orphanedManager()
        // Syncthing brings the notebook back before the user taps Restore.
        store.write("reading-list.org", "* Resurrected\n")

        assertFalse(mgr.resolveOrphanedConflict("reading-list.org", OrphanResolution.RESTORE))

        assertEquals("* Resurrected\n", store.read("reading-list.org"))
        assertTrue(store.exists(orphanCopy))
        assertEquals(null, mgr.orphanedConflict("reading-list.org"))
    }

    @Test
    fun `resolving an orphaned copy waits for the vault write lock`() = runTest {
        val vault = Vault(store, parseDispatcher = mainDispatcherRule.dispatcher)
        val mgr = orphanedManager(vault)

        assertWaitsForVaultLock(vault, { store.snapshot() }) {
            launch { mgr.resolveOrphanedConflict("reading-list.org", OrphanResolution.RESTORE) }
        }

        assertEquals("* Edited on the laptop\n", store.read("reading-list.org"))
        assertFalse(store.exists(orphanCopy))
    }
}
