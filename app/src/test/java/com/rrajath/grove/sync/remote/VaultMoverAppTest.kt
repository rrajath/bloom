package com.rrajath.grove.sync.remote

import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.data.ReminderEntity
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.vault.FakeDocumentsProvider
import com.rrajath.grove.vault.VaultBackend
import com.rrajath.grove.vault.VaultConfig
import com.rrajath.grove.vault.vaultDir
import com.rrajath.grove.vault.vaultWorkingCopy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Changes of the vault through the app's own settings, vault, index and storage access. Leaving a
 * server runs without a readable login, as after a restore to a new device: it must not need one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class VaultMoverAppTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val app get() = ApplicationProvider.getApplicationContext<TestGroveApplication>()
    private val config = VaultConfig.webDav()

    private fun write(path: String, text: String) =
        File(vaultWorkingCopy(app.filesDir, config.id), path).apply { parentFile?.mkdirs() }.writeText(text)

    private suspend fun open() {
        app.settingsRepository.setVault(config)
        app.vault.filterNotNull().first()
    }

    private suspend fun notebooks() = app.database.indexDao().notebooks().map { it.fileName }

    @Test
    fun `switching to a folder opens it as it is with nothing of the server left`() = runBlocking {
        write("projects/a.org", "* A\r\n")
        open()
        File(tmp.root, "mine.org").writeText("* Mine\n")
        FakeDocumentsProvider.install(tmp.root)
        val treeUri = FakeDocumentsProvider.treeUri().toString()
        withTimeout(20_000) {
            assertTrue(app.vaultMover.switchToFolder(treeUri, app.vaultMover.unsyncedChanges()))
            app.vault.filterNotNull().first { it.fileStore() !is com.rrajath.grove.vault.RemoteVaultStore }
        }
        assertEquals("* Mine\n", File(tmp.root, "mine.org").readText())
        assertFalse(File(tmp.root, "projects").exists())
        val vault = app.settingsRepository.current().vault!!
        assertEquals(VaultBackend.Local(treeUri), vault.backend)
        assertNotEquals(config.id, vault.id)
        assertFalse(vaultDir(app.filesDir, config.id).exists())
    }

    @Test
    fun `connecting a server leaves the folder alone and nothing of its notes in the app`() = runBlocking {
        val text = "* TODO A\nSCHEDULED: <2099-01-01 Thu 10:00>\n:LOGBOOK:\nCLOCK: [2026-12-25 Fri 10:00]\n:END:\n"
        File(tmp.root, "a.org").writeText(text)
        FakeDocumentsProvider.install(tmp.root)
        app.settingsRepository.setVaultTreeUri(FakeDocumentsProvider.treeUri().toString())
        app.vault.filterNotNull().first()
        app.reindexNow("a.org", text)
        assertEquals(1, app.database.indexDao().runningClocks().first().size)
        app.database.reminderDao().upsert(
            ReminderEntity("a.org/A", "a.org", "A", "A", 1, "SCHEDULED", triggerAtMillis = Long.MAX_VALUE, notificationId = 7),
        )
        val old = app.settingsRepository.current().vault!!

        FakeAndroidKeyStore.use {
            withTimeout(20_000) {
                app.vaultMover.connect(RemoteAccount("https://cloud.example.com/dav/", "alex", "secret"))
            }
        }

        val vault = app.settingsRepository.current().vault!!
        assertTrue(vault.backend is VaultBackend.Remote)
        assertNotEquals(old.id, vault.id)
        assertEquals(emptyList<String>(), notebooks())
        assertEquals(emptyList<Any>(), app.database.indexDao().runningClocks().first())
        assertEquals(emptyList<Any>(), app.database.reminderDao().all())
        assertEquals(emptyList<File>(), vaultWorkingCopy(app.filesDir, vault.id).listFiles()!!.toList())
        assertEquals(text, File(tmp.root, "a.org").readText())
    }

    @Test
    fun `a new address keeps the pins and brings back the reminders of notes that exist there`() = runBlocking {
        val text = "* TODO A\nSCHEDULED: <2099-01-01 Thu 10:00>\n"
        app.settingsRepository.setRemindersEnabled(true)
        FakeAndroidKeyStore.use {
            withTimeout(20_000) {
                val account = RemoteAccount("https://cloud.example.com/dav/", "alex", "secret")
                assertTrue(app.vaultMover.connect(account))
                app.fileStore.filterNotNull().first() // No vault was replaced, so nothing waited for it.
                val id = app.settingsRepository.current().vault!!.id
                fun download(path: String) = File(vaultWorkingCopy(app.filesDir, id), path).writeText(text)
                for (path in listOf("a.org", "gone.org")) {
                    download(path)
                    app.reindexNow(path, text)
                    app.settingsRepository.pinNotebook(path)
                }
                val old = app.database.reminderDao().all().associateBy { it.fileName }
                assertEquals(setOf("a.org", "gone.org"), old.keys)

                assertTrue(app.vaultMover.connect(account.copy(address = "https://new.example.com/dav/"), app.vaultMover.unsyncedChanges()))
                assertEquals(id, app.settingsRepository.current().vault!!.id)
                assertEquals(emptyList<Any>(), app.database.reminderDao().all())

                download("a.org")
                app.reindexNow("a.org", text)
                val now = app.database.reminderDao().all().single()
                assertEquals(old.getValue("a.org").key, now.key)
                assertEquals(old.getValue("a.org").triggerAtMillis, now.triggerAtMillis)
                assertEquals(listOf("a.org"), notebooks())
                assertTrue("a.org" in app.settingsRepository.current().pinnedNotebooks)
            }
        }
    }

    @Test
    fun `disconnecting leaves no vault, no files and no index`() = runBlocking {
        write("a.org", "* TODO A\n")
        open()
        app.reindexNow("a.org", "* TODO A\n")
        assertEquals(listOf("a.org"), notebooks())

        withTimeout(20_000) {
            assertFalse("a.org is not on the server", app.vaultMover.disconnect(UnsyncedChanges.NONE))
            assertTrue(app.vaultMover.disconnect(app.vaultMover.unsyncedChanges()))
        }

        assertNull(app.settingsRepository.current().vault)
        assertNull(app.vault.value)
        assertEquals(emptyList<String>(), notebooks())
        assertFalse(vaultDir(app.filesDir, config.id).exists())
    }
}
