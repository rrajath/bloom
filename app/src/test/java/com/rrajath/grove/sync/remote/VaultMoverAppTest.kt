package com.rrajath.grove.sync.remote

import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.vault.FakeDocumentsProvider
import com.rrajath.grove.vault.VaultConfig
import com.rrajath.grove.vault.vaultDir
import com.rrajath.grove.vault.vaultWorkingCopy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * Leaving a server through the app's own settings, vault, index and storage access. The login can't
 * be read here, as after a restore to a new device: the way off must not need it.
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
        app.settingsRepository.setRemoteVault(config)
        app.vault.filterNotNull().first()
    }

    private suspend fun notebooks() = app.database.indexDao().notebooks().map { it.fileName }

    @Test
    fun `moving off ends in the picked folder with nothing left behind`() = runBlocking {
        write("projects/a.org", "* A\r\n")
        write("data/3F/photo.jpg", "jpg")
        open()
        FakeDocumentsProvider.install(tmp.root)
        val treeUri = FakeDocumentsProvider.treeUri().toString()
        withTimeout(20_000) {
            app.vaultMover.moveOff(treeUri).move(OnDifferent.KEEP_BOTH, emptySet()) {}
            app.vault.filterNotNull().first { it.fileStore() !is com.rrajath.grove.vault.RemoteVaultStore }
        }
        assertEquals("* A\r\n", File(tmp.root, "projects/a.org").readText())
        assertEquals("jpg", File(tmp.root, "data/3F/photo.jpg").readText())
        assertEquals(VaultConfig.local(treeUri, previous = config), app.settingsRepository.current().vault)
        assertFalse(vaultDir(app.filesDir, config.id).exists())
    }

    @Test
    fun `disconnecting leaves no vault, no files and no index`() = runBlocking {
        write("a.org", "* TODO A\n")
        open()
        app.reindexNow("a.org", "* TODO A\n")
        assertEquals(listOf("a.org"), notebooks())

        withTimeout(20_000) {
            assertFalse("a.org is not on the server", app.vaultMover.disconnect(emptySet()))
            assertTrue(app.vaultMover.disconnect(setOf("a.org")))
        }

        assertNull(app.settingsRepository.current().vault)
        assertNull(app.vault.value)
        assertEquals(emptyList<String>(), notebooks())
        assertFalse(vaultDir(app.filesDir, config.id).exists())
    }
}
