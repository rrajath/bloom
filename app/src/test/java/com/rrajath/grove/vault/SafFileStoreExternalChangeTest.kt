package com.rrajath.grove.vault

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [SafFileStore] after a file it already cached is renamed or deleted outside
 * the app (Syncthing). The provider throws for the stale document ID; that
 * crashed the editor's auto-save on a notebook renamed on another device.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SafFileStoreExternalChangeTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val context get() = ApplicationProvider.getApplicationContext<Application>()

    private fun store(): SafFileStore {
        FakeDocumentsProvider.install(tmp.root)
        return SafFileStore(context, FakeDocumentsProvider.treeUri())
    }

    @Test
    fun `a cached file renamed elsewhere reads as missing, not a crash`() = runTest {
        File(tmp.root, "projects.org").writeText("* A\n")
        val saf = store()
        saf.list()
        val vault = Vault(saf)
        File(tmp.root, "projects.org").renameTo(File(tmp.root, "work.org"))

        assertNull(saf.stat("projects.org"))
        assertNull(vault.revision("projects.org"))
        assertNull(vault.open("projects.org"))
        assertFalse(saf.exists("projects.org"))
        // The next sync pass lists the vault and finds the new name.
        saf.list()
        assertEquals("* A\n", saf.read("work.org"))
    }

    @Test
    fun `a cached file deleted elsewhere reads as missing`() = runTest {
        File(tmp.root, "inbox.org").writeText("* A\n")
        val saf = store()
        saf.stat("inbox.org")
        File(tmp.root, "inbox.org").delete()

        assertNull(saf.stat("inbox.org"))
        assertFalse(saf.exists("inbox.org"))
    }

    @Test
    fun `listings skip AppleDouble files`() = runTest {
        File(tmp.root, "sub").mkdirs()
        listOf("inbox.org", "._inbox.org", "sub/note.org", "sub/._note.org").forEach { File(tmp.root, it).writeText("x") }
        val saf = store()

        assertEquals(listOf("inbox.org", "sub/note.org"), saf.list().map { it.name }.sorted())
        assertEquals(listOf("sub/note.org"), saf.listDir("sub").map { it.name })
    }
}
