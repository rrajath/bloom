package com.rrajath.grove.sync.remote

import com.rrajath.grove.sync.remote.FakeRemoteBackend.Op
import com.rrajath.grove.vault.JvmFileStore
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Renames and moves are made through [Vault] and its store, as the app makes them. */
class RenameTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private suspend fun eachServer(
        servers: List<FakeRemoteBackend> = listOf(
            FakeRemoteBackend(),
            FakeRemoteBackend(honorsExpected = false),
            FakeRemoteBackend(keepsRevisionOnMove = true),
        ),
        block: suspend (ReconcilerRig) -> Unit,
    ) {
        for (server in servers) {
            val rig = ReconcilerRig(tmp.newFolder(), server)
            rig.agreeOn("other.org", "x") // An emptied server is an error, not a delete.
            block(rig)
        }
    }

    private fun vault(rig: ReconcilerRig) = Vault(JvmFileStore(rig.tree))
    private fun ReconcilerRig.ops() = server.writes.map { it.first }

    private fun assertBothHold(rig: ReconcilerRig, vararg files: Pair<String, String>) {
        val all = mapOf("other.org" to "x", *files)
        assertEquals(all, rig.contents())
        assertEquals(all, rig.server.contents())
    }

    /** Nothing is left to do, and nothing gets done again. */
    private suspend fun assertSettled(rig: ReconcilerRig) {
        assertEquals(emptyMap<String, Any>(), rig.reconciler.pendingChanges())
        rig.server.writes.clear()
        rig.sync()
        assertEquals(emptyList<Any>(), rig.server.writes)
    }

    @Test
    fun `a renamed note is moved, not uploaded`() = runTest {
        eachServer { rig ->
            rig.agreeOn("draft.org", "text")
            assertTrue(vault(rig).renameNotebook("draft.org", "essay"))
            rig.restart()
            rig.sync()
            assertBothHold(rig, "essay.org" to "text")
            assertEquals(listOf(Op.MOVE to "draft.org"), rig.server.writes)
            assertSettled(rig)
        }
    }

    @Test
    fun `a renamed folder is moved file by file`() = runTest {
        eachServer { rig ->
            rig.agreeOn("old/a.org", "a")
            rig.agreeOn("old/sub/b.org", "b")
            assertEquals("new", vault(rig).renameFolder("old", "new"))
            rig.sync()
            assertBothHold(rig, "new/a.org" to "a", "new/sub/b.org" to "b")
            assertEquals(listOf(Op.MOVE, Op.MOVE), rig.ops())
            assertSettled(rig)
        }
    }

    @Test
    fun `a refile moves the attachment folder without uploading it again`() = runTest {
        eachServer { rig ->
            rig.agreeOn("a/notes.org", "* Trip\n")
            rig.agreeOn("b/log.org", "")
            rig.agreeOn("a/data/3f/uuid/one.jpg", "jpeg 1")
            rig.agreeOn("a/data/3f/uuid/two.jpg", "jpeg 2")
            // What a refile does: rewrite both files, then move the entry's folder.
            rig.write("a/notes.org", "")
            rig.write("b/log.org", "* Trip\n")
            assertTrue(JvmFileStore(rig.tree).moveDir("a/data/3f/uuid", "b/data/3f"))
            rig.sync()
            assertBothHold(
                rig, "a/notes.org" to "", "b/log.org" to "* Trip\n",
                "b/data/3f/uuid/one.jpg" to "jpeg 1", "b/data/3f/uuid/two.jpg" to "jpeg 2",
            )
            assertEquals(
                setOf(
                    Op.PUT to "a/notes.org", Op.PUT to "b/log.org",
                    Op.MOVE to "a/data/3f/uuid/one.jpg", Op.MOVE to "a/data/3f/uuid/two.jpg",
                ),
                rig.server.writes.toSet(),
            )
            assertSettled(rig)
        }
    }

    @Test
    fun `a refused move uploads the new name before it deletes the old`() = runTest {
        eachServer(listOf(FakeRemoteBackend(refusesMoves = true))) { rig ->
            rig.agreeOn("draft.org", "text")
            vault(rig).renameNotebook("draft.org", "essay")
            rig.sync()
            assertBothHold(rig, "essay.org" to "text")
            assertEquals(listOf(Op.MOVE, Op.PUT, Op.DELETE), rig.ops())
            assertSettled(rig)
        }
    }

    @Test
    fun `a move that fails with an error falls back too`() = runTest {
        eachServer { rig ->
            rig.agreeOn("draft.org", "text")
            vault(rig).renameNotebook("draft.org", "essay")
            rig.server.before = { op, _ -> if (op == Op.MOVE) throw RemoteFileException("no") }
            rig.sync()
            assertBothHold(rig, "essay.org" to "text")
            assertSettled(rig)
        }
    }

    @Test
    fun `the old name stays on the server when its new one can't be uploaded`() = runTest {
        eachServer(listOf(FakeRemoteBackend(refusesMoves = true))) { rig ->
            rig.agreeOn("draft.org", "text")
            vault(rig).renameNotebook("draft.org", "essay")
            rig.server.before = { op, _ -> if (op == Op.PUT) throw RemoteFileException("no") }
            assertEquals(setOf("essay.org"), rig.reconciler.reconcile().failed.keys)
            assertEquals("text", rig.server.text("draft.org"))

            rig.server.before = { _, _ -> }
            rig.sync()
            assertBothHold(rig, "essay.org" to "text")
        }
    }

    @Test
    fun `files with equal content are not guessed about`() = runTest {
        eachServer { rig ->
            rig.agreeOn("old/a.org", "same")
            rig.agreeOn("old/b.org", "same")
            vault(rig).renameFolder("old", "new")
            rig.sync()
            assertBothHold(rig, "new/a.org" to "same", "new/b.org" to "same")
            assertEquals(listOf(Op.PUT, Op.PUT, Op.DELETE, Op.DELETE), rig.ops())
            assertSettled(rig)
        }
    }

    @Test
    fun `one old file and two new ones, or two and one, are not guessed about either`() = runTest {
        eachServer { rig ->
            rig.agreeOn("old.org", "same")
            vault(rig).renameNotebook("old.org", "new1")
            rig.write("new2.org", "same")
            rig.sync()
            assertBothHold(rig, "new1.org" to "same", "new2.org" to "same")
            assertEquals(listOf(Op.PUT, Op.PUT, Op.DELETE), rig.ops())

            rig.server.writes.clear()
            rig.delete("new1.org")
            vault(rig).renameNotebook("new2.org", "last")
            rig.sync()
            assertBothHold(rig, "last.org" to "same")
            assertEquals(listOf(Op.PUT, Op.DELETE, Op.DELETE), rig.ops())
        }
    }

    @Test
    fun `renamed here, edited on the server`() = runTest {
        eachServer { rig ->
            rig.agreeOn("draft.org", "text")
            vault(rig).renameNotebook("draft.org", "essay")
            rig.server.put("draft.org", "edited there")
            rig.sync()
            assertBothHold(rig, "essay.org" to "text", "draft.org" to "edited there")
            assertSettled(rig)
        }
    }

    @Test
    fun `renamed here, edited on the server after the listing`() = runTest {
        eachServer { rig ->
            rig.agreeOn("draft.org", "text")
            vault(rig).renameNotebook("draft.org", "essay")
            var edited = false
            rig.server.after = { op, _ ->
                if (op == Op.LIST && !edited) {
                    edited = true
                    rig.server.put("draft.org", "edited there")
                }
            }
            rig.sync()
            assertBothHold(rig, "essay.org" to "text", "draft.org" to "edited there")
            assertSettled(rig)
        }
    }

    @Test
    fun `an edit swept along by the move arrives under the new name`() = runTest {
        eachServer(listOf(FakeRemoteBackend(honorsExpected = false))) { rig ->
            rig.agreeOn("draft.org", "text")
            vault(rig).renameNotebook("draft.org", "essay")
            rig.server.before = { op, _ -> if (op == Op.MOVE) rig.server.put("draft.org", "edited there") }
            assertEquals(setOf("essay.org"), rig.sync().changedDuringWrite)
            rig.server.before = { _, _ -> }
            rig.sync()
            assertBothHold(rig, "essay.org" to "edited there")
        }
    }

    @Test
    fun `renamed on the server`() = runTest {
        eachServer { rig ->
            rig.agreeOn("draft.org", "text")
            rig.server.remove("draft.org")
            rig.server.put("essay.org", "text")
            rig.sync()
            assertBothHold(rig, "essay.org" to "text")
        }
    }

    @Test
    fun `renamed on the server, edited here`() = runTest {
        eachServer { rig ->
            rig.agreeOn("draft.org", "text")
            rig.write("draft.org", "edited here")
            rig.server.remove("draft.org")
            rig.server.put("essay.org", "text")
            rig.sync()
            assertBothHold(rig, "essay.org" to "text", "draft.org" to "edited here")
        }
    }

    @Test
    fun `renamed and edited here is an upload and a delete`() = runTest {
        eachServer { rig ->
            rig.agreeOn("draft.org", "text")
            vault(rig).renameNotebook("draft.org", "essay")
            rig.write("essay.org", "text, edited")
            rig.sync()
            assertBothHold(rig, "essay.org" to "text, edited")
            assertEquals(listOf(Op.PUT, Op.DELETE), rig.ops())
        }
    }

    @Test
    fun `renamed again or edited while the move is on its way`() = runTest {
        eachServer { rig ->
            rig.agreeOn("draft.org", "text")
            vault(rig).renameNotebook("draft.org", "essay")
            rig.server.before = { op, _ ->
                if (op == Op.MOVE) {
                    vault(rig).renameNotebook("essay.org", "final")
                    rig.write("draft.org", "a new draft")
                }
            }
            rig.sync()
            rig.server.before = { _, _ -> }
            rig.sync()
            assertBothHold(rig, "final.org" to "text", "draft.org" to "a new draft")
        }
    }

    @Test
    fun `a change of case never deletes the note, even where the server ignores case`() = runTest {
        assumeCaseSensitiveDisk(tmp.root)
        // Both directions: which name sorts first decides which one is handled first.
        for ((old, new) in listOf("Work" to "work", "work" to "Work")) {
            for (twins in listOf(false, true)) {
                eachServer(listOf(FakeRemoteBackend(), FakeRemoteBackend(ignoresCase = true))) { rig ->
                    rig.agreeOn("$old/a.org", "text")
                    if (twins) rig.agreeOn("$old/b.org", "text") // Equal content: no move is possible.
                    for (name in listOf("a", "b").take(if (twins) 2 else 1)) rig.delete("$old/$name.org")
                    check(rig.tree.resolve(old).delete())
                    for (name in listOf("a", "b").take(if (twins) 2 else 1)) rig.write("$new/$name.org", "text")
                    repeat(3) { rig.sync() }
                    val expected = listOf("a", "b").take(if (twins) 2 else 1).map { "$new/$it.org" to "text" }
                    assertBothHold(rig, *expected.toTypedArray())
                }
            }
        }
    }
}
