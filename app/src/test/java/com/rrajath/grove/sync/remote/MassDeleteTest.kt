package com.rrajath.grove.sync.remote

import com.rrajath.grove.sync.remote.FakeRemoteBackend.Op
import com.rrajath.grove.sync.remote.HeldDeletesAnswer.Choice
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

/** Many deletes from the server at once wait for the user; everything else goes on. */
class MassDeleteTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun name(i: Int) = "n%03d.org".format(i)

    private suspend fun rigWith(notes: Int): ReconcilerRig = ReconcilerRig(tmp.newFolder()).apply {
        repeat(notes) { write(name(it), "text $it") }
        sync()
    }

    private fun ReconcilerRig.removeOnServer(range: IntRange): Set<String> =
        range.map(::name).onEach(server::remove).toSet()

    @Test
    fun `the pause starts at 10 files and a quarter of the vault`() = runTest {
        data class Case(val notes: Int, val deleted: Int, val held: Boolean)
        val cases = listOf(
            Case(40, 10, held = true), // exactly both limits
            Case(40, 9, held = false),
            Case(41, 10, held = false), // 24.4%
            Case(12, 9, held = false), // most of a small vault, but few files
            Case(12, 10, held = true),
            Case(100, 24, held = false),
            Case(100, 25, held = true),
            Case(40, 30, held = true),
        )
        for (case in cases) {
            val rig = rigWith(case.notes)
            val gone = rig.removeOnServer(0 until case.deleted)

            val result = rig.sync()

            assertEquals("$case", if (case.held) gone else emptySet<String>(), result.heldDeletes)
            assertEquals("$case", if (case.held) case.notes else case.notes - case.deleted, rig.contents().size)
            assertEquals("$case", case.notes - case.deleted, rig.server.contents().size)
        }
    }

    @Test
    fun `files already deleted here don't make the vault look bigger`() = runTest {
        val rig = rigWith(100)
        (50 until 100).forEach { rig.delete(name(it)) }
        // 13 of the 50 notes left here, though only 13 of 100 baselines.
        val gone = rig.removeOnServer(0 until 13)
        assertEquals(gone, rig.sync().heldDeletes)
        assertEquals(50, rig.contents().size)
    }

    @Test
    fun `other changes still apply while deletes wait`() = runTest {
        val rig = rigWith(40)
        val gone = rig.removeOnServer(0 until 30)
        rig.server.put(name(35), "edited there")
        rig.server.put("new-there.org", "new there")
        rig.write(name(36), "edited here")
        rig.write(name(3), "edited here, deleted there")
        rig.delete(name(37))

        assertEquals(gone - name(3), rig.sync().heldDeletes)

        for (side in listOf(rig.contents(), rig.server.contents())) {
            assertEquals("edited there", side[name(35)])
            assertEquals("new there", side["new-there.org"])
            assertEquals("edited here", side[name(36)])
            assertEquals("edited here, deleted there", side[name(3)])
            assertTrue(name(37) !in side)
        }
        assertEquals("text 0", rig.text(name(0)))
    }

    @Test
    fun `held deletes stay held after a restart and when the vault grows`() = runTest {
        val rig = rigWith(40)
        val gone = rig.removeOnServer(0 until 10)
        rig.write("new.org", "x") // The next pass counts 41 notes, which puts 10 under a quarter.
        assertEquals(gone, rig.sync().heldDeletes)

        rig.restart()
        assertEquals(gone, rig.reconciler.heldDeletes())
        assertEquals(gone, rig.sync().heldDeletes)

        // Answering for some by hand doesn't answer for the rest, and a late delete joins them.
        rig.delete(name(0))
        rig.write(name(1), "edited")
        rig.server.remove(name(20))
        val open = gone - name(0) - name(1) + name(20)
        assertEquals(open, rig.sync().heldDeletes)
        assertTrue(rig.contents().keys.containsAll(open))
    }

    @Test
    fun `a file that comes back on the server is no longer held`() = runTest {
        val rig = rigWith(40)
        val revisions = (0 until 10).associate { name(it) to rig.server.revision(name(it)) }
        val hidden = HashSet(revisions.keys)
        // The same files at the same revisions, as after a restore on the server.
        val backend = object : RemoteBackend by rig.server {
            override suspend fun listFolder(dir: String) = rig.server.listFolder(dir).filter { it.path !in hidden }
        }
        val reconciler = rig.newReconciler(backend)
        assertEquals(hidden, reconciler.reconcile().heldDeletes)
        hidden.clear()
        assertEquals(emptySet<String>(), reconciler.reconcile().heldDeletes)
        assertEquals(emptySet<String>(), reconciler.heldDeletes())
        // Had the mark stayed, this single delete would wait too.
        rig.server.remove(name(0))
        assertEquals(emptySet<String>(), reconciler.reconcile().heldDeletes)
        assertEquals(null, rig.text(name(0)))
    }

    @Test
    fun `confirming deletes what was shown and nothing else`() = runTest {
        val rig = rigWith(40)
        val shown = rig.removeOnServer(0 until 30)
        rig.sync()
        rig.write(name(5), "edited after the question")
        rig.server.put("other.org", "x")
        rig.removeOnServer(30..39)

        val result = rig.reconciler.reconcile(HeldDeletesAnswer(shown, Choice.DELETE_HERE))

        assertEquals(null, result.error)
        assertEquals(shown - name(5), result.changedHere - "other.org")
        assertEquals("edited after the question", rig.text(name(5)))
        assertEquals("edited after the question", rig.server.text(name(5)))
        assertEquals("ten more were deleted since, and nobody was asked about those", (30..39).map(::name).toSet(), result.heldDeletes)
        assertTrue(rig.contents().keys.containsAll(result.heldDeletes))
    }

    @Test
    fun `restoring uploads the files again`() = runTest {
        val rig = rigWith(40)
        val before = rig.contents()
        val shown = rig.removeOnServer(0 until 30)
        rig.sync()

        val result = rig.reconciler.reconcile(HeldDeletesAnswer(shown, Choice.RESTORE_TO_SERVER))

        assertEquals(shown, result.changedOnServer)
        assertEquals(before, rig.contents())
        assertEquals(before, rig.server.contents())
        assertEquals(emptySet<String>(), rig.sync().heldDeletes)
    }

    @Test
    fun `a restore that is cut off never turns into a delete`() = runTest {
        val rig = rigWith(40)
        val before = rig.contents()
        val shown = rig.removeOnServer(0 until 30)
        rig.sync()
        // 25 go up, then the connection drops. The 5 left are few enough to be deleted unasked.
        rig.server.before = { op, path -> if (op == Op.PUT && path == name(25)) throw IOException("connection lost") }
        rig.reconciler.reconcile(HeldDeletesAnswer(shown, Choice.RESTORE_TO_SERVER))
        rig.server.before = { _, _ -> }
        rig.restart()

        rig.sync()
        assertEquals(before, rig.contents())
        assertEquals(before, rig.server.contents())
    }

    @Test
    fun `the limits set in the developer menu apply to the next pass`() = runTest {
        val rig = rigWith(12)
        val before = massDeleteLimits.value
        massDeleteLimits.value = MassDeleteLimits(minFiles = 3, minPercent = 25)
        try {
            val gone = rig.removeOnServer(0 until 3)
            assertEquals(gone, rig.sync().heldDeletes)
        } finally {
            massDeleteLimits.value = before
        }
    }
}
