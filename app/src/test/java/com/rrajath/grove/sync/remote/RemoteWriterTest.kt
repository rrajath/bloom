package com.rrajath.grove.sync.remote

import com.rrajath.grove.sync.remote.FakeRemoteBackend.Op
import com.rrajath.grove.sync.remote.RemoteWriter.Outcome
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RemoteWriterTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun rig(server: FakeRemoteBackend) = ReconcilerRig(tmp.newFolder(), server)

    private val servers
        get() = listOf(
            FakeRemoteBackend(honorsExpected = true),
            FakeRemoteBackend(honorsExpected = false),
            FakeRemoteBackend(honorsExpected = false, namesRevisionOnPut = false),
        )

    @Test
    fun `a server edit between listing and upload becomes a conflict`() = runTest {
        for (server in servers) {
            val rig = rig(server)
            rig.agreeOn("inbox.org", "old")
            rig.write("inbox.org", "mine")
            server.after = { op, _ -> if (op == Op.LIST) server.put("inbox.org", "theirs") }

            assertEquals(setOf("inbox.org"), rig.sync().conflicts)
            assertEquals("theirs", server.text("inbox.org"))
            assertEquals("mine", rig.text("inbox.org"))
            // The look before the write caught it, so no upload was even tried.
            assertTrue(server.writes.isEmpty())
        }
    }

    @Test
    fun `a server that honors the expected revision refuses an upload that lost the race`() = runTest {
        val server = FakeRemoteBackend(honorsExpected = true)
        val rig = rig(server)
        rig.agreeOn("inbox.org", "old")
        rig.write("inbox.org", "mine")
        server.before = { op, _ -> if (op == Op.PUT) server.put("inbox.org", "theirs") }

        assertEquals(setOf("inbox.org"), rig.sync().conflicts)
        assertEquals("theirs", server.text("inbox.org"))
        assertEquals("mine", rig.text("inbox.org"))
    }

    @Test
    fun `a file created on the server just before ours is not replaced`() = runTest {
        for (server in servers) {
            val rig = rig(server)
            rig.write("inbox.org", "mine")
            server.after = { op, _ -> if (op == Op.LIST) server.put("inbox.org", "theirs") }
            assertEquals(setOf("inbox.org"), rig.sync().conflicts)
            assertEquals("theirs", server.text("inbox.org"))
            assertEquals("mine", rig.text("inbox.org"))
        }
    }

    @Test
    fun `an edit landing right after our upload is reported and keeps both texts`() = runTest {
        for (server in servers) {
            val rig = rig(server)
            rig.agreeOn("inbox.org", "old")
            rig.write("inbox.org", "mine")
            server.after = { op, _ -> if (op == Op.PUT) server.put("inbox.org", "theirs") }
            assertEquals(setOf("inbox.org"), rig.sync().changedDuringWrite)

            // Had their revision been taken for ours, this pass would see nothing to do.
            server.after = { _, _ -> }
            assertEquals(setOf("inbox.org"), rig.sync().conflicts)
            assertEquals("theirs", server.text("inbox.org"))
            assertEquals("mine", rig.text("inbox.org"))
        }
    }

    @Test
    fun `an upload answered without a revision is read back once and then settled`() = runTest {
        val server = FakeRemoteBackend(namesRevisionOnPut = false)
        val rig = rig(server)
        rig.write("inbox.org", "mine")
        assertEquals(setOf("inbox.org"), rig.sync().changedOnServer)
        assertEquals(listOf("inbox.org"), server.gets)
        rig.sync()
        assertEquals(1, server.gets.size)
        assertEquals(1, server.writes.size)
    }

    // --- Moves, which no pass sends yet ---

    private suspend fun move(server: FakeRemoteBackend, from: String = "a.org", to: String = "b/c.org"): Outcome? =
        server.revision(from)!!.let { RemoteWriter(server).move(from, to, it, "text".byteInputStream().sha256()) }

    @Test
    fun `a move lands and is verified`() = runTest {
        for (keeps in listOf(true, false)) {
            val server = FakeRemoteBackend(keepsRevisionOnMove = keeps).apply { put("a.org", "text") }
            val done = move(server) as Outcome.Done
            assertEquals(mapOf("b/c.org" to "text"), server.contents())
            assertEquals(server.revision("b/c.org"), done.revision)
            assertEquals("reads back only when the revision proves nothing", if (keeps) 0 else 1, server.gets.size)
        }
    }

    @Test
    fun `a move of a file edited on the server is not sent`() = runTest {
        for (honors in listOf(true, false)) {
            val server = FakeRemoteBackend(honorsExpected = honors).apply { put("a.org", "text") }
            server.before = { op, _ -> if (op == Op.STAT && server.text("a.org") == "text") server.put("a.org", "theirs") }
            assertTrue(move(server) is Outcome.ServerMoved)
            assertEquals(mapOf("a.org" to "theirs"), server.contents())
        }
    }

    @Test
    fun `an edit swept along by a move is reported, not recorded as ours`() = runTest {
        val server = FakeRemoteBackend(honorsExpected = false).apply { put("a.org", "text") }
        server.before = { op, _ -> if (op == Op.MOVE) server.put("a.org", "theirs") }
        assertTrue(move(server) is Outcome.ChangedAfterWrite)
        assertEquals(mapOf("b/c.org" to "theirs"), server.contents())
    }

    @Test
    fun `a refused move or a taken name changes nothing`() = runTest {
        val refusing = FakeRemoteBackend(refusesMoves = true).apply { put("a.org", "text") }
        assertNull(move(refusing))
        assertEquals(mapOf("a.org" to "text"), refusing.contents())

        val taken = FakeRemoteBackend(honorsExpected = false).apply { put("a.org", "text"); put("b/c.org", "other") }
        assertNull(move(taken))
        assertEquals(mapOf("a.org" to "text", "b/c.org" to "other"), taken.contents())
    }
}
