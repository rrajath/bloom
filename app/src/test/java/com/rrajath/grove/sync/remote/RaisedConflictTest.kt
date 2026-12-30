package com.rrajath.grove.sync.remote

import com.rrajath.grove.sync.ConflictSource
import com.rrajath.grove.sync.RemoteConflicts
import com.rrajath.grove.sync.ServerSyncScheme
import com.rrajath.grove.sync.remote.FakeRemoteBackend.Op
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A note that changed on both sides: what is stored where until the user decides, and after. */
class RaisedConflictTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val rig by lazy { ReconcilerRig(tmp.root) }
    private val server get() = rig.server

    /** The one conflict copy beside [note]. */
    private fun copyOf(note: String): String =
        rig.contents().keys.single { RemoteConflicts.parse(it)?.baseName == note }

    private suspend fun conflict(note: String = "work/inbox.org"): String {
        rig.agreeOn("other.org", "x")
        rig.agreeOn(note, "old")
        rig.write(note, "typed here")
        server.put(note, "typed there")
        assertEquals(setOf(note), rig.sync().conflicts)
        return copyOf(note)
    }

    @Test
    fun `the device keeps its text, with the server's beside it, and the server sees nothing`() = runTest {
        val copy = conflict()
        assertEquals(ConflictSource.SERVER_SYNC, RemoteConflicts.source(copy))
        assertEquals(
            mapOf("other.org" to "x", "work/inbox.org" to "typed here", copy to "typed there"),
            rig.contents(),
        )
        assertEquals(mapOf("other.org" to "x", "work/inbox.org" to "typed there"), server.contents())
    }

    @Test
    fun `the copy is reported as changed, so that it gets indexed`() = runTest {
        rig.write("inbox.org", "here")
        server.put("inbox.org", "there")
        assertEquals(setOf(copyOfAfter { rig.sync().changedHere }), setOf(copyOf("inbox.org")))
    }

    private suspend fun copyOfAfter(pass: suspend () -> Set<String>): String = pass().single()

    @Test
    fun `nothing about an unresolved conflict syncs, across edits, passes and restarts`() = runTest {
        val copy = conflict()
        server.writes.clear()
        repeat(3) { i ->
            rig.restart()
            rig.write("work/inbox.org", "typed here, edit $i")
            val result = rig.sync()
            assertEquals(setOf("work/inbox.org"), result.conflicts)
            assertEquals(setOf("work/inbox.org"), rig.reconciler.pendingChanges().keys)
        }
        assertEquals(emptyList<Any>(), server.writes)
        assertEquals("typed there", rig.text(copy))
        assertEquals("typed there", server.text("work/inbox.org"))
    }

    @Test
    fun `keeping this device's text uploads it over exactly the version that was shown`() = runTest {
        val copy = conflict()
        val shown = server.revision("work/inbox.org")
        rig.delete(copy)
        val asked = mutableListOf<String?>()
        val backend = object : RemoteBackend by server {
            override suspend fun put(path: String, expected: String?, body: UploadBody): String? {
                asked += expected
                return server.put(path, expected, body)
            }
        }
        val result = rig.newReconciler(backend).reconcile()

        assertEquals(listOf(shown), asked)
        assertEquals(emptySet<String>(), result.conflicts)
        assertEquals("typed here", server.text("work/inbox.org"))
        assertEquals("typed here", rig.text("work/inbox.org"))
    }

    @Test
    fun `keeping the server's text sends nothing`() = runTest {
        val copy = conflict()
        rig.write("work/inbox.org", "typed there")
        rig.delete(copy)
        server.writes.clear()

        assertEquals(emptySet<String>(), rig.sync().conflicts)
        assertEquals(emptyList<Any>(), server.writes)
        assertEquals(emptyMap<String, Any>(), rig.reconciler.pendingChanges())
    }

    @Test
    fun `a server that moved on while the user decided raises a fresh conflict`() = runTest {
        val copy = conflict()
        server.put("work/inbox.org", "typed there again")
        assertEquals("the copy the user may be reading stays", "typed there", rig.sync().let { rig.text(copy) })
        rig.delete(copy)

        assertEquals(setOf("work/inbox.org"), rig.sync().conflicts)
        assertEquals("typed there again", rig.text(copyOf("work/inbox.org")))
        assertEquals("typed here", rig.text("work/inbox.org"))
        assertEquals("typed there again", server.text("work/inbox.org"))
    }

    @Test
    fun `deleting a conflicted note reaches the server only once its copy is discarded`() = runTest {
        val copy = conflict()
        rig.delete("work/inbox.org")
        rig.sync()
        assertEquals("typed there", server.text("work/inbox.org"))
        assertEquals("typed there", rig.text(copy))

        rig.delete(copy)
        rig.sync()
        assertNull(server.text("work/inbox.org"))
        assertNull(rig.text("work/inbox.org"))
    }

    @Test
    fun `a note deleted on the server during the conflict still ends as the user chose`() = runTest {
        for (chosen in listOf("typed here", "typed there")) {
            val rig = ReconcilerRig(tmp.newFolder())
            rig.agreeOn("other.org", "x")
            rig.agreeOn("inbox.org", "old")
            rig.write("inbox.org", "typed here")
            rig.server.put("inbox.org", "typed there")
            rig.sync()
            rig.server.remove("inbox.org")
            rig.sync()

            rig.write("inbox.org", chosen)
            rig.delete(rig.contents().keys.single(RemoteConflicts::isConflictFile))
            rig.sync()

            assertEquals(chosen, rig.text("inbox.org"))
            assertEquals(chosen, rig.server.text("inbox.org"))
        }
    }

    @Test
    fun `text saved here while the server's was on its way is part of the conflict`() = runTest {
        rig.agreeOn("inbox.org", "old")
        rig.write("inbox.org", "first")
        server.put("inbox.org", "there")
        server.after = { op, _ -> if (op == Op.GET) rig.write("inbox.org", "second") }
        rig.sync()
        assertEquals("nothing is decided on text that moved on", setOf("inbox.org"), rig.contents().keys)

        server.after = { _, _ -> }
        rig.sync()
        assertEquals("second", rig.text("inbox.org"))
        assertEquals("there", rig.text(copyOf("inbox.org")))
    }

    @Test
    fun `a pass that dies before it saved its state loses neither text`() = runTest {
        rig.agreeOn("inbox.org", "old")
        val state = rig.stateDir.resolve("baselines.json").readText()
        rig.write("inbox.org", "here")
        server.put("inbox.org", "there")
        rig.sync()
        val copy = copyOf("inbox.org")
        rig.stateDir.resolve("baselines.json").writeText(state)
        rig.restart()

        rig.sync()
        assertEquals(mapOf("inbox.org" to "here", copy to "there"), rig.contents())
        assertEquals(mapOf("inbox.org" to "there"), server.contents())
    }

    @Test
    fun `a copy with this app's naming is never sent and never fetched`() = runTest {
        rig.agreeOn("other.org", "x")
        rig.write("a.bloom-conflict-20261220-101500.org", "local copy")
        server.put("b.bloom-conflict-20261220-101500.org", "someone put it there")
        val result = rig.sync()
        assertEquals(emptySet<String>(), result.changedOnServer + result.changedHere)
        assertNull(rig.text("b.bloom-conflict-20261220-101500.org"))
        assertNull(server.text("a.bloom-conflict-20261220-101500.org"))
        assertEquals(emptyMap<String, Any>(), rig.reconciler.pendingChanges())
    }

    @Test
    fun `a file that is no listed note keeps both versions the same way`() = runTest {
        val paths = listOf(
            "agenda.org_archive", "data/3f/2504e0/photo.jpg", "README", ".orgzlyignore",
            "a (conflicted copy 2026-12-20 101500).org", "b (conflicted copy 2026-12-20 101500)",
        )
        for (path in paths) rig.agreeOn(path, "old")
        for (path in paths) {
            rig.write(path, "here")
            server.put(path, "there")
        }
        repeat(2) {
            assertEquals(paths.toSet(), rig.sync().conflicts)
            for (path in paths) {
                val copy = rig.contents().keys.single { ServerSyncScheme.parse(it)?.baseName == path }
                assertEquals(path, listOf("here", "there", "there"), listOf(rig.text(path), rig.text(copy), server.text(path)))
            }
            rig.restart()
        }
        assertEquals("nothing goes up while the user decides", emptyList<Any>(), server.writes)
        assertEquals("downloaded once", paths.size, server.gets.size)
    }

    @Test
    fun `the copy has the server's date, or none`() = runTest {
        for ((modified, expected) in mapOf("Wed, 23 Dec 2026 08:44:48 GMT" to 1_798_015_488_000, null to 0L, "soon" to 0L)) {
            val rig = ReconcilerRig(tmp.newFolder())
            rig.server.modified = modified
            rig.agreeOn("photo.jpg", "old")
            rig.write("photo.jpg", "here")
            rig.server.put("photo.jpg", "there")
            rig.sync()
            assertEquals(modified, expected, rig.tree.listFiles()!!.single { isOwnCopy(it.name) }.lastModified())
        }
    }

    @Test
    fun `a file whose copy couldn't be told from the user's files is left as it is`() = runTest {
        rig.agreeOn("two\nlines.jpg", "old")
        rig.write("two\nlines.jpg", "here")
        server.put("two\nlines.jpg", "there")
        val result = rig.reconciler.reconcile()
        assertEquals(setOf("two\nlines.jpg"), result.failed.keys)
        assertEquals(mapOf("two\nlines.jpg" to "here"), rig.contents())
        assertEquals(mapOf("two\nlines.jpg" to "there"), server.contents())
    }

    // --- Other clients' copies ---

    private val nextcloudCopy = "inbox (conflicted copy 2026-12-20 101500).org"

    /** The copy is settled here, but the server says no to deleting it. */
    private suspend fun refused(path: String = nextcloudCopy): ReconcileResult {
        rig.agreeOn("inbox.org", "mine")
        rig.agreeOn(path, "theirs")
        server.before = { op, p -> if (op == Op.DELETE) throw RemoteFileException("403: $p") }
        rig.delete(path)
        return rig.reconciler.reconcile()
    }

    @Test
    fun `a settled copy is deleted on the server`() = runTest {
        rig.agreeOn("inbox.org", "mine")
        rig.agreeOn(nextcloudCopy, "theirs")
        rig.delete(nextcloudCopy)
        rig.sync()
        assertEquals(mapOf("inbox.org" to "mine"), server.contents())
        assertEquals(emptySet<String>(), rig.reconciler.refusedDeletes())
    }

    @Test
    fun `a copy the server won't delete is named, stays gone here and isn't pending`() = runTest {
        assertEquals(setOf(nextcloudCopy), refused().failed.keys)
        rig.restart()
        assertEquals(setOf(nextcloudCopy), rig.reconciler.refusedDeletes())
        assertEquals(emptyMap<String, Any>(), rig.reconciler.pendingChanges())
        rig.reconciler.reconcile()
        assertNull(rig.text(nextcloudCopy))
    }

    @Test
    fun `the user is told once, even after a restart and another refusal`() = runTest {
        refused()
        rig.reconciler.refusedDeletesTold(setOf(nextcloudCopy))
        rig.restart()
        rig.reconciler.reconcile()
        assertEquals(emptySet<String>(), rig.reconciler.refusedDeletes())
        assertEquals(emptyMap<String, Any>(), rig.reconciler.pendingChanges())
    }

    @Test
    fun `a refused copy is forgotten once it is gone, and comes back if someone edits it`() = runTest {
        refused()
        server.put(nextcloudCopy, "theirs, edited")
        rig.reconciler.reconcile()
        assertEquals("theirs, edited", rig.text(nextcloudCopy))
        assertEquals(emptySet<String>(), rig.reconciler.refusedDeletes())

        rig.delete(nextcloudCopy)
        rig.reconciler.reconcile()
        assertEquals(setOf(nextcloudCopy), rig.reconciler.refusedDeletes())
        server.remove(nextcloudCopy)
        rig.reconciler.reconcile()
        assertEquals(emptySet<String>(), rig.reconciler.refusedDeletes())
    }

    @Test
    fun `an ordinary note the server won't delete stays pending`() = runTest {
        refused("plans.org")
        assertEquals(emptySet<String>(), rig.reconciler.refusedDeletes())
        assertTrue("plans.org" in rig.reconciler.pendingChanges())
    }
}
