package com.rrajath.grove.sync.remote

import com.rrajath.grove.vault.JvmFileStore
import com.rrajath.grove.vault.VaultBackend
import com.rrajath.grove.vault.VaultConfig
import com.rrajath.grove.vault.vaultDir
import com.rrajath.grove.vault.vaultSyncState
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
import org.junit.Assert.assertThrows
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

    private suspend fun pending() = mover.unsyncedChanges().files

    private suspend fun switch(told: UnsyncedChanges? = null) =
        mover.switchToFolder(rig.otherFolder.path, told ?: mover.unsyncedChanges())

    @Test
    fun `switching to a folder opens it as it is and leaves nothing of the server behind`() = runBlocking {
        rig.startOnServer("a.org" to "a", "b.org" to "b")
        rig.write(rig.otherFolder, "mine.org", "mine")
        val server = rig.server.contents()

        assertTrue(switch())
        rig.settle()

        assertEquals(mapOf("mine.org" to "mine"), rig.contents(rig.otherFolder))
        assertEquals(VaultBackend.Local(rig.otherFolder.path), rig.config!!.backend)
        assertNotEquals("v1", rig.config!!.id)
        assertEquals(listOf(rig.config), rig.replaced)
        assertFalse(rig.vaultData.exists())
        assertNull(rig.syncs.current.value)
        assertEquals(server, rig.server.contents())
    }

    @Test
    fun `a change made after the question keeps the vault on the server`() = runBlocking {
        rig.startOnServer("a.org" to "a", "b.org" to "b")
        rig.write(rig.tree, "a.org", "edited")
        val told = mover.unsyncedChanges()
        rig.write(rig.tree, "a.org", "edited again, longer")
        val before = rig.contents(rig.tree)

        assertFalse(switch(told))

        assertEquals(before, rig.contents(rig.tree))
        assertTrue(rig.config!!.backend is VaultBackend.Remote)
        assertTrue("sync goes on", rig.syncs.current.value != null)
    }

    @Test
    fun `a save that waited for the lock fails instead of landing in the removed copy`() = runBlocking {
        rig.startOnServer("a.org" to "a")
        val old = rig.vaultOf(rig.config!!)
        val told = mover.unsyncedChanges()
        val hold = CompletableDeferred<Unit>()
        launch(Dispatchers.Unconfined) { old.withWriteLock { hold.await() } }
        val move = async(Dispatchers.Unconfined) { switch(told) }
        var save: Result<Unit>? = null
        val saving = launch(Dispatchers.Unconfined) {
            old.withWriteLock { save = runCatching { old.fileStore().write("a.org", "late save") } }
        }
        hold.complete(Unit)
        saving.join()
        assertTrue(move.await())
        assertTrue("$save", save!!.isFailure)
        assertFalse(rig.vaultData.exists())
    }

    @Test
    fun `a folder that can't be opened keeps the vault and its working copy`() = runBlocking {
        rig.startOnServer("a.org" to "a", "b.org" to "b")
        rig.openFolder = { JvmFileStore(File(rig.folder, "gone")) }
        val before = rig.contents(rig.tree)

        assertTrue(runCatching { switch() }.isFailure)

        assertEquals(before, rig.contents(rig.tree))
        assertTrue(rig.config!!.backend is VaultBackend.Remote)
        assertEquals(rig.account, rig.accounts.load("v1"))
    }

    // --- Another server, export, disconnect

    @Test
    fun `changes the old server never got are dropped only when told, and never reach the new one`() = runBlocking {
        rig.startOnServer("a.org" to "a", "b.org" to "b")
        rig.write(rig.tree, "a.org", "edited offline")
        rig.otherServer.put("c.org", "c")
        val newAccount = rig.account.copy(address = "https://new.example.com/dav/")
        val before = rig.contents(rig.tree)

        assertFalse(mover.connect(newAccount))
        assertEquals(before, rig.contents(rig.tree))
        assertEquals(rig.account, rig.accounts.load("v1"))

        assertTrue(mover.connect(newAccount, mover.unsyncedChanges()))
        rig.settle()
        rig.sync()

        assertEquals(mapOf("c.org" to "c"), rig.otherServer.contents())
        assertEquals(mapOf("c.org" to "c"), rig.contents(rig.tree))
        assertEquals(mapOf("a.org" to "a", "b.org" to "b"), rig.server.contents())
    }

    @Test
    fun `a kill between any two steps of a new address deletes nothing on the old server and sends nothing to the new one`() {
        val steps = listOf<Pair<String, (MoverRig) -> Unit>>(
            "before the sync state is cleared" to { it.failsToConnectWhileLocked(vaultSyncState(it.filesDir, "v1")) },
            "before the notes are cleared" to { it.failsToConnectWhileLocked(it.tree) },
            "with some of the notes cleared" to { it.failsToConnectWhileLocked(File(it.tree, "work")) },
            "before the login is stored" to { it.failsToStoreLogin() },
            "with the working copy gone" to {
                it.failsToStoreLogin()
                assertTrue(it.tree.delete())
            },
            "after the login is stored" to { it.accounts.connect("v1", it.newAccount) },
        )
        steps.forEachIndexed { i, (step, runUntilKilled) ->
            val ownScope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
            val killed = MoverRig(File(tmp.root, "$i"), ownScope, Dispatchers.Unconfined)
            runBlocking {
                killed.startOnServer("a.org" to "a", "b.org" to "b", "work/c.org" to "c")
                killed.write(killed.tree, "a.org", "edited offline")
                killed.otherServer.put("a.org", "someone else's")
                killed.server.writes.clear()
                ownScope.cancel()
                runUntilKilled(killed)

                val rig = MoverRig(File(tmp.root, "$i"), scope, Dispatchers.Unconfined, killed = killed)
                rig.settle()
                repeat(2) { rig.sync() }

                assertEquals(step, emptyList<Any>(), rig.otherServer.writes)
                assertEquals(step, mapOf("a.org" to "someone else's"), rig.otherServer.contents())
                assertEquals(step, emptyList<Any>(), rig.server.writes.filter { it.first != FakeRemoteBackend.Op.PUT })
                assertEquals(step, setOf("a.org", "b.org", "work/c.org"), rig.server.contents().keys)
                assertEquals(step, "b" to "c", rig.server.contents().let { it["b.org"] to it["work/c.org"] })
            }
        }
    }

    private val MoverRig.newAccount get() = account.copy(address = "https://new.example.com/dav/")

    /** Stops the change at [dir], whose entries can't be deleted. What comes before it is done. */
    private fun MoverRig.failsToConnectWhileLocked(dir: File) {
        assertTrue(dir.setWritable(false))
        try {
            assertThrows(IOException::class.java) { accounts.connect("v1", newAccount) }
        } finally {
            dir.setWritable(true)
        }
    }

    /** Stops the change after everything but the login, whose temporary file can't be written. */
    private fun MoverRig.failsToStoreLogin() {
        val inTheWay = File(vaultData, "account.tmp").apply { assertTrue(mkdir()) }
        assertThrows(IOException::class.java) { accounts.connect("v1", newAccount) }
        assertTrue(inTheWay.delete())
        assertEquals(emptyList<File>(), tree.listFiles()!!.toList())
    }

    @Test
    fun `a save that waited for the lock during a new address reaches neither server`() = runBlocking {
        rig.startOnServer("a.org" to "a")
        rig.otherServer.put("c.org", "c")
        val old = rig.vaultOf(rig.config!!)
        val hold = CompletableDeferred<Unit>()
        launch(Dispatchers.Unconfined) { old.withWriteLock { hold.await() } }
        val change = async(Dispatchers.Unconfined) { mover.connect(rig.newAccount, mover.unsyncedChanges()) }
        var save: Result<Unit>? = null
        val saving = launch(Dispatchers.Unconfined) {
            old.withWriteLock { save = runCatching { old.fileStore().write("a.org", "late save") } }
        }
        assertNull("the save has to wait", save)
        hold.complete(Unit)
        saving.join()
        assertTrue(change.await())
        assertTrue("$save", save!!.isFailure)
        rig.settle()
        rig.sync()

        assertEquals(mapOf("c.org" to "c"), rig.otherServer.contents())
        assertEquals(mapOf("c.org" to "c"), rig.contents(rig.tree))
        assertEquals(mapOf("a.org" to "a"), rig.server.contents())
    }

    @Test
    fun `an export holds the pending files alone, a conflicted note with the device's text`() = runBlocking {
        rig.startOnServer("inbox.org" to "old", "same.org" to "same")
        rig.write(rig.tree, "inbox.org", "typed here")
        rig.write(rig.tree, "new.org", "new")
        rig.server.put("inbox.org", "typed there")
        rig.server.before = { op, path -> if (op == FakeRemoteBackend.Op.PUT && path == "new.org") throw IOException("full") }
        assertEquals(setOf("inbox.org"), rig.sync().conflicts)

        mover.export(mover.unsyncedChanges().files.keys, rig.otherFolder.path)

        assertEquals(mapOf("inbox.org" to "typed here", "new.org" to "new"), rig.contents(rig.otherFolder))
    }

    @Test
    fun `a new password keeps the files and their pending changes`() = runBlocking {
        rig.startOnServer("a.org" to "a")
        rig.write(rig.tree, "a.org", "edited offline")
        assertTrue(mover.connect(rig.account.copy(password = "new")))
        assertEquals(mapOf("a.org" to "edited offline"), rig.contents(rig.tree))
    }

    @Test
    fun `pending changes are known without a running sync`() = runBlocking {
        rig.startOnServer("a.org" to "a", "b.org" to "b")
        rig.write(rig.tree, "a.org", "edited")
        File(rig.tree, "b.org").delete()
        rig.syncs.open(null)
        assertEquals(mapOf("a.org" to PendingChange.EDITED, "b.org" to PendingChange.DELETED), pending())
        assertFalse(mover.isServerReachable())
    }

    @Test
    fun `disconnecting deletes only what the user agreed to lose, and nothing on the server`() = runBlocking {
        rig.startOnServer("a.org" to "a", "b.org" to "b")
        rig.write(rig.tree, "a.org", "edited")
        val asked = mover.unsyncedChanges()
        rig.write(rig.tree, "b.org", "edited after the question")
        val before = rig.contents(rig.tree)

        assertFalse(mover.disconnect(asked))
        assertEquals(before, rig.contents(rig.tree))
        assertTrue(rig.config!!.backend is VaultBackend.Remote)
        assertTrue("sync goes on", rig.syncs.current.value != null)

        var wasThere = false
        rig.onVaultGone = { wasThere = rig.tree.isDirectory }
        assertTrue(mover.disconnect(mover.unsyncedChanges()))
        rig.settle()
        assertTrue("the index must go before the files", wasThere)
        assertNull(rig.config)
        assertFalse(rig.vaultData.exists())
        assertEquals(mapOf("a.org" to "a", "b.org" to "b"), rig.server.contents())
    }

    @Test
    fun `every file outside dot-folders is listed for an export, and an unreadable folder fails it`() = runBlocking {
        rig.write(rig.folder, "data/3F/x.jpg", "x")
        rig.write(rig.folder, ".hidden", "x")
        rig.write(rig.folder, ".git/config", "x")
        assertEquals(listOf(".hidden", "data/3F/x.jpg"), JvmFileStore(rig.folder).listAllRaw().map { it.name })
        assertTrue(runCatching { JvmFileStore(File(rig.folder, "gone")).listAllRaw() }.exceptionOrNull() is IOException)
    }
}
