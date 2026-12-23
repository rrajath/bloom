package com.rrajath.grove.sync.remote

import com.rrajath.grove.sync.remote.FakeRemoteBackend.Op
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** A listing that is wrong in any way deletes nothing on either side. */
class SuspectListingTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val rig by lazy { ReconcilerRig(tmp.root) }
    private val server get() = rig.server
    private val notes = (1..8).associate { "n$it.org" to "text $it" } + (1..4).associate { "work/w$it.org" to "work $it" }

    @Before
    fun agree() = runTest {
        notes.forEach { (path, text) -> rig.write(path, text) }
        rig.sync()
        server.writes.clear()
    }

    /** A server whose answers to a folder listing pass through [change]. */
    private fun listingThrough(change: (String, List<RemoteEntry>) -> List<RemoteEntry>) =
        object : RemoteBackend by server {
            override suspend fun listFolder(dir: String) = change(dir, server.listFolder(dir))
        }

    private suspend fun syncWith(backend: RemoteBackend): ReconcileResult =
        rig.newReconciler(backend).reconcile()

    private fun assertNothingLost() {
        assertEquals(notes, rig.contents())
        assertEquals(notes, server.contents())
        assertTrue(server.writes.isEmpty())
    }

    @Test
    fun `a listing that fails in any folder deletes nothing`() = runTest {
        for (failing in listOf("", "work")) {
            server.before = { op, path -> if (op == Op.LIST && path == failing) throw IOException("timeout") }
            assertEquals("timeout", rig.reconciler.reconcile().error?.message)
            assertNothingLost()
        }
        // And the failure left nothing behind that the next good pass would act on.
        server.before = { _, _ -> }
        rig.sync()
        assertNothingLost()
    }

    @Test
    fun `an empty server folder is an error, even with edits waiting here`() = runTest {
        val empty = listingThrough { _, _ -> emptyList() }
        assertTrue(syncWith(empty).error is SuspectListingException)
        assertNothingLost()

        notes.keys.forEach { rig.write(it, "edited") }
        assertTrue(syncWith(empty).error is SuspectListingException)
        assertTrue("nothing is uploaded into what may be the wrong folder", server.writes.isEmpty())
        assertEquals(notes.mapValues { "edited" }, rig.contents())
    }

    @Test
    fun `a listing with folders but no files is an empty one`() = runTest {
        val result = syncWith(listingThrough { dir, all -> if (dir.isEmpty()) all.filter { it.isDir } else emptyList() })
        assertTrue(result.error is SuspectListingException)
        assertNothingLost()
    }

    @Test
    fun `a listing cut short without an error is caught by asking for the missing file`() = runTest {
        val cuts = listOf<(String, List<RemoteEntry>) -> List<RemoteEntry>>(
            { dir, all -> if (dir.isEmpty()) all.dropLast(3) else all },
            { dir, all -> if (dir == "work") emptyList() else all },
        )
        for (cut in cuts) {
            assertTrue(syncWith(listingThrough(cut)).error is SuspectListingException)
            assertNothingLost()
        }
    }

    @Test
    fun `a file put back on the server after the listing is not deleted here`() = runTest {
        server.remove("n1.org")
        server.after = { op, path -> if (op == Op.LIST && path == "work") server.put("n1.org", "back again") }
        rig.sync()
        assertEquals("text 1", rig.text("n1.org"))

        server.after = { _, _ -> }
        rig.sync()
        assertEquals("back again", rig.text("n1.org"))
    }

    @Test
    fun `an emptied server is no error once the files are gone here too`() = runTest {
        notes.keys.forEach { server.remove(it); rig.delete(it) }
        rig.sync()
        assertEquals(emptyMap<String, String>(), rig.contents())
        assertEquals(emptySet<String>(), rig.reconciler.pendingChanges().keys)
    }

    @Test
    fun `an emptied server subfolder is an ordinary delete`() = runTest {
        notes.keys.filter { it.startsWith("work/") }.forEach(server::remove)
        rig.sync()
        assertEquals(notes.filterKeys { !it.startsWith("work/") }, rig.contents())
        assertTrue(!File(rig.tree, "work").exists())
    }
}
