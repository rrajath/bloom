package com.rrajath.grove.vault

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.attach.AttachSkipRoots
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** The address of an attachment in a remote vault, through the same stores the app stacks up. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class WorkingCopyUriTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val config = VaultConfig.webDav()
    private val photo = "data/3F/2504E0/my photo #1.jpg"
    private val bytes = byteArrayOf(-1, -40, 13, 10, 0)
    private val store = RemoteVaultStore(
        config.id,
        LineEndingFileStore(openVaultStore(context, config, IgnorePatterns("data/"), AttachSkipRoots.DataOnly)),
        onChange = {},
    )

    @After
    fun tearDown() {
        vaultDir(context.filesDir, config.id).deleteRecursively()
    }

    @Test
    fun `an attachment has an address that serves its bytes, even in an ignored folder`() = runTest {
        File(vaultWorkingCopy(context.filesDir, config.id), photo).apply { parentFile!!.mkdirs() }.writeBytes(bytes)

        val uri = store.contentUri(photo)!!

        assertEquals("content", uri.scheme)
        assertArrayEquals(bytes, context.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
        assertEquals("image/jpeg", context.contentResolver.getType(uri))
    }

    @Test
    fun `there is no address for a missing file or a folder, nor for sync's own files`() = runTest {
        File(vaultWorkingCopy(context.filesDir, config.id), photo).parentFile!!.mkdirs()
        val state = File(vaultSyncState(context.filesDir, config.id).apply { mkdirs() }, "baselines.json")
        state.writeText("{}")

        assertNull(store.contentUri(photo))
        assertNull(store.contentUri("data/3F"))
        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking { store.contentUri("../state/baselines.json") }
        }
    }
}
