package com.rrajath.grove.linkednotes

import android.app.Application
import com.rrajath.grove.attach.AttachConfig
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.data.RoomNoteIndex
import com.rrajath.grove.org.INTRO_LINE_INDEX
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.LinkedNotesSystem
import com.rrajath.grove.sync.SyncEngine
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.ui.editor.autoLinkIndex
import com.rrajath.grove.ui.vault.LinkedReferencesLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Membership follows a file's current path: `draft.org` moved from the vault root into
 * `org-roam/` outside Bloom becomes a link suggestion and an in-folder backlink source
 * after the next sync, with no other action (no settings change, no manual re-index).
 * Read through the same calls the editors and the Backlinks bar make.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class MembershipFollowsMoveTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val draft = ":PROPERTIES:\n:ID: draft-id\n:END:\n#+title: Draft\n\nSee [[id:idea-id][Idea]].\n"
    private val store = FakeFileStore(
        mapOf(
            "org-roam/idea.org" to ":PROPERTIES:\n:ID: idea-id\n:END:\n#+title: Idea\n\nBody.\n",
            "draft.org" to draft,
        ),
    )
    private val settings = FakeSettingsRepository(
        GroveSettings(
            linkedNotesSystem = LinkedNotesSystem.ORG_ROAM,
            orgRoamFolder = "org-roam",
            linkedNotesShowBacklinks = true,
            linkedNotesShowSuggestions = true,
        ),
    )
    private val scope = LinkedNotesScope.of(settings.current, folderExists = { true }, attach = AttachConfig.Default)
    private val db: GroveDatabase = InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)
    private val engine = SyncEngine(store, RoomNoteIndex(db)) { 0L }

    @After
    fun tearDown() = db.close()

    private suspend fun suggestionIds(): Set<String> =
        db.headingOutlines.snapshot().autoLinkIndex(scope).mapTo(HashSet()) { it.id }

    /**
     * Files linking to `idea.org`, as the Backlinks bar loads them, and whether each is
     * listed in the folder's groups (true) or under "Outside org-roam" (false). Part of
     * the load leaves the test dispatcher, so this awaits the result instead of reading
     * it after [advanceUntilIdle].
     */
    private suspend fun TestScope.backlinkSources(): Map<String, Boolean> {
        val loader = LinkedReferencesLoader(backgroundScope, db, settings, mainDispatcherRule.appDispatchers, flowOf(scope))
        loader.load("org-roam/idea.org", INTRO_LINE_INDEX, "idea-id", "Idea")
        val result = withContext(Dispatchers.Default) {
            withTimeout(5_000) { loader.result.first { it.linkedCount > 0 } }
        }
        return result.linkedByFile.associate { it.fileName to true } + result.outsideLinked.associate { it.fileName to false }
    }

    @Test
    fun `a file moved into the folder becomes a suggestion and an in-folder backlink source after a sync`() = runTest {
        engine.sync()
        advanceUntilIdle()
        assertFalse("not a node at the vault root", "draft-id" in suggestionIds())
        assertEquals(mapOf("draft.org" to false), backlinkSources())

        // Moved on another device: the file simply turns up under the folder.
        store.write("org-roam/draft.org", draft)
        store.delete("draft.org")
        engine.sync()
        advanceUntilIdle()

        assertTrue("a node once inside the folder", "draft-id" in suggestionIds())
        assertEquals(mapOf("org-roam/draft.org" to true), backlinkSources())
    }

    @Test
    fun `a file moved out of the folder stops being a suggestion after a sync`() = runTest {
        store.write("org-roam/draft.org", draft)
        store.delete("draft.org")
        engine.sync()
        advanceUntilIdle()
        assertTrue("draft-id" in suggestionIds())

        store.write("draft.org", draft)
        store.delete("org-roam/draft.org")
        engine.sync()
        advanceUntilIdle()
        assertFalse("draft-id" in suggestionIds())
        assertEquals(mapOf("draft.org" to false), backlinkSources())
    }
}
