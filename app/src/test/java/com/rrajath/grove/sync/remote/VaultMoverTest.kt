package com.rrajath.grove.sync.remote

import com.rrajath.grove.vault.JvmFileStore
import com.rrajath.grove.vault.VaultBackend
import com.rrajath.grove.vault.VaultConfig
import com.rrajath.grove.vault.vaultDir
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** Changes of the configured vault, asserted on the bytes each side holds afterwards. */
class VaultMoverTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private val rig by lazy { MoverRig(tmp.root, scope, Dispatchers.Unconfined) }
    private val mover get() = rig.mover

    @After
    fun tearDown() = scope.cancel()

    // --- A server in place of a local folder

    private suspend fun connect(): ReconcileResult {
        mover.connect(rig.account)
        rig.settle()
        return rig.sync()
    }

    @Test
    fun `connecting a server downloads its files and changes neither it nor the local folder`() = runBlocking {
        rig.write(rig.folder, "same.org", "same")
        rig.write(rig.folder, "here.org", "here")
        rig.write(rig.folder, "inbox.org", "* Device\n")
        rig.server.put("same.org", "same")
        rig.server.put("inbox.org", "* Server\n")
        rig.server.put("projects/there.org", "there")
        val folder = rig.contents(rig.folder)
        val server = rig.server.contents()
        assertEquals(3, mover.filesOnServer(rig.account))

        val result = connect()

        assertEquals(server, rig.contents(rig.tree))
        assertEquals(server, rig.server.contents())
        assertEquals(emptyList<Any>(), rig.server.writes)
        assertEquals(folder, rig.contents(rig.folder))
        assertEquals(emptySet<String>(), result.conflicts)
        assertEquals(VaultBackend.Remote("webdav"), rig.config!!.backend)
        assertEquals(listOf(rig.config), rig.replaced)
    }

    @Test
    fun `an empty server stays empty`() = runBlocking {
        rig.write(rig.folder, "a.org", "a")
        assertEquals(0, mover.filesOnServer(rig.account))
        connect()
        assertEquals(emptyMap<String, String>(), rig.server.contents())
        assertEquals(emptyMap<String, String>(), rig.contents(rig.tree))
        assertEquals(mapOf("a.org" to "a"), rig.contents(rig.folder))
    }

    @Test
    fun `what an earlier time on the server left behind is neither uploaded nor deletes anything`() = runBlocking {
        rig.startOnServer("kept.org" to "kept", "other.org" to "other")
        rig.syncs.open(null)
        rig.config = VaultConfig("v1", "folder", VaultBackend.Local(rig.folder.path))
        // Clearing the old working copy away was cut short.
        File(rig.tree, "kept.org").delete()
        rig.write(rig.tree, "stale.org", "stale")
        val server = rig.server.contents()

        connect()

        assertNotEquals("v1", rig.config!!.id)
        assertEquals(server, rig.server.contents())
        assertEquals(server, rig.contents(rig.tree))
        assertFalse(vaultDir(rig.filesDir, "v1").exists())
    }

    @Test
    fun `a failed connect leaves the folder as the vault and no login behind`() = runBlocking {
        rig.write(rig.folder, "a.org", "a")
        val before = rig.config
        val failures = listOf<() -> Unit>({ rig.keysFail = true }, { rig.beforeSave = { throw IOException("full") } })
        for (fail in failures) {
            fail()
            assertTrue(runCatching { mover.connect(rig.account) }.isFailure)
            rig.keysFail = false
            assertEquals(before, rig.config)
            assertEquals(emptyList<File>(), File(rig.filesDir, "vaults").listFiles().orEmpty().toList())
            assertEquals(emptyList<VaultConfig>(), rig.replaced)
        }
        assertEquals(mapOf("a.org" to "a"), rig.contents(rig.folder))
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
