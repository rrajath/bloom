package com.rrajath.grove.sync

import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.vault.FileEntry
import com.rrajath.grove.vault.FileStore
import com.rrajath.grove.vault.TestVaultHook
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * `.orgzlyignore` is re-read at the start of every sync pass. Runs the app's real pieces:
 * its settings, its [GroveApplication.fileStore] (rebuilt when the cached text changes), its
 * Room index, and [GroveApplication.reloadIgnoreRules] as the [SyncManager] hook, the same
 * function the app wires in. The manager's own scope is never advanced, so the only passes
 * are the ones a test runs with [SyncManager.syncNow]; no background pass can race them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class OrgzlyIgnoreReloadTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val app get() = ApplicationProvider.getApplicationContext<TestGroveApplication>()
    private val idleScope = CoroutineScope(StandardTestDispatcher())
    private lateinit var manager: SyncManager
    private lateinit var attached: FileStore

    private fun file(name: String) = File(tmp.root, name).apply { parentFile?.mkdirs() }

    @Before
    fun setUp() = runBlocking {
        file("todos.org").writeText("* TODO Buy milk\n")
        file("inbox.org").writeText("* Inbox\n")
        file("archive/old.org").writeText("* Old\n")
        file("projects/todos.org").writeText("* TODO Plan\n")
        // The app's settings store can outlive a test: start every case from a known state.
        app.settingsRepository.setIgnoreList("")
        app.settingsRepository.setOrgzlyIgnoreCache(null, readAt = 1L)
        withTimeout(10_000) { app.settingsRepository.settings.first { it.ignoreList.isEmpty() && it.orgzlyIgnoreText == null } }
        TestVaultHook.useDirectory(tmp.root)
        attached = withTimeout(10_000) { app.fileStore.first { it != null } }!!
        manager = SyncManager(app, idleScope, app.database, beforeSyncPass = app::reloadIgnoreRules)
        manager.attach(attached)
    }

    @After
    fun tearDown() {
        idleScope.cancel()
        TestVaultHook.reset()
    }

    private suspend fun indexed(): Set<String> = app.database.indexDao().notebooks().map { it.fileName }.toSet()

    /**
     * One sync as the app runs it: a pass, and when that pass found new rules, the pass the
     * rebuilt store's attach runs. Returns whether the rules changed.
     */
    private suspend fun sync(): Boolean {
        val before = app.settingsRepository.current().orgzlyIgnoreText
        manager.syncNow("test")
        val after = app.settingsRepository.current().orgzlyIgnoreText
        if (after == before) return false
        val old = attached
        attached = withTimeout(10_000) { app.fileStore.first { it != null && it !== old } }!!
        manager.attach(attached)
        manager.syncNow("test")
        return true
    }

    @Test
    fun `a whitelist read on sync lists only the root todos and cannot hide the rule file`() = runBlocking {
        file(".orgzlyignore").writeText("*\n!todos.org\n")

        assertTrue(sync())

        assertEquals("*\n!todos.org\n", app.settingsRepository.current().orgzlyIgnoreText)
        assertEquals(setOf("todos.org"), indexed())
    }

    @Test
    fun `a Bloom line re-includes what the orgzlyignore hides`() = runBlocking {
        file(".orgzlyignore").writeText("inbox.org\n")
        sync()
        assertFalse("inbox.org" in indexed())

        app.settingsRepository.setIgnoreList("!inbox.org")
        val old = attached
        attached = withTimeout(10_000) { app.fileStore.first { it != null && it !== old } }!!
        manager.attach(attached)
        manager.syncNow("test")

        assertTrue("inbox.org" in indexed())
        assertTrue(attached.list().any { it.name == "inbox.org" })
    }

    @Test
    fun `editing the file changes the listing on the next sync`() = runBlocking {
        file(".orgzlyignore").writeText("inbox.org\n")
        sync()
        assertEquals(setOf("todos.org", "archive/old.org", "projects/todos.org"), indexed())

        file(".orgzlyignore").writeText("archive\n")
        assertTrue(sync())

        assertEquals(setOf("todos.org", "inbox.org", "projects/todos.org"), indexed())
    }

    @Test
    fun `deleting the file restores every file`() = runBlocking {
        file(".orgzlyignore").writeText("*\n")
        sync()
        assertEquals(emptySet<String>(), indexed())

        assertTrue(file(".orgzlyignore").delete())
        assertTrue(sync())

        assertNull(app.settingsRepository.current().orgzlyIgnoreText)
        assertEquals(setOf("todos.org", "inbox.org", "archive/old.org", "projects/todos.org"), indexed())
    }

    @Test
    fun `an unchanged file rebuilds no store and writes no settings`() = runBlocking {
        file(".orgzlyignore").writeText("inbox.org\r\n")
        sync()
        val store = attached
        val readAt = app.settingsRepository.current().orgzlyIgnoreReadAt

        assertFalse(sync())

        assertSame(store, app.fileStore.value)
        assertEquals(readAt, app.settingsRepository.current().orgzlyIgnoreReadAt)
        assertFalse("inbox.org" in indexed())
    }

    @Test
    fun `a CRLF or BOM rewrite of the same rules is not a change`() = runBlocking {
        file(".orgzlyignore").writeText("inbox.org\n")
        sync()

        file(".orgzlyignore").writeText("\uFEFFinbox.org\r\n")

        assertFalse(sync())
    }

    @Test
    fun `a Syncthing conflict copy is never read as rules`() = runBlocking {
        file(".orgzlyignore.sync-conflict-20261219-101010-ABCDEFG").writeText("*\n")

        sync()

        assertNull(app.settingsRepository.current().orgzlyIgnoreText)
        assertTrue("inbox.org" in indexed())
    }

    @Test
    fun `a read error keeps the cached rules and the pass still indexes under them`() = runBlocking {
        file(".orgzlyignore").writeText("inbox.org\n")
        sync()
        file(".orgzlyignore").delete()
        file("new.org").writeText("* New\n")

        val failing = object : FileStore by attached {
            override suspend fun openInput(name: String): InputStream = throw IOException("provider hiccup")
        }
        manager.attach(failing)
        manager.syncNow("test")

        assertEquals("inbox.org\n", app.settingsRepository.current().orgzlyIgnoreText)
        assertTrue("the pass went on to index", "new.org" in indexed())
        assertFalse("inbox.org" in indexed())
    }

    @Test
    fun `a missing file on an unreachable root is an outage, not a deletion`() = runBlocking {
        file(".orgzlyignore").writeText("inbox.org\n")
        sync()

        // What SAF shows when the provider stops answering: no such file, and empty listings.
        val unreachable = object : FileStore by attached {
            override suspend fun openInput(name: String): InputStream = throw FileNotFoundException(name)
            override suspend fun listDirRaw(dir: String): List<FileEntry> = emptyList()
            override suspend fun listSubdirs(dir: String): List<String> = emptyList()
        }
        manager.attach(unreachable)
        manager.syncNow("test")

        assertEquals("inbox.org\n", app.settingsRepository.current().orgzlyIgnoreText)
    }
}
