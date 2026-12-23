package com.rrajath.grove.sync.remote

import com.rrajath.grove.sync.remote.FakeRemoteBackend.Op
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** One name in two Unicode forms is one file; one name in two cases is two. */
class FileNamesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val rig by lazy { ReconcilerRig(tmp.root) }
    private val server get() = rig.server

    private companion object {
        /** "café" with one character for the "é", and with two as a Mac client sends it. */
        const val COMPOSED = "caf\u00e9"
        const val DECOMPOSED = "cafe\u0301"
    }

    @Test
    fun `a note named by a Mac client is one note, edited under the server's name`() = runTest {
        server.put("$DECOMPOSED.org", "theirs")
        rig.sync()
        assertEquals(mapOf("$COMPOSED.org" to "theirs"), rig.contents())
        assertEquals(emptyMap<String, Any>(), rig.reconciler.pendingChanges())

        rig.write("$COMPOSED.org", "edited here")
        rig.sync()
        assertEquals(mapOf("$DECOMPOSED.org" to "edited here"), server.contents())

        server.put("$DECOMPOSED.org", "edited there")
        rig.sync()
        assertEquals(mapOf("$COMPOSED.org" to "edited there"), rig.contents())

        server.put("other.org", "x")
        rig.delete("$COMPOSED.org")
        rig.sync()
        assertEquals(mapOf("other.org" to "x"), server.contents())
    }

    @Test
    fun `a decomposed name here finds the server's composed one`() = runTest {
        rig.write("$DECOMPOSED.org", "same")
        server.put("$COMPOSED.org", "same")
        rig.sync()
        assertEquals(mapOf("$COMPOSED.org" to "same"), server.contents())
        assertEquals(mapOf("$DECOMPOSED.org" to "same"), rig.contents())

        rig.write("$DECOMPOSED.org", "edited here")
        rig.sync()
        assertEquals(mapOf("$COMPOSED.org" to "edited here"), server.contents())
    }

    @Test
    fun `new files go into the folder that is there, however it is spelled`() = runTest {
        server.put("$DECOMPOSED/a.org", "a")
        rig.write("notes/$DECOMPOSED/b.org", "b")
        rig.sync()
        rig.write("$COMPOSED/sub/new.org", "new here")
        server.put("notes/$COMPOSED/new.org", "new there")
        server.remove("notes/$DECOMPOSED/b.org")
        server.put("notes/$COMPOSED/b.org", "b")
        rig.sync()

        assertEquals("new here", server.text("$DECOMPOSED/sub/new.org"))
        assertEquals("new there", rig.contents()["notes/$DECOMPOSED/new.org"])
    }

    @Test
    fun `two server names that differ only in Unicode form are named and left alone`() = runTest {
        rig.agreeOn("$COMPOSED.org", "agreed")
        rig.write("$COMPOSED.org", "edited here")
        server.put("$COMPOSED.org", "one")
        server.put("$DECOMPOSED.org", "two")
        server.put("other.org", "x")

        val result = rig.sync()

        val expected = listOf(NameCollision(listOf("$DECOMPOSED.org", "$COMPOSED.org"), onServer = true))
        assertEquals(expected, result.collisions)
        assertEquals(mapOf("$COMPOSED.org" to "edited here", "other.org" to "x"), rig.contents())
        assertEquals(mapOf("$COMPOSED.org" to "one", "$DECOMPOSED.org" to "two", "other.org" to "x"), server.contents())
        assertEquals(emptySet<String>(), result.conflicts)

        rig.restart()
        assertEquals("still named after a restart", expected, rig.reconciler.collisions())

        // Renamed on the server, so each is its own file again.
        server.remove("$DECOMPOSED.org")
        server.put("tea.org", "two")
        server.put("$COMPOSED.org", "agreed")
        assertEquals(emptyList<NameCollision>(), rig.sync().collisions)
        assertEquals("edited here", server.text("$COMPOSED.org"))
        assertEquals("two", rig.text("tea.org"))
        rig.restart()
        assertEquals(emptyList<NameCollision>(), rig.reconciler.collisions())
    }

    @Test
    fun `a deleted file whose name collides is not deleted on the server`() = runTest {
        rig.agreeOn("$COMPOSED.org", "agreed")
        rig.delete("$COMPOSED.org")
        rig.write("other.org", "x")
        server.put("$DECOMPOSED.org", "two")
        rig.sync()
        assertEquals("agreed", server.text("$COMPOSED.org"))
        assertEquals("two", server.text("$DECOMPOSED.org"))
    }

    @Test
    fun `twins on the device collide too`() {
        val files = FilesByName(listOf("$COMPOSED.org", "a.org", "$DECOMPOSED.org", "A.org")) { it }
        assertEquals(
            listOf(NameCollision(listOf("$DECOMPOSED.org", "$COMPOSED.org"), onServer = false)),
            files.collisions(onServer = false),
        )
    }

    @Test
    fun `names that differ only in case are two files`() = runTest {
        assumeCaseSensitiveDisk(tmp.root)
        server.put("Inbox.org", "upper")
        server.put("inbox.org", "lower")
        assertEquals(emptyList<NameCollision>(), rig.sync().collisions)
        assertEquals(mapOf("Inbox.org" to "upper", "inbox.org" to "lower"), rig.contents())

        rig.write("inbox.org", "lower, edited here")
        server.put("Inbox.org", "upper, edited there")
        rig.sync()
        val both = mapOf("Inbox.org" to "upper, edited there", "inbox.org" to "lower, edited here")
        assertEquals(both, rig.contents())
        assertEquals(both, server.contents())

        rig.delete("Inbox.org")
        rig.sync()
        assertEquals(mapOf("inbox.org" to "lower, edited here"), server.contents())
        assertFalse(Op.MOVE in server.writes.map { it.first })
    }
}
