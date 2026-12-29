package com.rrajath.grove.sync.remote

import com.rrajath.grove.sync.remote.FakeRemoteBackend.Op
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * [Reconciler.uploadChanges]: a save goes up without a listing, and anything that can't be decided
 * without one ends as a whole pass would. [FaultInjectionTest] runs it in every scenario too.
 */
class UploadChangesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val rig by lazy { ReconcilerRig(tmp.root) }
    private val server get() = rig.server
    private val requests = mutableListOf<Pair<Op, String>>()
    private val lists get() = requests.count { it.first == Op.LIST }
    private val notes = (1..50).associate { "f$it/n.org" to "text $it" } + ("inbox.org" to "inbox")

    @Before
    fun agree() = runTest {
        notes.forEach { (path, text) -> rig.write(path, text) }
        rig.sync()
        server.writes.clear()
        server.before = { op, path -> requests += op to path }
    }

    private suspend fun upload(): ReconcileResult = rig.reconciler.uploadChanges().also {
        assertNull(it.error)
        assertEquals(emptyMap<String, Any>(), it.failed)
    }

    private fun assertBothHold(expected: Map<String, String>) {
        assertEquals(expected, rig.contents())
        assertEquals(expected, server.contents())
    }

    @Test
    fun `an edited note goes up with no listing, however many folders there are`() = runTest {
        rig.write("f7/n.org", "edited")
        assertEquals(setOf("f7/n.org"), upload().changedOnServer)
        assertEquals(listOf(Op.STAT, Op.PUT, Op.STAT).map { it to "f7/n.org" }, requests)
        assertBothHold(notes + ("f7/n.org" to "edited"))
        assertEquals(emptyMap<String, PendingChange>(), rig.reconciler.pendingChanges())

        rig.restart()
        requests.clear()
        upload()
        assertEquals("the upload was recorded", emptyList<Any>(), requests)
    }

    @Test
    fun `a new note in a known folder goes up with no listing`() = runTest {
        rig.write("f7/new.org", "new")
        rig.write("top.org", "top")
        upload()
        assertEquals(0, lists)
        assertBothHold(notes + ("f7/new.org" to "new") + ("top.org" to "top"))
    }

    @Test
    fun `a new note goes into the folder as the server spells it`() = runTest {
        server.put("cafe\u0301/a.org", "a") // From a Mac client.
        rig.sync()
        requests.clear()
        val folder = rig.contents().keys.single { it.endsWith("/a.org") }.substringBefore('/')
        rig.write("$folder/new.org", "new")
        upload()
        assertEquals(0, lists)
        assertEquals("new", server.text("cafe\u0301/new.org"))
    }

    @Test
    fun `what needs a listing gets a whole pass`() = runTest {
        val cases = mapOf<String, () -> Unit>(
            "a delete" to { rig.delete("f1/n.org") },
            "a rename" to { rig.delete("f2/n.org"); rig.write("f2/a.org", "text 2") }, // Comes before the old name.
            "a new folder" to { rig.write("new folder/n.org", "n") },
            "a name with two spellings" to { rig.write("caf\u00e9.org", "n") },
        )
        for ((what, change) in cases) {
            requests.clear()
            change()
            upload()
            assertTrue(what, lists > 0)
            assertEquals(what, rig.contents(), server.contents())
        }
        assertTrue("the rename is one move", Op.MOVE to "f2/n.org" in server.writes)
    }

    @Test
    fun `a new note the server already has under another spelling of its name is no second file`() = runTest {
        server.put("cafe\u0301.org", "there")
        rig.write("caf\u00e9.org", "here")
        assertEquals(setOf("caf\u00e9.org"), upload().conflicts)
        assertEquals("there", server.text("cafe\u0301.org"))
        assertNull(server.text("caf\u00e9.org"))
    }

    @Test
    fun `changed on the server between the save and the upload`() = runTest {
        rig.write("inbox.org", "typed here")
        server.put("inbox.org", "from the desktop")
        assertEquals(setOf("inbox.org"), upload().conflicts)
        assertEquals("typed here", rig.text("inbox.org"))
        assertEquals("from the desktop", server.text("inbox.org"))
        assertEquals(1, rig.contents().count { "bloom-conflict" in it.key && it.value == "from the desktop" })
    }

    @Test
    fun `changed on the server between the check and the write`() = runTest {
        for (honors in listOf(true, false)) {
            val rig = ReconcilerRig(tmp.newFolder(), FakeRemoteBackend(honorsExpected = honors))
            rig.agreeOn("inbox.org", "inbox")
            rig.write("inbox.org", "typed here")
            var isDone = false
            rig.server.after = { op, _ ->
                // Where nothing refuses the write, the other client's lands right after it instead.
                if (op == (if (honors) Op.STAT else Op.PUT) && !isDone) {
                    isDone = true
                    rig.server.put("inbox.org", "from the desktop")
                }
            }
            rig.reconciler.uploadChanges()
            rig.reconciler.uploadChanges()
            assertEquals("typed here", rig.text("inbox.org"))
            assertEquals("from the desktop", rig.server.text("inbox.org"))
            assertEquals(1, rig.contents().count { "bloom-conflict" in it.key && it.value == "from the desktop" })
        }
    }

    @Test
    fun `deleted on the server, edited here`() = runTest {
        rig.write("inbox.org", "edited")
        server.remove("inbox.org")
        upload()
        assertBothHold(notes + ("inbox.org" to "edited"))
    }

    @Test
    fun `saved again while the first text goes up`() = runTest {
        rig.write("inbox.org", "one")
        server.after = { op, _ -> if (op == Op.PUT) rig.write("inbox.org", "one two") }
        upload()
        server.after = { _, _ -> }
        assertEquals(mapOf("inbox.org" to PendingChange.EDITED), rig.reconciler.pendingChanges())
        upload()
        assertBothHold(notes + ("inbox.org" to "one two"))
    }

    @Test
    fun `nothing goes into an emptied server folder, and nothing here is deleted for it`() = runTest {
        // Few enough files that no mass delete question would stop it.
        val rig = ReconcilerRig(tmp.newFolder())
        rig.agreeOn("a.org", "a")
        rig.agreeOn("b.org", "b")
        rig.server.remove("a.org")
        rig.server.remove("b.org")
        rig.write("new.org", "new")
        repeat(2) { assertTrue(rig.reconciler.uploadChanges().error is SuspectListingException) }
        assertTrue(rig.reconciler.reconcile().error is SuspectListingException)
        assertEquals(mapOf("a.org" to "a", "b.org" to "b", "new.org" to "new"), rig.contents())
        assertEquals(emptyMap<String, String>(), rig.server.contents())
    }

    @Test
    fun `an open conflict stays off the server and doesn't slow down other saves`() = runTest {
        rig.write("inbox.org", "typed here")
        server.put("inbox.org", "from the desktop")
        rig.sync()
        requests.clear()

        rig.write("inbox.org", "typed more")
        rig.write("f7/n.org", "edited")
        assertEquals(setOf("inbox.org"), upload().conflicts)
        assertEquals(0, lists)
        assertEquals("from the desktop", server.text("inbox.org"))
        assertEquals("edited", server.text("f7/n.org"))

        rig.delete(rig.contents().keys.single { "bloom-conflict" in it })
        upload()
        assertEquals("typed more", server.text("inbox.org"))
    }

    @Test
    fun `an edit of a note whose name collides on the server stays here`() = runTest {
        server.put("caf\u00e9.org", "one")
        rig.sync()
        server.put("cafe\u0301.org", "two")
        rig.reconciler.reconcile()
        rig.write(rig.contents().keys.single { it.startsWith("caf") }, "edited")
        assertEquals(1, upload().collisions.size)
        assertEquals("one", server.text("caf\u00e9.org"))
        assertEquals("two", server.text("cafe\u0301.org"))
    }

    @Test
    fun `the login is forgotten before the first request of either kind of pass`() = runTest {
        val events = mutableListOf<String>()
        val backend = object : RemoteBackend by server {
            override fun onPassStart() { events += "start" }
            override suspend fun stat(path: String) = server.stat(path).also { events += "request" }
            override suspend fun listFolder(dir: String) = server.listFolder(dir).also { events += "request" }
        }
        val reconciler = rig.newReconciler(backend)
        rig.write("inbox.org", "edited")
        reconciler.uploadChanges()
        assertEquals(listOf("start", "request"), events.take(2))
        events.clear()
        reconciler.reconcile()
        assertEquals(listOf("start", "request"), events.take(2))
    }

    @Test
    fun `before a first sync got through, everything is compared`() = runTest {
        val rig = ReconcilerRig(tmp.newFolder())
        rig.write("a.org", "here")
        rig.server.put("a.org", "there")
        rig.server.put("b.org", "b")
        assertEquals(setOf("a.org"), rig.reconciler.uploadChanges().conflicts)
        assertEquals("b", rig.text("b.org"))
        assertEquals("there", rig.server.text("a.org"))
    }

    @Test
    fun `a first sync that was cut off goes on with the next save`() = runTest {
        val rig = ReconcilerRig(tmp.newFolder())
        listOf("a.org", "b.org", "c.org").forEach { rig.server.put(it, it) }
        rig.server.before = { op, path -> if (op == Op.GET && path == "b.org") throw java.io.IOException("lost") }
        assertEquals("lost", rig.reconciler.reconcile().error?.message)
        assertEquals(setOf("a.org"), rig.contents().keys)
        rig.server.before = { _, _ -> }
        rig.restart()
        rig.write("a.org", "edited")
        rig.reconciler.uploadChanges()
        assertEquals(mapOf("a.org" to "edited", "b.org" to "b.org", "c.org" to "c.org"), rig.contents())
        assertEquals(rig.contents(), rig.server.contents())
    }

    @Test
    fun `a missing working copy empties nothing on the server`() = runTest {
        rig.tree.deleteRecursively()
        upload()
        assertBothHold(notes)
    }

    @Test
    fun `the last sync time is only moved by a pass that looked at the server`() = runTest {
        val before = rig.reconciler.lastSyncedAt()
        rig.write("inbox.org", "edited")
        upload()
        assertEquals(before, rig.reconciler.lastSyncedAt())
    }
}
