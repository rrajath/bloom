package com.rrajath.grove.sync.remote

import com.rrajath.grove.sync.remote.FakeRemoteBackend.Op
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes

/** What a pass writes down about its downloads: enough to go on from, and without doing work twice. */
class DownloadBookkeepingTest {

    @get:Rule
    val tmp = TemporaryFolder()

    /** The only download on its way, once the server has sent all of it. */
    private fun ReconcilerRig.arrived(): File = File(tree, ".bloom-sync").listFiles()!!.single()

    @Test
    fun `a long first sync saves often enough, but not all baselines every time`() = runTest {
        val rig = ReconcilerRig(tmp.newFolder())
        val count = 2_000
        repeat(count) { rig.server.put("n%04d.org".format(it), "note $it") }
        val baselines = File(rig.stateDir, "baselines.json")
        val killed = tmp.newFolder()
        val killedAt = 1_500
        var lastFile: Any? = null
        var bytesWritten = 0L
        // Every save replaces the file, and a step saves at most once.
        fun look() {
            if (!baselines.exists()) return
            val now = Files.readAttributes(baselines.toPath(), BasicFileAttributes::class.java)
            if (now.fileKey() != lastFile) bytesWritten += now.size()
            lastFile = now.fileKey()
        }
        val result = rig.reconciler.reconcile { progress ->
            look()
            if (progress.done == killedAt) rig.filesDir.copyRecursively(killed) // All that a killed process leaves.
        }
        look()
        assertEquals(null, result.error)
        assertEquals(rig.server.contents(), rig.contents())
        val times = bytesWritten.toDouble() / baselines.length()
        assertTrue("wrote the baselines $times times over", times in 2.0..12.0)

        rig.server.gets.clear()
        val next = ReconcilerRig(killed, rig.server)
        assertEquals(emptySet<String>(), next.sync().conflicts)
        assertEquals(rig.server.contents(), next.contents())
        assertEquals(baselines.readText(), File(next.stateDir, "baselines.json").readText())
        val again = rig.server.gets.size - (count - killedAt)
        assertTrue("$again files were downloaded again", again in 0..killedAt / 10)
    }

    @Test
    fun `downloaded files are not read again, not even after a restart`() = runTest {
        val rig = ReconcilerRig(tmp.newFolder())
        rig.agreeOn("old.org", "old")
        // Last edited a while ago, as nearly every file is when a new version of it arrives.
        assertTrue(File(rig.tree, "old.org").setLastModified(System.currentTimeMillis() - 60_000))
        rig.server.put("old.org", "new")
        repeat(20) { rig.server.put("dir/n$it.org", "note $it") }
        rig.sync()

        // Other text under the same time and size: only reading the files would show it.
        for (path in rig.contents().keys) File(rig.tree, path).run {
            val time = lastModified()
            writeText("x".repeat(length().toInt()))
            assertTrue(setLastModified(time))
        }
        assertEquals(emptyMap<String, Any>(), rig.reconciler.pendingChanges())
        rig.restart()
        assertEquals(emptyMap<String, Any>(), rig.reconciler.pendingChanges())
    }

    @Test
    fun `an edit of the same size in the same clock tick as the download is found`() = runTest {
        val rig = ReconcilerRig(tmp.newFolder())
        rig.server.put("n.org", "aaa")
        var tick = 0L
        rig.server.after = { op, _ -> if (op == Op.GET) tick = rig.arrived().lastModified() }
        rig.sync()
        rig.write("n.org", "bbb")
        assertTrue(File(rig.tree, "n.org").setLastModified(tick))

        assertEquals(mapOf("n.org" to PendingChange.EDITED), rig.reconciler.pendingChanges())
        rig.restart()
        rig.sync()
        assertEquals("bbb", rig.server.text("n.org"))
    }

    @Test
    fun `a download never gets the time of the version it replaces`() = runTest {
        val rig = ReconcilerRig(tmp.newFolder())
        rig.agreeOn("n.org", "aaa")
        rig.server.put("n.org", "bbb")
        val note = File(rig.tree, "n.org")
        var before = 0L
        rig.server.after = { op, _ ->
            if (op == Op.GET) {
                before = rig.arrived().lastModified() - SETTLE_MS
                assertTrue(note.setLastModified(before))
            }
        }
        rig.sync()
        assertEquals("bbb", note.readText())
        // The index knows a version by its time and size, and would keep showing the old text.
        assertNotEquals(before, note.lastModified())
        assertEquals(emptyMap<String, Any>(), rig.reconciler.pendingChanges())
    }
}
