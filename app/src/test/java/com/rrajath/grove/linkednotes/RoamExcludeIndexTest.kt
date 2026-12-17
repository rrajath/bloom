package com.rrajath.grove.linkednotes

import android.app.Application
import com.rrajath.grove.attach.AttachConfig
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.data.RoomNoteIndex
import com.rrajath.grove.data.rawQuery
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.LinkedNotesSystem
import com.rrajath.grove.sync.SyncEngine
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.support.MainDispatcherRule
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * `ROAM_EXCLUDE` reaches the index at sync time, and [LinkedNotesScope.nodeKey]
 * reads it from the real index rows: a file-level exclude drops the file and
 * every heading in it, a heading-level one drops only that heading.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class RoamExcludeIndexTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val db: GroveDatabase = InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)

    @After
    fun tearDown() = db.close()

    private val scope = LinkedNotesScope.of(
        GroveSettings(linkedNotesSystem = LinkedNotesSystem.ORG_ROAM, orgRoamFolder = "org-roam"),
        folderExists = { true },
        attach = AttachConfig.Default,
    )

    private val vault = mapOf(
        "org-roam/journal.org" to """
            :PROPERTIES:
            :ID: journal-file
            :END:
            #+title: Journal
            * Kept
            :PROPERTIES:
            :ID: kept-heading
            :END:
            * Private
            :PROPERTIES:
            :ID: private-heading
            :ROAM_EXCLUDE: t
            :END:
            * Explicitly not excluded
            :PROPERTIES:
            :ID: nil-heading
            :roam_exclude: nil
            :END:
        """.trimIndent() + "\n",
        "org-roam/scratch.org" to """
            :PROPERTIES:
            :ID: scratch-file
            :ROAM_EXCLUDE: t
            :END:
            #+title: Scratch
            * Inside an excluded file
            :PROPERTIES:
            :ID: scratch-heading
            :END:
        """.trimIndent() + "\n",
    )

    private suspend fun indexVault() {
        SyncEngine(FakeFileStore(vault), RoomNoteIndex(db)) { 0L }.sync()
    }

    private suspend fun headingKey(id: String): String? =
        db.indexDao().notesMatching(rawQuery("SELECT * FROM notes")).single { it.orgId == id }.let(scope::nodeKey)

    private suspend fun fileKey(name: String): String? =
        db.indexDao().notebooks().single { it.fileName == name }.let(scope::nodeKey)

    @Test
    fun `a heading-level ROAM_EXCLUDE drops only that heading`() = runTest {
        indexVault()
        assertEquals("journal-file", fileKey("org-roam/journal.org"))
        assertEquals("kept-heading", headingKey("kept-heading"))
        assertNull(headingKey("private-heading"))
        assertEquals("a nil value is unset", "nil-heading", headingKey("nil-heading"))
    }

    @Test
    fun `a file-level ROAM_EXCLUDE drops the file and every heading in it`() = runTest {
        indexVault()
        assertNull(fileKey("org-roam/scratch.org"))
        assertNull(headingKey("scratch-heading"))
    }
}
