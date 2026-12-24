package com.rrajath.grove.sync.remote

import com.rrajath.grove.sync.remote.FakeRemoteBackend.Op
import com.rrajath.grove.vault.JvmFileStore
import com.rrajath.grove.vault.VaultBackend
import com.rrajath.grove.vault.VaultConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** Moves of a whole vault, asserted on the bytes each side holds afterwards. */
class VaultMoverTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private val rig by lazy { MoverRig(tmp.root, scope, Dispatchers.Unconfined) }
    private val mover get() = rig.mover

    @After
    fun tearDown() = scope.cancel()

    private suspend fun moveOnto(onProgress: (CopyProgress) -> Unit = {}): ReconcileResult {
        mover.moveOnto(rig.account, onProgress)
        rig.settle()
        return rig.sync()
    }

    // --- Onto a server

    @Test
    fun `a vault moves onto an empty server whole, and its folder stays as it was`() = runBlocking {
        for (i in 1..300) rig.write(rig.folder, "n$i.org", "* Note $i\n")
        rig.write(rig.folder, "data/3F/photo.jpg", "jpg")
        rig.write(rig.folder, ".orgzlyignore", "n1.org")
        rig.write(rig.folder, ".stfolder/marker", "x")
        File(rig.folder, "n1.org").setLastModified(1_600_000_000_000)
        val before = rig.contents(rig.folder)

        moveOnto()

        assertEquals(before - ".stfolder/marker", rig.server.contents())
        assertEquals(before - ".stfolder/marker", rig.contents(rig.tree))
        assertEquals(before, rig.contents(rig.folder))
        assertEquals(VaultConfig("v1", "WebDAV", VaultBackend.Remote("webdav")), rig.config)
        assertEquals(1_600_000_000_000, File(rig.tree, "n1.org").lastModified())
        assertEquals(emptyMap<String, PendingChange>(), mover.pendingChanges())
    }

    @Test
    fun `the first sync with files on both sides overwrites neither`() = runBlocking {
        rig.write(rig.folder, "same.org", "same")
        rig.write(rig.folder, "here.org", "here")
        rig.write(rig.folder, "inbox.org", "* Device\n")
        rig.server.put("same.org", "same")
        rig.server.put("there.org", "there")
        rig.server.put("inbox.org", "* Server\n")
        assertEquals(MoveOnSummary(onlyHere = 1, onlyOnServer = 1, onBoth = 2), mover.summary(rig.account))
        assertEquals(emptyList<Any>(), rig.server.writes)

        val result = moveOnto()

        assertEquals(setOf("inbox.org"), result.conflicts)
        assertEquals("* Server\n", rig.server.text("inbox.org"))
        assertEquals(listOf(Op.PUT to "here.org"), rig.server.writes)
        val here = rig.contents(rig.tree)
        assertEquals("* Device\n", here["inbox.org"])
        assertEquals("* Server\n", here.entries.single { "bloom-conflict" in it.key }.value)
        assertEquals("there", here["there.org"])
        assertEquals("same", here["same.org"])
    }

    @Test
    fun `an edit made while the folder is copied is in the vault afterwards`() = runBlocking {
        rig.write(rig.folder, "a.org", "old")
        rig.write(rig.folder, "z.org", "z")
        moveOnto { if (it.path == "z.org") rig.write(rig.folder, "a.org", "edited meanwhile") }
        assertEquals("edited meanwhile", rig.server.text("a.org"))
    }

    @Test
    fun `a save that waited for the lock during the switch reaches the new vault`() = runBlocking {
        rig.write(rig.folder, "a.org", "old")
        val folder = rig.vaultOf(rig.config!!)
        val hold = CompletableDeferred<Unit>()
        launch(Dispatchers.Unconfined) { folder.withWriteLock { hold.await() } }
        val move = async(Dispatchers.Unconfined) { mover.moveOnto(rig.account) {} }
        val save = launch(Dispatchers.Unconfined) { folder.withWriteLock { rig.write(rig.folder, "a.org", "late save") } }
        hold.complete(Unit)
        save.join()
        move.await()
        assertEquals("late save", rig.contents(rig.tree)["a.org"])
    }

    @Test
    fun `what an earlier time on the server left behind deletes nothing there`() = runBlocking {
        rig.startOnServer("kept.org" to "kept", "other.org" to "other")
        rig.syncs.open(null)
        rig.config = VaultConfig("v1", "folder", VaultBackend.Local(rig.folder.path))
        File(rig.tree, "kept.org").delete() // Clearing it away was cut short; to that state this is a delete.
        rig.write(rig.folder, "new.org", "new")

        moveOnto()

        val all = mapOf("kept.org" to "kept", "other.org" to "other", "new.org" to "new")
        assertEquals(all, rig.server.contents())
        assertEquals(all, rig.contents(rig.tree))
    }

    @Test
    fun `a failed or cancelled copy leaves the vault in its folder`() = runBlocking {
        rig.write(rig.folder, "a.org", "a")
        rig.write(rig.folder, "b.org", "b")
        val before = rig.config
        for (stop in listOf<() -> Unit>({ throw IOException("full") }, { throw kotlinx.coroutines.CancellationException() })) {
            val end = runCatching { mover.moveOnto(rig.account) { if (it.path == "b.org") stop() } }
            assertTrue(end.isFailure)
            assertEquals(before, rig.config)
            assertFalse(rig.vaultData.exists())
            assertEquals(mapOf("a.org" to "a", "b.org" to "b"), rig.contents(rig.folder))
        }
        assertEquals(emptyMap<String, String>(), rig.server.contents())
    }

    // --- Off it

    private suspend fun moveOff(
        onDifferent: OnDifferent = OnDifferent.KEEP_BOTH, onProgress: (CopyProgress) -> Unit = {},
    ) = mover.moveOff(rig.otherFolder.path).run {
        questions()
        move(onDifferent, emptySet(), onProgress)
    }

    @Test
    fun `moving off takes attachments and changes the server never got, and leaves nothing behind`() = runBlocking {
        rig.startOnServer("a.org" to "a", "b.org" to "b", "data/3F/x.jpg" to "jpg", "skip/me.org" to "ignored")
        rig.write(rig.tree, "a.org", "edited offline")
        rig.write(rig.tree, "new.org", "new offline")
        assertEquals(
            mapOf("a.org" to PendingChange.EDITED, "new.org" to PendingChange.NEW), mover.pendingChanges(),
        )
        val all = rig.contents(rig.tree)
        val server = rig.server.contents()

        moveOff()
        rig.settle()

        assertEquals(all, rig.contents(rig.otherFolder))
        assertEquals("edited offline", all["a.org"])
        assertEquals(VaultConfig("v1", "", VaultBackend.Local(rig.otherFolder.path)).id, rig.config!!.id)
        assertEquals(VaultBackend.Local(rig.otherFolder.path), rig.config!!.backend)
        assertFalse(rig.vaultData.exists())
        assertNull(rig.syncs.current.value)
        assertEquals(server, rig.server.contents())
    }

    @Test
    fun `an unresolved conflict stops the move before anything is copied`() = runBlocking {
        rig.startOnServer("inbox.org" to "* Base\n")
        rig.write(rig.tree, "inbox.org", "* Device\n")
        rig.server.put("inbox.org", "* Server\n")
        rig.sync()
        assertEquals(listOf("inbox.org"), mover.conflicts())

        val failure = runCatching { moveOff() }.exceptionOrNull()

        assertEquals(listOf("inbox.org"), (failure as UnresolvedConflictsException).notes)
        assertEquals(emptyMap<String, String>(), rig.contents(rig.otherFolder))
        assertTrue(rig.config!!.backend is VaultBackend.Remote)
        assertTrue(rig.syncs.current.value != null)
    }

    @Test
    fun `a conflict that a sync finds during the copy keeps the vault on the server`() = runBlocking {
        rig.startOnServer("inbox.org" to "* Base\n")
        val copyName = "inbox.bloom-conflict-20261224-101112.org"
        val failure = runCatching {
            moveOff { rig.write(rig.tree, copyName, "* Server\n") }
        }.exceptionOrNull()
        assertTrue("$failure", failure is UnresolvedConflictsException)
        assertTrue(rig.config!!.backend is VaultBackend.Remote)
        assertEquals("* Base\n", rig.contents(rig.tree)["inbox.org"])
        assertTrue("sync goes on", rig.syncs.current.value != null)
    }

    @Test
    fun `an edit during the copy and a save that waited for the lock both arrive`() = runBlocking {
        rig.startOnServer("a.org" to "a", "b.org" to "b", "z.org" to "z")
        val old = rig.vaultOf(rig.config!!)
        val hold = CompletableDeferred<Unit>()
        launch(Dispatchers.Unconfined) { old.withWriteLock { hold.await() } }
        val move = async(Dispatchers.Unconfined) {
            moveOff { if (it.path == "z.org") rig.write(rig.tree, "a.org", "during") }
        }
        val save = launch(Dispatchers.Unconfined) { old.withWriteLock { rig.write(rig.tree, "b.org", "late save") } }
        hold.complete(Unit)
        save.join()
        move.await()
        assertEquals(
            mapOf("a.org" to "during", "b.org" to "late save", "z.org" to "z"), rig.contents(rig.otherFolder),
        )
        assertFalse(rig.vaultData.exists())
    }

    @Test
    fun `a folder that can't take a file keeps the vault and its working copy`() = runBlocking {
        rig.startOnServer("a.org" to "a", "b.org" to "b")
        val target = MemoryStore(ignoresCase = true).apply { beforeWrite = { if (it == "b.org") throw IOException("full") } }
        rig.openFolder = { target }
        val before = rig.contents(rig.tree)

        val failure = runCatching { moveOff() }.exceptionOrNull()

        assertEquals("b.org", (failure as FolderCopyException).path)
        assertEquals(before, rig.contents(rig.tree))
        assertTrue(rig.config!!.backend is VaultBackend.Remote)
        assertEquals(rig.account, rig.accounts.load("v1"))
    }

    // --- Another server, export, disconnect

    @Test
    fun `changes the old server never got go to the new one`() = runBlocking {
        rig.startOnServer("a.org" to "a", "b.org" to "b")
        rig.write(rig.tree, "a.org", "edited offline")
        rig.otherServer.put("b.org", "b")

        mover.connect(rig.account.copy(address = "https://new.example.com/dav/"))
        rig.settle()
        rig.sync()

        assertEquals(mapOf("a.org" to "edited offline", "b.org" to "b"), rig.otherServer.contents())
        assertEquals("a", rig.server.text("a.org"))
    }

    @Test
    fun `pending changes are known without a running sync`() = runBlocking {
        rig.startOnServer("a.org" to "a", "b.org" to "b")
        rig.write(rig.tree, "a.org", "edited")
        File(rig.tree, "b.org").delete()
        rig.syncs.open(null)
        assertEquals(mapOf("a.org" to PendingChange.EDITED, "b.org" to PendingChange.DELETED), mover.pendingChanges())
        assertFalse(mover.isServerReachable())
    }

    @Test
    fun `disconnecting deletes only what the user agreed to lose, and nothing on the server`() = runBlocking {
        rig.startOnServer("a.org" to "a", "b.org" to "b")
        rig.write(rig.tree, "a.org", "edited")
        val asked = mover.pendingChanges().keys
        rig.write(rig.tree, "b.org", "edited after the question")
        val before = rig.contents(rig.tree)

        assertFalse(mover.disconnect(asked))
        assertEquals(before, rig.contents(rig.tree))
        assertTrue(rig.config!!.backend is VaultBackend.Remote)
        assertTrue("sync goes on", rig.syncs.current.value != null)

        var wasThere = false
        rig.onVaultGone = { wasThere = rig.tree.isDirectory }
        assertTrue(mover.disconnect(mover.pendingChanges().keys))
        rig.settle()
        assertTrue("the index must go before the files", wasThere)
        assertNull(rig.config)
        assertFalse(rig.vaultData.exists())
        assertEquals(mapOf("a.org" to "a", "b.org" to "b"), rig.server.contents())
    }

    @Test
    fun `every file outside dot-folders is listed for a move, and an unreadable folder fails it`() = runBlocking {
        rig.write(rig.folder, "data/3F/x.jpg", "x")
        rig.write(rig.folder, ".hidden", "x")
        rig.write(rig.folder, ".git/config", "x")
        assertEquals(listOf(".hidden", "data/3F/x.jpg"), JvmFileStore(rig.folder).listAllRaw().map { it.name })
        assertTrue(runCatching { JvmFileStore(File(rig.folder, "gone")).listAllRaw() }.exceptionOrNull() is IOException)
    }
}
