package com.rrajath.grove.sync.remote

import com.rrajath.grove.sync.remote.FakeRemoteBackend.Op
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** Every outcome is asserted on the bytes stored on both sides, not on the pass's own report. */
class ReconcilerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val rig by lazy { ReconcilerRig(tmp.root) }
    private val server get() = rig.server

    // --- The three-way table ---

    @Test
    fun `every cell of the three-way table ends with the right bytes on both sides`() = runTest {
        // Null is "no file". Expected null means the cell is a conflict: both sides keep their own.
        data class Cell(val base: String?, val here: String?, val there: String?, val expected: String?, val conflict: Boolean = false)
        val cells = listOf(
            Cell(null, "a", null, "a"),
            Cell(null, null, "b", "b"),
            Cell(null, "a", "a", "a"),
            Cell(null, "a", "b", null, conflict = true),
            Cell("o", "o", "o", "o"),
            Cell("o", "a", "o", "a"),
            Cell("o", "o", "b", "b"),
            Cell("o", "a", "a", "a"),
            Cell("o", "a", "b", null, conflict = true),
            Cell("o", null, "o", null),
            Cell("o", "o", null, null),
            Cell("o", null, "b", "b"),
            Cell("o", "a", null, "a"),
            Cell("o", null, null, null),
        )
        for ((i, c) in cells.withIndex()) {
            for (honors in listOf(true, false)) {
                val rig = ReconcilerRig(tmp.newFolder(), FakeRemoteBackend(honorsExpected = honors))
                rig.agreeOn("other.org", "x") // An emptied server is an error, not a delete.
                if (c.base != null) rig.agreeOn("n.org", c.base)
                if (c.here != c.base) if (c.here == null) rig.delete("n.org") else rig.write("n.org", c.here)
                if (c.there != c.base) if (c.there == null) rig.server.remove("n.org") else rig.server.put("n.org", c.there)

                val result = rig.sync()

                val name = "cell $i $c honors=$honors"
                assertEquals(name, if (c.conflict) c.here else c.expected, rig.text("n.org"))
                assertEquals(name, if (c.conflict) c.there else c.expected, rig.server.text("n.org"))
                assertEquals(name, if (c.conflict) setOf("n.org") else emptySet<String>(), result.conflicts)

                // A settled file stays settled: the next pass sends and fetches nothing.
                rig.server.writes.clear()
                rig.server.gets.clear()
                rig.sync()
                assertEquals(name, emptyList<Any>(), rig.server.writes)
                if (!c.conflict) assertEquals(name, emptyList<Any>(), rig.server.gets)
            }
        }
    }

    @Test
    fun `nested folders sync both ways and dot-folders never do`() = runTest {
        rig.write("projects/acme.org", "here")
        rig.write("data/3F/a1/photo.jpg", "attachment")
        rig.write(".stfolder/marker", "x")
        rig.write(".orgzlyignore", "archive/")
        server.put("work/plans/q1.org", "there")
        server.put(".git/config", "y")

        val result = rig.sync()

        assertEquals(setOf("work/plans/q1.org"), result.changedHere)
        assertEquals("there", rig.text("work/plans/q1.org"))
        assertNull(rig.text(".git/config"))
        assertEquals(
            setOf(".git/config", ".orgzlyignore", "data/3F/a1/photo.jpg", "projects/acme.org", "work/plans/q1.org"),
            server.contents().keys,
        )
    }

    @Test
    fun `a file deleted on the server takes its emptied folder with it`() = runTest {
        rig.agreeOn("work/plans/q1.org", "x")
        rig.agreeOn("work/keep.org", "y")
        server.remove("work/plans/q1.org")
        rig.sync()
        assertFalse(File(rig.tree, "work/plans").exists())
        assertEquals("y", rig.text("work/keep.org"))
    }

    @Test
    fun `a new revision of the same bytes is not a server change`() = runTest {
        rig.agreeOn("edited.org", "old")
        rig.agreeOn("deleted.org", "old")
        rig.write("edited.org", "new")
        rig.delete("deleted.org")
        server.touch("edited.org")
        server.touch("deleted.org")

        val result = rig.sync()

        assertEquals(emptySet<String>(), result.conflicts)
        assertEquals(mapOf("edited.org" to "new"), server.contents())
        assertEquals(mapOf("edited.org" to "new"), rig.contents())
    }

    // --- The device's files move during a pass ---

    @Test
    fun `text saved here during a download is kept`() = runTest {
        rig.agreeOn("n.org", "old")
        server.put("n.org", "server text")
        server.after = { op, _ -> if (op == Op.GET) rig.write("n.org", "typed here") }

        assertEquals(emptySet<String>(), rig.sync().changedHere)
        assertEquals("typed here", rig.text("n.org"))

        server.after = { _, _ -> }
        assertEquals(setOf("n.org"), rig.sync().conflicts)
        assertEquals("typed here", rig.text("n.org"))
        assertEquals("server text", server.text("n.org"))
    }

    @Test
    fun `text saved here during an upload goes up with the next pass`() = runTest {
        rig.agreeOn("n.org", "old")
        rig.write("n.org", "first")
        server.after = { op, _ -> if (op == Op.PUT) rig.write("n.org", "second") }
        rig.sync()
        assertEquals("first", server.text("n.org"))

        server.after = { _, _ -> }
        assertEquals(setOf("n.org"), rig.reconciler.pendingChanges().keys)
        rig.sync()
        assertEquals("second", server.text("n.org"))
        assertEquals("second", rig.text("n.org"))
    }

    // --- Failures ---

    @Test
    fun `losing the server mid-pass keeps what was done and stops`() = runTest {
        rig.write("a.org", "a")
        rig.write("b.org", "b")
        server.before = { op, path -> if (op == Op.PUT && path == "b.org") throw IOException("connection lost") }

        val result = rig.reconciler.reconcile()

        assertEquals("connection lost", result.error?.message)
        assertEquals(setOf("a.org"), result.changedOnServer)
        rig.restart()
        assertEquals(setOf("b.org"), rig.reconciler.pendingChanges().keys)
    }

    @Test
    fun `one refused file does not hold up the others`() = runTest {
        rig.write("a.org", "a")
        rig.write("b.org", "b")
        server.before = { op, path -> if (op == Op.PUT && path == "a.org") throw RemoteFileException("too large") }

        val result = rig.reconciler.reconcile()

        assertNull(result.error)
        assertEquals(setOf("a.org"), result.failed.keys)
        assertEquals(mapOf("b.org" to "b"), server.contents())
    }

    @Test
    fun `a name that leads out of the vault stops the pass`() = runTest {
        val evil = object : RemoteBackend by server {
            override suspend fun listFolder(dir: String) = listOf(RemoteEntry("../state/baselines.json", false, "r1", 1))
        }
        val reconciler = Reconciler("vault-a", tmp.root, evil, { error("no write expected") }, kotlinx.coroutines.Dispatchers.Unconfined)
        rig.write("a.org", "a")

        assertNotNull(reconciler.reconcile().error)
        assertEquals(mapOf("a.org" to "a"), rig.contents())
        assertTrue(server.writes.isEmpty())
    }
}
