package com.rrajath.grove

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.rrajath.grove.attach.AttachSkipRoots
import com.rrajath.grove.attach.AttachmentIntents
import com.rrajath.grove.sync.remote.Reconciler
import com.rrajath.grove.sync.remote.RemoteBackend
import com.rrajath.grove.sync.remote.RemoteEntry
import com.rrajath.grove.sync.remote.UploadBody
import com.rrajath.grove.vault.IgnorePatterns
import com.rrajath.grove.vault.LineEndingFileStore
import com.rrajath.grove.vault.RemoteVaultStore
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.vault.VaultConfig
import com.rrajath.grove.vault.openVaultStore
import com.rrajath.grove.vault.vaultDir
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/** An attachment on the server opens on the device with the server gone, once a sync has run. */
@RunWith(AndroidJUnit4::class)
class OfflineAttachmentTest {

    private val context = ApplicationProvider.getApplicationContext<GroveApplication>()
    private val config = VaultConfig.webDav()
    private val photo = "data/3F/2504E0/photo.png"
    private val png = ByteArrayOutputStream().also { out ->
        Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
            .compress(Bitmap.CompressFormat.PNG, 100, out)
    }.toByteArray()

    /** A server holding one attachment, until [down]. */
    private inner class OnePhoto : RemoteBackend {
        var down = false

        override suspend fun listFolder(dir: String): List<RemoteEntry> {
            if (down) throw IOException("offline")
            val rest = if (dir.isEmpty()) photo else photo.removePrefix("$dir/")
            val name = rest.substringBefore('/')
            return listOf(RemoteEntry(if (dir.isEmpty()) name else "$dir/$name", name != rest, "1", png.size.toLong()))
        }

        override suspend fun stat(path: String) = RemoteEntry(path, false, "1", png.size.toLong())
        override suspend fun <T> get(path: String, read: (InputStream) -> T): T =
            if (down) throw IOException("offline") else read(png.inputStream())
        override suspend fun put(path: String, expected: String?, body: UploadBody): String = error("no upload expected")
        override suspend fun delete(path: String, expected: String): Unit = error("no delete expected")
        override suspend fun move(from: String, to: String, expected: String): Boolean = error("no move expected")
    }

    @After
    fun tearDown() {
        vaultDir(context.filesDir, config.id).deleteRecursively()
    }

    @Test
    fun anAttachmentOpensOfflineAfterASync() = runBlocking {
        val store = RemoteVaultStore(
            config.id,
            LineEndingFileStore(openVaultStore(context, config, IgnorePatterns(""), AttachSkipRoots.DataOnly)),
            onChange = {},
        )
        val vault = Vault(store)
        val server = OnePhoto()
        Reconciler(config.id, context.filesDir, server, { vault }).reconcile()
        server.down = true

        val uri = store.contentUri(photo)!!
        assertArrayEquals(png, context.contentResolver.openInputStream(uri)!!.use { it.readBytes() })

        // The image loader Read mode and the viewer use.
        val shown = SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(uri).build())
        assertTrue("$shown", shown is SuccessResult)
        assertEquals(40, (shown as SuccessResult).image.width)

        // Open with: the address, and a grant for the app that gets it.
        val sent = AttachmentIntents.viewIntent(uri, AttachmentIntents.mimeType(photo))
        assertEquals("image/png", sent.type)
        assertTrue(sent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)

        // Another app (the shell) can't read it without that grant, and can with it.
        assertFalse(readAsShell(uri.toString()).contentEquals(png))
        context.grantUriPermission("com.android.shell", uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        assertArrayEquals(png, readAsShell(uri.toString()))
    }

    private fun readAsShell(uri: String): ByteArray {
        val out = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("content read --uri $uri")
        return ParcelFileDescriptor.AutoCloseInputStream(out).use { it.readBytes() }
    }
}
