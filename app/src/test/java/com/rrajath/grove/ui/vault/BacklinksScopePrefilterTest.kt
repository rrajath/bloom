package com.rrajath.grove.ui.vault

import android.app.Application
import com.rrajath.grove.attach.AttachConfig
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.data.RoomNoteIndex
import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.org.INTRO_LINE_INDEX
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.LinkedNotesSystem
import com.rrajath.grove.sync.SyncEngine
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.support.MainDispatcherRule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Backlinks limits its candidates to the linked notes folder before parsing them
 * (perf audit 2026-12-17 #1): the loader's result is the same as parsing every
 * candidate in the vault and scoping afterwards, but the mention parse only ever
 * sees rows inside the folder.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class BacklinksScopePrefilterTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val store = FakeFileStore(
        mapOf(
            "org-roam/kyoto.org" to ":PROPERTIES:\n:ID: kyoto-id\n:END:\n#+title: Kyoto\n\nCity.\n",
            "org-roam/trip.org" to "#+title: Trip\n\n* Day one\nWent to [[id:kyoto-id][Kyoto]].\n* Day two\nKyoto again.\n",
            "org-roam/food.org" to "#+title: Food\n\nKyoto ramen.\n",
            "journal/2026.org" to "* Plans\nVisit [[id:kyoto-id][Kyoto]].\n* Later\nKyoto in autumn.\n",
            "journal/misc.org" to "Kyoto is far.\n",
            "notes/meetings.org" to "* Standup\nKyoto office.\n* Retro\nKyoto office again.\n",
            "org-roam/food.sync-conflict-20261201-120000-ABCDEFG.org" to "Kyoto ramen, see [[id:kyoto-id][Kyoto]].\n",
        ),
    )
    private val settings = FakeSettingsRepository(
        GroveSettings(
            linkedNotesSystem = LinkedNotesSystem.ORG_ROAM,
            orgRoamFolder = "org-roam",
            linkedNotesShowBacklinks = true,
        ),
    )
    private val scope = LinkedNotesScope.of(settings.current, folderExists = { true }, attach = AttachConfig.Default)
    private val db: GroveDatabase = InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)

    @After
    fun tearDown() = db.close()

    @Test
    fun `backlinks parse only in-scope mentions and match the unfiltered result`() = runTest {
        SyncEngine(store, RoomNoteIndex(db)) { 0L }.sync()
        advanceUntilIdle()
        val self = "org-roam/kyoto.org" to INTRO_LINE_INDEX

        val loader = LinkedReferencesLoader(backgroundScope, db, settings, mainDispatcherRule.appDispatchers, flowOf(scope))
        loader.load(self.first, self.second, "kyoto-id", "Kyoto")
        val result = withContext(Dispatchers.Default) {
            withTimeout(5_000) { loader.result.first { it.linkedCount > 0 } }
        }

        // Invariant: identical to parsing every vault candidate, then scoping.
        val dao = db.indexDao()
        val mentionCandidates = dao.notesWithText("Kyoto")
        val unfiltered = scopeLinkedReferences(
            computeLinkedReferences("kyoto-id", "Kyoto", self, dao.notesWithText("id:kyoto-id"), mentionCandidates, emptyMap()),
            scope,
        )
        assertEquals(unfiltered, withCrumbs(result, emptyMap()))
        assertEquals(listOf("org-roam/trip.org"), result.linkedByFile.map { it.fileName })
        assertEquals(listOf("journal/2026.org"), result.outsideLinked.map { it.fileName })
        assertEquals(setOf("org-roam/trip.org", "org-roam/food.org"), result.unlinked.mapTo(HashSet()) { it.fileName })

        // Only in-folder rows reach the mention parse (linked rows are skipped there).
        val inScope = mentionCandidates.filter { scope.inScope(it.fileName) }
        assertTrue("fixture has mentions outside the folder", mentionCandidates.size > inScope.size + 3)
        val linkedKeys = result.linkedByFile.flatMap { g -> g.hits.map { it.fileName to it.lineIndex } }.toSet()
        assertEquals(inScope.count { (it.fileName to it.lineIndex) !in linkedKeys }, loader.mentionRowsParsed.get())
    }
}
