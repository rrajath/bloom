package com.rrajath.grove.sync.remote

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.settings.SyncMode
import com.rrajath.grove.sync.ConflictResolution
import com.rrajath.grove.sync.ConflictSource
import com.rrajath.grove.sync.FileConflict
import com.rrajath.grove.sync.FileVersion
import com.rrajath.grove.sync.OrphanResolution
import com.rrajath.grove.sync.RemoteConflicts
import com.rrajath.grove.sync.SyncManager
import com.rrajath.grove.sync.conflictSchemesOf
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.testing.support.assertWaitsForVaultLock
import com.rrajath.grove.ui.vault.conflictedFiles
import com.rrajath.grove.vault.FileStore
import com.rrajath.grove.vault.IgnorePatterns
import com.rrajath.grove.vault.JvmFileStore
import com.rrajath.grove.vault.LineEndingFileStore
import com.rrajath.grove.vault.RemoteVaultStore
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.vault.VaultConfig
import com.rrajath.grove.vault.vaultSyncState
import com.rrajath.grove.vault.vaultWorkingCopy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * Conflicts of a vault on a server from the pass that finds them to the user's choice on both
 * sides, wired as in the app: [SyncManager] resolves, [RemoteSync] carries the result to the server.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class RemoteConflictFlowTest {

    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val config = VaultConfig.webDav()
    private val scope = CoroutineScope(main.dispatcher + SupervisorJob())
    private val db = InMemoryGroveDatabase.create(queryCoroutineContext = main.dispatcher)
    private val server = FakeRemoteBackend()
    private val tree by lazy { vaultWorkingCopy(tmp.root, config.id).apply { mkdirs() } }

    private fun newManager() = SyncManager(
        context = app,
        scope = scope,
        database = db,
        withVaultWriteLock = { block -> vault.withWriteLock { block() } },
        syncMode = { SyncMode.CONTINUOUS },
    )
    private val manager: SyncManager = newManager()

    /** Counts walks of the whole working copy. */
    private class Walks(private val delegate: FileStore) : FileStore by delegate {
        var count = 0

        override suspend fun listAllRaw() = delegate.listAllRaw().also { count++ }
    }

    private val walks by lazy { Walks(JvmFileStore(tree, IgnorePatterns("private.org\nhidden/"))) }
    private val store by lazy {
        RemoteVaultStore(config.id, LineEndingFileStore(walks), ::isOwnCopy, manager::onLocalChange)
    }
    private val vault: Vault by lazy {
        Vault(store, parseDispatcher = main.dispatcher, isConflictCopy = conflictSchemesOf(store)::isConflictFile)
    }

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
    }

    private fun file(path: String) = File(tree, path)
    private fun here(): Map<String, String> = tree.walkTopDown().filter { it.isFile }
        .associate { it.relativeTo(tree).invariantSeparatorsPath to it.readText() }

    private suspend fun indexed() = db.indexDao().notebooks().map { it.fileName }.toSet()

    private fun TestScope.start() {
        manager.attach(store)
        manager.attachRemote(
            RemoteSync(
                config.id, scope, Reconciler(config.id, tmp.root, server, { vault }, main.dispatcher),
                manager::onServerPassDone,
            ),
        )
        advanceUntilIdle()
    }

    private val mine = "* Shared\nmine\n"
    private val theirs = "* Shared\ntheirs\n"

    /** `inbox.org` edited here and on the server; returns the copy's name. */
    private suspend fun TestScope.serverConflict(server: String = theirs): String {
        this@RemoteConflictFlowTest.server.put("inbox.org", "* Shared\n")
        start()
        file("inbox.org").writeText(mine)
        this@RemoteConflictFlowTest.server.put("inbox.org", server)
        manager.syncNow("test")
        advanceUntilIdle()
        return manager.lastResult.value!!.conflicts.getValue("inbox.org")
    }

    private val nextcloudCopy = "inbox (conflicted copy 2026-12-20 101500).org"

    private suspend fun TestScope.nextcloudConflict(): String {
        server.put("inbox.org", mine)
        server.put(nextcloudCopy, theirs)
        start()
        return manager.lastResult.value!!.conflicts.getValue("inbox.org")
    }

    @Test
    fun `each choice leaves the same text on both sides and no copy on either`() = runTest {
        val expected = mapOf(
            ConflictResolution.KEEP_CURRENT to mine,
            ConflictResolution.KEEP_CONFLICT_COPY to theirs,
            ConflictResolution.KEEP_BOTH to "* Shared\nmine\ntheirs\n",
        )
        for ((choice, text) in expected) for (fromNextcloud in listOf(false, true)) {
            if (fromNextcloud) nextcloudConflict() else serverConflict()
            assertTrue(manager.resolveConflict("inbox.org", choice))
            advanceUntilIdle()

            val name = "$choice, from Nextcloud: $fromNextcloud"
            assertEquals(name, mapOf("inbox.org" to text), here())
            assertEquals(name, mapOf("inbox.org" to text), server.contents())
            assertEquals(name, emptyMap<String, String>(), manager.lastResult.value!!.conflicts)
            assertNull(name, db.indexDao().conflictFileNameFor("inbox.org"))
        }
    }

    @Test
    fun `the server's version is kept byte for byte and nothing goes up`() = runTest {
        val windows = "\uFEFF* Shared\r\ntheirs\r\n"
        serverConflict(windows)
        server.writes.clear()
        assertTrue(manager.resolveConflict("inbox.org", ConflictResolution.KEEP_CONFLICT_COPY))
        advanceUntilIdle()
        assertEquals(mapOf("inbox.org" to windows), here())
        assertEquals(emptyList<Any>(), server.writes)
    }

    @Test
    fun `copies are no notebooks, whoever made them`() = runTest {
        server.put("work/inbox.org", mine)
        server.put("work/inbox (SFConflict alex@example.com 2026-12-20-10-15-00).org", theirs)
        server.put("inbox.org", "* A different one\n")
        val copy = nextcloudConflict()
        assertEquals(nextcloudCopy, copy)
        assertEquals(setOf("inbox.org", "work/inbox.org"), manager.lastResult.value!!.conflicts.keys)
        assertEquals(setOf("inbox.org", "work/inbox.org"), indexed())
        assertEquals(setOf("inbox.org", "work/inbox.org"), vault.notebooks().map { it.fileName }.toSet())
    }

    @Test
    fun `a copy that went away while the screen was open changes nothing`() = runTest {
        val copy = serverConflict()
        assertTrue(file(copy).delete())
        assertFalse(manager.resolveConflict("inbox.org", ConflictResolution.KEEP_CONFLICT_COPY))
        assertEquals(mapOf("inbox.org" to mine), here())
    }

    @Test
    fun `raising waits for the vault write lock`() = runTest {
        server.put("inbox.org", "* Shared\n")
        start()
        file("inbox.org").writeText(mine)
        server.put("inbox.org", theirs)
        // The download itself may finish first, in the hidden staging folder.
        val visible = { here().filterKeys { !it.startsWith(".") } }
        assertWaitsForVaultLock(vault, visible) { launch { manager.syncNow("test") } }
        assertEquals(listOf(mine, theirs), visible().values.sorted())
    }

    @Test
    fun `resolving waits for the vault write lock`() = runTest {
        serverConflict()
        assertWaitsForVaultLock(vault, { here() }) {
            launch { manager.resolveConflict("inbox.org", ConflictResolution.KEEP_CONFLICT_COPY) }
        }
        assertEquals(mapOf("inbox.org" to theirs), here())
    }

    @Test
    fun `a conflicted note deleted here is restored, or deleted on the server too`() = runTest {
        for (choice in OrphanResolution.entries) {
            serverConflict()
            store.delete("inbox.org")
            advanceUntilIdle()
            manager.syncNow("test")
            assertEquals(setOf("inbox.org"), manager.lastResult.value!!.orphanedConflicts.keys)
            assertEquals("not deleted unasked", theirs, server.text("inbox.org"))

            assertTrue(manager.resolveOrphanedConflict("inbox.org", choice))
            advanceUntilIdle()

            val expected = if (choice == OrphanResolution.RESTORE) mapOf("inbox.org" to theirs) else emptyMap()
            assertEquals("$choice", expected, here())
            assertEquals("$choice", expected, server.contents())
        }
    }

    @Test
    fun `a copy the server won't delete still counts as resolved`() = runTest {
        nextcloudConflict()
        server.before = { op, path -> if (op == FakeRemoteBackend.Op.DELETE) throw RemoteFileException("403: $path") }
        assertTrue(manager.resolveConflict("inbox.org", ConflictResolution.KEEP_BOTH))
        advanceUntilIdle()
        manager.syncNow("test")
        advanceUntilIdle()

        assertEquals("* Shared\nmine\ntheirs\n", server.text("inbox.org"))
        assertEquals(setOf("inbox.org"), here().keys)
        assertEquals(emptyMap<String, String>(), manager.lastResult.value!!.conflicts)
        assertNull(db.indexDao().conflictFileNameFor("inbox.org"))
    }

    // --- Files that aren't listed notes ---

    private val photo = "data/3f/2504e0/photo.jpg"

    /** Not valid UTF-8, so any detour through text shows. */
    private val myPhoto = byteArrayOf(-1, -40, 0, 13, 10, 1)
    private val theirPhoto = byteArrayOf(-1, -40, 0, 13, 10, -128, 2)

    /** [path] edited here and on the server, next to a note that both agree on. */
    private suspend fun TestScope.fileConflict(path: String, here: ByteArray, there: ByteArray) {
        server.put("other.org", "* Other\n")
        server.put(path, "old")
        start()
        file(path).writeBytes(here)
        server.put(path, there)
        manager.syncNow("test")
        advanceUntilIdle()
        val result = manager.lastResult.value!!
        assertEquals(setOf(path), result.fileConflicts.keys)
        assertEquals("$path is not said to be deleted", emptySet<String>(), result.orphanedConflicts.keys)
        assertEquals(listOf(path), conflicted())
        assertEquals("no copy is listed", setOf("other.org"), vault.notebooks().map { it.fileName }.toSet())
    }

    /** What the sync details list. */
    private suspend fun conflicted() =
        conflictedFiles(db.indexDao().conflictedNotebooksFlow(), manager.lastResult).first()

    /** Both sides hold exactly [files] and the note, and nothing is left to decide. */
    private suspend fun assertSettled(name: String, files: Map<String, ByteArray>) {
        fun hex(bytes: ByteArray?) = bytes?.joinToString(" ")
        val all = files.mapValues { hex(it.value) } + ("other.org" to hex("* Other\n".toByteArray()))
        assertEquals("$name, here", all, here().keys.associateWith { hex(file(it).readBytes()) })
        assertEquals("$name, server", all, server.contents().keys.associateWith { hex(server.bytes(it)) })
        assertEquals(name, emptyList<String>(), conflicted())
    }

    private fun wipe() {
        tree.listFiles()!!.forEach { it.deleteRecursively() }
        vaultSyncState(tmp.root, config.id).deleteRecursively()
        server.contents().keys.forEach(server::remove)
    }

    @Test
    fun `each choice for an archive and an ignored note leaves the same text on both sides`() = runTest {
        val expected = mapOf(
            ConflictResolution.KEEP_CURRENT to mine,
            ConflictResolution.KEEP_CONFLICT_COPY to theirs,
            ConflictResolution.KEEP_BOTH to "* Shared\nmine\ntheirs\n",
        )
        for (path in listOf("work/agenda.org_archive", "private.org", "hidden/deep/note.org")) for ((choice, text) in expected) {
            fileConflict(path, mine.toByteArray(), theirs.toByteArray())
            assertEquals(mine to theirs, manager.conflictTexts(path))
            assertEquals(ConflictSource.SERVER_SYNC, RemoteConflicts.source(manager.ownCopyName(path)!!))
            assertTrue(manager.resolveConflict(path, choice))
            advanceUntilIdle()
            assertSettled("$path, $choice", mapOf(path to text.toByteArray()))
            wipe()
        }
    }

    /** A copy of a copy: the client's own is settled as a conflict of its note, and Bloom's of the client's. */
    @Test
    fun `each choice for another client's copy leaves the same text on both sides`() = runTest {
        for ((choice, text) in mapOf(
            ConflictResolution.KEEP_CURRENT to mine,
            ConflictResolution.KEEP_CONFLICT_COPY to theirs,
            ConflictResolution.KEEP_BOTH to "* Shared\nmine\ntheirs\n",
        )) {
            server.put("inbox.org", mine)
            server.put(nextcloudCopy, "* Shared\n")
            start()
            file(nextcloudCopy).writeText(mine)
            server.put(nextcloudCopy, theirs)
            manager.syncNow("test")
            advanceUntilIdle()
            val result = manager.lastResult.value!!
            assertEquals(setOf("inbox.org"), result.conflicts.keys)
            assertEquals(setOf(nextcloudCopy), result.fileConflicts.keys)
            assertEquals(emptySet<String>(), result.orphanedConflicts.keys)

            assertTrue(manager.resolveConflict(nextcloudCopy, choice))
            advanceUntilIdle()
            val expected = mapOf("inbox.org" to mine, nextcloudCopy to text)
            assertEquals("$choice", expected, here())
            assertEquals("$choice", expected, server.contents())
            assertEquals("the note's own conflict is still open", listOf("inbox.org"), conflicted())
            wipe()
        }
    }

    @Test
    fun `each choice for an attachment keeps its bytes, and keeping both adds the server's as a second file`() = runTest {
        val expected = mapOf(
            ConflictResolution.KEEP_CURRENT to mapOf(photo to myPhoto),
            ConflictResolution.KEEP_CONFLICT_COPY to mapOf(photo to theirPhoto),
            ConflictResolution.KEEP_BOTH to
                mapOf(photo to myPhoto, "data/3f/2504e0/photo (server version).jpg" to theirPhoto),
        )
        server.modified = "Wed, 23 Dec 2026 08:44:48 GMT"
        for ((choice, files) in expected) {
            fileConflict(photo, myPhoto, theirPhoto)
            assertNull("an attachment is never read as text", manager.conflictTexts(photo))
            assertEquals(
                FileConflict(FileVersion(6, file(photo).lastModified()), FileVersion(7, 1_798_015_488_000)),
                manager.fileConflict(photo),
            )
            assertTrue(manager.resolveConflict(photo, choice))
            advanceUntilIdle()
            assertSettled("$choice", files)
            wipe()
        }
    }

    @Test
    fun `keeping both never takes a name that is in use`() = runTest {
        file("data/3f/2504e0").mkdirs()
        val taken = "data/3f/2504e0/Photo (Server version).jpg"
        file(taken).writeText("another")
        fileConflict(photo, myPhoto, theirPhoto)
        assertTrue(manager.resolveConflict(photo, ConflictResolution.KEEP_BOTH))
        advanceUntilIdle()
        val second = "data/3f/2504e0/photo (server version) (1).jpg"
        assertSettled("taken", mapOf(taken to "another".toByteArray(), photo to myPhoto, second to theirPhoto))
    }

    @Test
    fun `a conflicted file deleted here is restored, or deleted on the server too`() = runTest {
        for ((path, there) in mapOf(photo to theirPhoto, "agenda.org_archive" to theirs.toByteArray(), "private.org" to theirs.toByteArray())) {
            for (choice in OrphanResolution.entries) {
                fileConflict(path, myPhoto, there)
                store.delete(path)
                assertFalse("the screen still showed both", manager.resolveConflict(path, ConflictResolution.KEEP_CURRENT))
                advanceUntilIdle()
                manager.syncNow("test")
                advanceUntilIdle()
                assertEquals("$path still waits", listOf(path), conflicted())
                if (path == photo) {
                    assertNull(manager.fileConflict(path)!!.here)
                } else {
                    assertEquals(theirs, manager.orphanedConflict(path)!!.text)
                }

                assertTrue(manager.resolveOrphanedConflict(path, choice))
                advanceUntilIdle()
                assertSettled("$path, $choice", if (choice == OrphanResolution.RESTORE) mapOf(path to there) else emptyMap())
                wipe()
            }
        }
    }

    @Test
    fun `keeping both files waits for the vault write lock`() = runTest {
        fileConflict(photo, myPhoto, theirPhoto)
        assertWaitsForVaultLock(vault, { here() }) {
            launch { manager.resolveConflict(photo, ConflictResolution.KEEP_BOTH) }
        }
    }

    @Test
    fun `index passes find copies and their resolution without walking the working copy`() = runTest {
        fileConflict(photo, myPhoto, theirPhoto)
        manager.syncNow("test")
        advanceUntilIdle()
        manager.requestSync("test")
        advanceUntilIdle()
        assertEquals(setOf(photo), manager.lastResult.value!!.fileConflicts.keys)

        assertTrue(manager.resolveConflict(photo, ConflictResolution.KEEP_CURRENT))
        advanceUntilIdle()
        manager.requestSync("test")
        advanceUntilIdle()
        assertEquals("resolved", emptySet<String>(), manager.lastResult.value!!.fileConflicts.keys)
        assertEquals("only the first index pass walks", 1, walks.count)
    }

    @Test
    fun `a copy made before a restart is found by the first pass after it`() = runTest {
        fileConflict(photo, myPhoto, theirPhoto)
        val restarted = newManager()
        restarted.attach(store)
        advanceUntilIdle()
        assertEquals(setOf(photo), restarted.lastResult.value!!.fileConflicts.keys)
    }

    @Test
    fun `the notification covers a file that is no notebook, and goes with it`() = runTest {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        fileConflict(photo, myPhoto, theirPhoto)
        assertEquals("1 file needs attention", notifications.allNotifications.single().extras.getString(Notification.EXTRA_TEXT))
        manager.resolveConflict(photo, ConflictResolution.KEEP_CURRENT)
        advanceUntilIdle()
        assertEquals(0, notifications.size())
    }

    // --- The notification ---

    private val notifications =
        shadowOf(app.getSystemService(Application.NOTIFICATION_SERVICE) as NotificationManager)

    @Test
    fun `one notification covers every source, and goes when the last conflict does`() = runTest {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        serverConflict()
        val posted = notifications.allNotifications.single()
        assertEquals("1 notebook needs attention", posted.extras.getString(Notification.EXTRA_TEXT))

        // Another source joins, and the user has swiped the notification away: no second alert.
        (app.getSystemService(Application.NOTIFICATION_SERVICE) as NotificationManager).cancelAll()
        server.put("plans.org", mine)
        server.put("plans (SFConflict 2026-12-20-10-15-00).org", theirs)
        manager.syncNow("test")
        assertEquals(setOf("inbox.org", "plans.org"), manager.lastResult.value!!.conflicts.keys)
        assertEquals(0, notifications.size())

        manager.resolveConflict("inbox.org", ConflictResolution.KEEP_CURRENT)
        manager.resolveConflict("plans.org", ConflictResolution.KEEP_CURRENT)
        advanceUntilIdle()
        assertEquals(emptyMap<String, String>(), manager.lastResult.value!!.conflicts)

        file("inbox.org").writeText("* Shared\nmine again\n")
        server.put("inbox.org", "* Shared\ntheirs again\n")
        manager.syncNow("test")
        assertEquals("a new conflict alerts again", 1, notifications.size())
        manager.resolveConflict("inbox.org", ConflictResolution.KEEP_CURRENT)
        advanceUntilIdle()
        assertEquals("cleared with the last conflict", 0, notifications.size())
    }
}
