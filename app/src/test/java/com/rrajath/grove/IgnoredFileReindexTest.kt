package com.rrajath.grove

import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.vault.FileStore
import com.rrajath.grove.vault.TestVaultHook
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Saves reach ignored files, but an in-app save must not pull an ignored file into the
 * index (notebook list, search, agenda, widgets) between syncs. Runs the real
 * [GroveApplication.reindexNow] on the app's real store and database, the path every
 * in-app save takes after writing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class IgnoredFileReindexTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val app get() = ApplicationProvider.getApplicationContext<TestGroveApplication>()

    @After
    fun tearDown() = TestVaultHook.reset()

    /** The app's store once it has rebuilt under the ignore list that hides inbox.org. */
    private suspend fun storeIgnoringInbox(): FileStore {
        app.settingsRepository.setIgnoreList("inbox.org")
        TestVaultHook.useDirectory(tmp.root)
        return withTimeout(10_000) { app.fileStore.first { it?.isIgnored("inbox.org") == true } }!!
    }

    private suspend fun indexedFiles(): Set<String> {
        val dao = app.database.indexDao()
        return dao.notebooks().map { it.fileName }.toSet() + dao.allHeadingOutlines().map { it.fileName }.toSet()
    }

    @Test
    fun `saving a scheduled entry into an ignored file leaves the index unchanged`() = runBlocking {
        File(tmp.root, "inbox.org").writeText("* Existing\n")
        File(tmp.root, "notes.org").writeText("* Notes\n")
        val store = storeIgnoringInbox()
        val before = indexedFiles()

        val text = "* Existing\n* TODO Call the dentist\nSCHEDULED: <2026-12-19 Sat>\n"
        store.write("inbox.org", text)
        app.reindexNow("inbox.org", text)

        assertEquals(text, File(tmp.root, "inbox.org").readText())
        assertEquals(before, indexedFiles())
        assertFalse("inbox.org" in indexedFiles())
    }

    @Test
    fun `saving into a listed file still indexes it`() = runBlocking {
        // Guards the test above against passing because reindexNow indexes nothing here.
        File(tmp.root, "inbox.org").writeText("* Existing\n")
        File(tmp.root, "notes.org").writeText("* Notes\n")
        val store = storeIgnoringInbox()

        val text = "* Notes\n* TODO Water plants\n"
        store.write("notes.org", text)
        app.reindexNow("notes.org", text)

        assertTrue("notes.org" in indexedFiles())
    }
}
