package com.rrajath.grove.sync.remote

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.CaptureWriter
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.sync.SyncManager
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.vault.JvmFileStore
import com.rrajath.grove.vault.LineEndingFileStore
import com.rrajath.grove.vault.OrgzlyIgnoreFile
import com.rrajath.grove.vault.OrgzlyIgnoreReloader
import com.rrajath.grove.vault.RemoteVaultStore
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.vault.VaultConfig
import com.rrajath.grove.vault.vaultWorkingCopy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

/**
 * In a vault on a server, ignore rules decide what is listed and indexed, never what syncs. The
 * store is rebuilt when the rules change, as `GroveApplication.fileStore` does.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class RemoteIgnoreRulesTest {

    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val config = VaultConfig.webDav()
    private val scope = CoroutineScope(main.dispatcher + SupervisorJob())
    private val db = InMemoryGroveDatabase.create(queryCoroutineContext = main.dispatcher)
    private val server = FakeRemoteBackend()
    private val tree by lazy { vaultWorkingCopy(tmp.root, config.id).apply { mkdirs() } }
    private var rules: Pair<String?, Long?> = null to null
    private lateinit var vault: Vault

    private val reloader = OrgzlyIgnoreReloader(
        cached = { rules },
        save = { text, readAt ->
            rules = text to readAt
            openStore()
        },
    )
    private val manager: SyncManager = SyncManager(
        context = ApplicationProvider.getApplicationContext(),
        scope = scope,
        database = db,
        beforeSyncPass = reloader::reload,
    )

    private fun openStore() {
        val files = JvmFileStore(tree, OrgzlyIgnoreFile.rulesFor(rules.first, ""))
        val store = RemoteVaultStore(config.id, LineEndingFileStore(files), onChange = manager::onLocalChange)
        vault = Vault(store, parseDispatcher = main.dispatcher)
        manager.attach(store)
    }

    private fun TestScope.settle() {
        advanceTimeBy(10_000)
        runCurrent()
    }

    private fun TestScope.start() {
        openStore()
        manager.attachRemote(
            RemoteSync(
                config.id, scope, Reconciler(config.id, tmp.root, server, { vault }, main.dispatcher),
                manager::onServerPassDone,
            ),
        )
        settle()
    }

    private fun TestScope.sync() {
        manager.requestServerSync("manual")
        settle()
    }

    private suspend fun indexed() = db.indexDao().notebooks().map { it.fileName }.toSet()
    private suspend fun listed() = vault.fileStore().list().map { it.name }.toSet()

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
    }

    @Test
    fun `an ignored archive is downloaded, and neither listed nor indexed`() = runTest {
        server.put(".orgzlyignore", "archive/\n")
        server.put("inbox.org", "* A\n")
        repeat(20) { server.put("archive/$it.org", "* Old $it\n") }
        start()

        repeat(20) { assertEquals("* Old $it\n", File(tree, "archive/$it.org").readText()) }
        assertEquals("archive/\n", File(tree, ".orgzlyignore").readText())
        assertEquals(setOf("inbox.org"), indexed())
        assertFalse(listed().any { it.startsWith("archive/") })
    }

    @Test
    fun `without its rule an archive is listed and indexed, and not downloaded again`() = runTest {
        server.put(".orgzlyignore", "archive/\n")
        server.put("archive/a.org", "* Old\n")
        start()
        assertEquals(emptySet<String>(), indexed())

        server.gets.clear()
        server.put(".orgzlyignore", "\n")
        sync()

        assertEquals(setOf("archive/a.org"), indexed())
        assertEquals(listOf(".orgzlyignore"), server.gets)
    }

    @Test
    fun `a capture into an ignored file keeps what the server's file held`() = runTest {
        server.put(".orgzlyignore", "archive/\n")
        server.put("archive/log.org", "* Earlier\n")
        start()

        CaptureWriter.upsert(
            vault,
            CaptureTemplate("t", "Log", targetFile = "archive/log.org", location = TargetLocation.BottomOfFile, template = ""),
            "* Captured\n",
            LocalDate.of(2026, 12, 23), bodyOnly = false, previous = null, cpu = main.dispatcher,
        )
        settle()

        val there = server.text("archive/log.org")!!
        assertEquals(listOf("* Earlier", "* Captured"), there.lines().filter { it.isNotBlank() })
        assertEquals(there, File(tree, "archive/log.org").readText())
    }

    @Test
    fun `dot-folders stay where they are, whatever the rules say`() = runTest {
        val rules = "!.git/\n!.stversions/\n"
        server.put(".orgzlyignore", rules)
        server.put(".git/config", "theirs")
        server.put("notes/.stversions/a.org", "* Old\n")
        server.put("notes/a.org", "* A\n")
        File(tree, ".stfolder").mkdirs()
        File(tree, ".stfolder/marker").writeText("ours")
        start()

        assertFalse(File(tree, ".git").exists())
        assertFalse(File(tree, "notes/.stversions").exists())
        assertEquals(setOf(".orgzlyignore", ".git/config", "notes/.stversions/a.org", "notes/a.org"), server.contents().keys)
        assertEquals(rules, File(tree, ".orgzlyignore").readText())
        assertEquals(setOf("notes/a.org"), indexed())
    }

    @Test
    fun `an attachment in a hidden shard folder comes down and goes up, byte for byte`() = runTest {
        server.put("trip/notes.org", "* Trip\n")
        server.put("trip/data/3f/uuid/photo.jpg", "their photo")
        start()
        // As an attachment is opened and added: through the store's raw members.
        val files = vault.fileStore()
        assertArrayEquals(
            "their photo".toByteArray(),
            files.openInput("trip/data/3f/uuid/photo.jpg").use { it.readBytes() },
        )
        assertFalse(listed().any { "/data/" in it })

        files.createBinary("trip/data/9b/uuid/mine.jpg")
        files.openOutput("trip/data/9b/uuid/mine.jpg").use { it.write("my photo".toByteArray()) }
        settle()
        assertEquals("my photo", server.text("trip/data/9b/uuid/mine.jpg"))
    }
}
