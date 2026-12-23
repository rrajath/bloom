package com.rrajath.grove.testing.race

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.capture.TemplatesRepository
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.sync.remote.FakeRemoteBackend
import com.rrajath.grove.sync.remote.FakeRemoteBackend.Op
import com.rrajath.grove.sync.remote.Fault
import com.rrajath.grove.sync.remote.FaultyBackend
import com.rrajath.grove.sync.remote.Reconciler
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.support.GatedFileStore
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.testing.support.raceWrites
import com.rrajath.grove.ui.editor.EditorViewModel
import com.rrajath.grove.ui.vault.NoteRef
import com.rrajath.grove.vault.JvmFileStore
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.vault.VaultConfig
import com.rrajath.grove.vault.vaultWorkingCopy
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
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
import java.io.File

/** A file downloaded from the server against the editor saving the same file. Judged on the bytes of both sides. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class PullVersusEditorTest {

    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val config = VaultConfig.webDav()
    private val tree by lazy { vaultWorkingCopy(tmp.root, config.id).apply { mkdirs() } }
    private val store by lazy { GatedFileStore(JvmFileStore(tree)) }
    private val vault by lazy { Vault(store, parseDispatcher = main.dispatcher) }
    private val server = FakeRemoteBackend()
    private val connection = FaultyBackend(server)
    private val changedBySync = MutableSharedFlow<String>()
    private val db = InMemoryGroveDatabase.create(queryCoroutineContext = main.dispatcher)
    private val reconciler by lazy {
        Reconciler(config.id, tmp.root, connection, { vault }, main.dispatcher, onChangedHere = changedBySync::emit)
    }
    private val editor by lazy {
        EditorViewModel(
            vaultFlow = MutableStateFlow(vault),
            sync = FakeSyncTrigger(),
            database = db,
            settings = FakeSettingsRepository(GroveSettings(vaults = listOf(config), autoSaveNotes = false)),
            keywords = MutableStateFlow(OrgKeywords.DEFAULT),
            dispatchers = main.appDispatchers,
            templatesRepository = TemplatesRepository(ApplicationProvider.getApplicationContext<Application>()),
            changedBySync = changedBySync,
        )
    }

    private val base = "* Plan\nold\n"
    private val fromServer = "* Plan\nold\nadded by the laptop\n"
    private val typed = "* Plan\nold\ntyped on the phone, longer\n"
    private fun local() = File(tree, "n.org").readText()

    @After
    fun tearDown() {
        editor.viewModelScope.cancel()
        db.close()
    }

    /** The note is open with [typed] unsaved, and the server has [fromServer]. */
    private suspend fun TestScope.openAndDiverge() {
        File(tree, "n.org").writeText(base)
        reconciler.reconcile()
        editor.load(NoteRef("n.org", 0))
        advanceUntilIdle()
        editor.onBufferChange(typed)
        server.put("n.org", fromServer)
    }

    @Test
    fun `a pull that arrives during a save waits for it and leaves the file alone`() = runTest {
        openAndDiverge()

        raceWrites(store, "n.org", first = { editor.save() }, second = { reconciler.reconcile() })

        assertEquals(typed, local())
        // Had the pull gone through, the server's version would count as seen and be replaced here.
        val next = reconciler.reconcile()
        assertEquals(setOf("n.org"), next.conflicts)
        assertEquals(typed, local())
        assertEquals(fromServer, server.text("n.org"))
    }

    @Test
    fun `an edit saved while the file downloads is kept`() = runTest {
        openAndDiverge()
        server.after = { op, _ ->
            if (op == Op.GET) {
                server.after = { _, _ -> }
                editor.save()
                advanceUntilIdle()
            }
        }

        reconciler.reconcile()
        advanceUntilIdle()

        assertEquals(typed, local())
        assertEquals(fromServer, server.text("n.org"))
    }

    @Test
    fun `a pull that lands under unsaved edits stops the save`() = runTest {
        openAndDiverge()

        reconciler.reconcile()
        editor.save()
        advanceUntilIdle()

        assertEquals(fromServer, local())
        assertEquals(typed, editor.state.value.buffer)
        assertTrue(editor.state.value.staleFile)
    }

    /** One pass for each fault a download can have, the next one starting where that left off. */
    private suspend fun TestScope.failEveryWay(check: () -> Unit) {
        for (fault in Fault.entries) {
            connection.happened.clear()
            connection.faultFor = { _, op -> fault.takeIf { op == Op.GET || Op.GET !in it.ops } }
            reconciler.reconcile()
            advanceUntilIdle()
            assertTrue("$fault never happened", connection.happened.isNotEmpty())
            check()
        }
        connection.faultFor = { _, _ -> null }
        do { // The rest of the burst of 503s.
            val result = reconciler.reconcile()
            advanceUntilIdle()
        } while (result.error != null)
    }

    @Test
    fun `an open note follows the server only once a download got through`() = runTest {
        File(tree, "n.org").writeText(base)
        reconciler.reconcile()
        editor.load(NoteRef("n.org", 0))
        advanceUntilIdle()
        server.put("n.org", fromServer)

        failEveryWay {
            assertEquals(base, editor.state.value.buffer)
            assertEquals(base, local())
        }

        assertEquals(fromServer, editor.state.value.buffer)
        assertEquals(fromServer, local())
    }

    @Test
    fun `unsaved edits stay through failed downloads and the one that lands`() = runTest {
        openAndDiverge()

        failEveryWay {
            assertEquals(typed, editor.state.value.buffer)
            assertFalse(editor.state.value.staleFile)
        }

        assertEquals(typed, editor.state.value.buffer)
        assertTrue(editor.state.value.staleFile)
        editor.save()
        advanceUntilIdle()
        assertEquals(fromServer, local())
        assertEquals(fromServer, server.text("n.org"))
    }
}
