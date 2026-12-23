package com.rrajath.grove.sync.remote

import com.rrajath.grove.sync.RemoteConflicts
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SyncStateTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `pending changes are the same after a restart`() = runTest {
        val rig = ReconcilerRig(tmp.root)
        for (name in listOf("edited.org", "deleted.org", "same.org")) rig.agreeOn(name, "old")
        rig.write("edited.org", "new")
        rig.write("created.org", "new")
        rig.delete("deleted.org")
        val expected = setOf("created.org", "deleted.org", "edited.org")
        assertEquals(expected, rig.reconciler.pendingChanges().keys)

        rig.restart()
        assertEquals(expected, rig.reconciler.pendingChanges().keys)

        rig.sync()
        assertEquals(mapOf("created.org" to "new", "edited.org" to "new", "same.org" to "old"), rig.server.contents())
        rig.restart()
        assertEquals(emptySet<String>(), rig.reconciler.pendingChanges().keys)
    }

    @Test
    fun `two vaults never share files or state`() = runTest {
        val a = ReconcilerRig(tmp.root, vaultId = "vault-a")
        val b = ReconcilerRig(tmp.root, vaultId = "vault-b")
        a.agreeOn("inbox.org", "from a")
        assertEquals(emptySet<String>(), b.reconciler.pendingChanges().keys)
        b.sync()
        assertEquals(emptyMap<String, String>(), b.contents())
        assertEquals(emptyMap<String, String>(), b.server.contents())

        b.agreeOn("inbox.org", "from b")
        a.restart()
        a.sync()
        assertEquals(mapOf("inbox.org" to "from a"), a.server.contents())
        assertEquals(mapOf("inbox.org" to "from a"), a.contents())
    }

    @Test
    fun `lost or damaged state runs a first sync that overwrites nothing`() = runTest {
        val damage = mapOf<String, (File) -> Unit>(
            "missing" to { it.delete() },
            "empty" to { it.writeText("") },
            "cut off" to { it.writeText(it.readText().dropLast(20)) },
            "not ours" to { it.writeText("[1, 2]") },
        )
        for ((name, spoil) in damage) {
            val rig = ReconcilerRig(tmp.newFolder())
            rig.agreeOn("same.org", "same")
            rig.agreeOn("here.org", "old")
            rig.agreeOn("there.org", "old")
            rig.agreeOn("gone-there.org", "kept")
            rig.write("here.org", "new here")
            rig.server.put("there.org", "new there")
            rig.server.remove("gone-there.org")
            spoil(File(rig.stateDir, "baselines.json"))
            rig.restart()

            assertEquals(name, setOf("here.org", "there.org"), rig.sync().conflicts)
            assertEquals(
                name,
                mapOf("same.org" to "same", "here.org" to "new here", "there.org" to "old", "gone-there.org" to "kept"),
                rig.contents().filterKeys { !RemoteConflicts.isConflictFile(it) },
            )
            assertEquals(
                name,
                mapOf("same.org" to "same", "here.org" to "old", "there.org" to "new there", "gone-there.org" to "kept"),
                rig.server.contents(),
            )
        }
    }

    @Test
    fun `a missing working copy is downloaded again, not deleted from the server`() = runTest {
        val rig = ReconcilerRig(tmp.root)
        rig.agreeOn("inbox.org", "text")
        rig.tree.deleteRecursively()
        rig.sync()
        assertEquals(mapOf("inbox.org" to "text"), rig.server.contents())
        assertEquals(mapOf("inbox.org" to "text"), rig.contents())
    }

    @Test
    fun `hashes are reused only for files that settled`() {
        val copy = WorkingCopy(tmp.newFolder("tree"))
        val note = File(tmp.root, "tree/n.org")
        val written = 1_000_000_000L
        fun edit(text: String) {
            note.writeText(text)
            assertTrue(note.setLastModified(written))
        }

        // Same time and size, so only the settle rule can tell these two apart.
        val fresh = LocalHashes(tmp.newFolder("s1"), copy) { written + 500 }
        edit("aaa")
        val first = fresh.hashOf("n.org")
        edit("bbb")
        assertNotEquals(first, fresh.hashOf("n.org"))

        val stateDir = tmp.newFolder("s2")
        val settled = LocalHashes(stateDir, copy) { written + 60_000 }
        edit("aaa")
        assertEquals(first, settled.hashOf("n.org"))
        settled.save(setOf("n.org"))
        edit("bbb")
        assertEquals("a restart reads the saved hashes, not the file", first, LocalHashes(stateDir, copy) { written + 60_000 }.hashOf("n.org"))
    }
}
