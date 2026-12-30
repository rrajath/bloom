package com.rrajath.grove.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.SyncMode
import com.rrajath.grove.sync.SyncProblem
import com.rrajath.grove.sync.SyncState
import com.rrajath.grove.sync.remote.FakeRemoteBackend
import com.rrajath.grove.sync.remote.ReconcilerRig
import com.rrajath.grove.sync.remote.RemoteAccount
import com.rrajath.grove.sync.remote.RemoteAccounts
import com.rrajath.grove.sync.remote.RemoteFileException
import com.rrajath.grove.sync.remote.RemoteSync
import com.rrajath.grove.sync.remote.RemoteSyncs
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.screens.settings.SettingSpecs
import com.rrajath.grove.ui.screens.settings.SettingsSyncScreen
import com.rrajath.grove.ui.theme.GroveTheme
import com.rrajath.grove.ui.vault.ServerSyncState
import com.rrajath.grove.ui.vault.ServerSyncViewModel
import com.rrajath.grove.vault.VaultConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import javax.crypto.spec.SecretKeySpec

/** The taps on a server vault's banners, sheets and password dialog. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class ServerSyncRobolectricTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun `in a build without remote vaults, the banner, the details and Settings lead to switching to a folder`() {
        val config = VaultConfig.webDav()
        val syncs = RemoteSyncs(RemoteAccounts(tmp.root), Dispatchers.Unconfined, remoteVaults = false) { _, _ ->
            error("must not sync")
        }
        runBlocking { syncs.open(config) }
        val vm = ServerSyncViewModel(syncs, MutableStateFlow(SyncState.Idle), MutableStateFlow(SyncMode.CONTINUOUS)) {}
        var moves = 0
        var details by mutableStateOf(false)
        compose.setContent {
            GroveTheme {
                Column {
                    ServerSyncIconOf(vm) { details = true }
                    ServerSyncBannersOf(vm, {}, {}, onSwitchToFolder = { moves++ }) {}
                    SettingsSyncScreen(
                        GroveSettings(vaults = listOf(config)), {}, {}, {}, {}, { error("would leave the notes behind") },
                        onSwitchToFolder = { moves++ }, remoteVaults = false,
                    )
                }
                ServerSyncSheets(
                    vm, showDetails = details, onDetailsClosed = { details = false }, onOpenLog = {}, onOpenConflict = {},
                    onServerSignIn = {}, onSwitchToFolder = { moves++ },
                )
            }
        }
        compose.onNodeWithTag("server_paused_switch").performClick()
        assertEquals(1, moves)
        compose.onNodeWithText("WebDAV").assertDoesNotExist()
        compose.onNodeWithTag(SettingSpecs.SyncFolder.testTag).performScrollTo().performClick()
        assertEquals(2, moves)

        compose.onNodeWithTag("server_sync_icon").performClick()
        compose.onNodeWithTag("server_sync_now").assertDoesNotExist()
        compose.onNode(hasTestTag("server_paused_switch") and hasAnyAncestor(hasTestTag("server_sync_sheet")))
            .performClick()
        compose.waitForIdle()
        assertEquals(3, moves)
        compose.onNodeWithTag("server_sync_sheet").assertDoesNotExist()
    }

    @Test
    fun `the details sheet lists the files with conflicts, and each leads to its conflict`() {
        val config = VaultConfig.webDav()
        val rig = ReconcilerRig(tmp.root, vaultId = config.id)
        val conflicts = MutableStateFlow(emptyList<String>())
        val vm = runBlocking {
            val accounts = RemoteAccounts(tmp.root) { SecretKeySpec(ByteArray(16), "AES") }
            accounts.connect(config.id, RemoteAccount("https://one", "u", "p"))
            rig.restart()
            rig.agreeOn("inbox.org", "mine")
            lateinit var sync: RemoteSync
            val syncs = RemoteSyncs(accounts, Dispatchers.Unconfined) { vault, _ ->
                RemoteSync(vault.id, scope, rig.newReconciler(), onPassDone = { _, _ -> }).also { sync = it }
            }
            syncs.open(config)
            sync.syncNow("test")
            ServerSyncViewModel(
                syncs, MutableStateFlow(SyncState.Idle), MutableStateFlow(SyncMode.CONTINUOUS), conflicts = conflicts,
            ) {}
        }
        val opened = mutableListOf<String>()
        var details by mutableStateOf(true)
        compose.setContent {
            GroveTheme {
                ServerSyncIconOf(vm) {}
                if (details) {
                    ServerSyncSheets(
                        vm, showDetails = true, onDetailsClosed = { details = false }, onOpenLog = {},
                        onOpenConflict = { opened += it }, onServerSignIn = {},
                    )
                }
            }
        }
        compose.onNodeWithText("Everything is synced").assertExists()

        conflicts.value = listOf("agenda.org_archive", "data/3f/2504e0/photo.jpg", "inbox.org")
        compose.waitForIdle()
        compose.onNodeWithText("3 files have conflicts").assertExists()
        compose.onNodeWithText("Everything is synced").assertDoesNotExist()
        compose.onNodeWithContentDescription("Sync conflicts").assertExists()

        compose.onNodeWithText("photo.jpg", substring = true).performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(listOf("data/3f/2504e0/photo.jpg"), opened)
        compose.onNodeWithTag("server_sync_sheet").assertDoesNotExist()
    }

    @Test
    fun `the banner's question restores the deleted files`() {
        val config = VaultConfig.webDav()
        val rig = ReconcilerRig(tmp.root, vaultId = config.id)
        val names = List(12) { "n%02d.org".format(it) }
        val vm = runBlocking {
            val accounts = RemoteAccounts(tmp.root) { SecretKeySpec(ByteArray(16), "AES") }
            accounts.connect(config.id, RemoteAccount("https://one", "u", "p"))
            rig.restart()
            names.forEach { rig.write(it, it) }
            rig.sync()
            names.forEach(rig.server::remove)
            rig.server.put("other.org", "x")
            assertEquals(12, rig.sync().heldDeletes.size)
            val syncs = RemoteSyncs(accounts, Dispatchers.Unconfined) { vault, _ ->
                RemoteSync(vault.id, scope, rig.newReconciler(), onPassDone = { _, _ -> })
            }
            syncs.open(config)
            ServerSyncViewModel(syncs, MutableStateFlow(SyncState.Idle), MutableStateFlow(SyncMode.CONTINUOUS)) {}
        }
        compose.setContent {
            GroveTheme {
                var review by remember { mutableStateOf(false) }
                Column { ServerSyncBannersOf(vm, onServerSignIn = {}, onSeeSkippedFiles = {}) { review = true } }
                ServerSyncSheets(
                    vm, showDetails = false, onDetailsClosed = {}, onOpenLog = {}, onOpenConflict = {}, onServerSignIn = {},
                    showDeletes = review, onDeletesClosed = { review = false },
                )
            }
        }
        compose.onNodeWithTag("server_deletes_review").performClick()
        compose.onNodeWithTag("server_deletes_restore").performScrollTo().performClick()
        compose.waitForIdle()

        assertEquals(names, names.filter { rig.server.text(it) == it && rig.text(it) == it })
        compose.onNodeWithTag("server_deletes_banner").assertDoesNotExist()
        compose.onNodeWithTag("server_deletes_sheet").assertDoesNotExist()
    }

    @Test
    fun `a copy the server won't delete is named once`() {
        val config = VaultConfig.webDav()
        val rig = ReconcilerRig(tmp.root, vaultId = config.id)
        val copy = "inbox (conflicted copy 2026-12-20 101500).org"
        lateinit var sync: RemoteSync
        val vm = runBlocking {
            val accounts = RemoteAccounts(tmp.root) { SecretKeySpec(ByteArray(16), "AES") }
            accounts.connect(config.id, RemoteAccount("https://one", "u", "p"))
            rig.restart()
            rig.agreeOn("inbox.org", "mine")
            rig.agreeOn(copy, "theirs")
            rig.server.before = { op, _ -> if (op == FakeRemoteBackend.Op.DELETE) throw RemoteFileException("403") }
            rig.delete(copy)
            val syncs = RemoteSyncs(accounts, Dispatchers.Unconfined) { vault, _ ->
                RemoteSync(vault.id, scope, rig.newReconciler(), onPassDone = { _, _ -> }).also { sync = it }
            }
            syncs.open(config)
            sync.syncNow("test")
            ServerSyncViewModel(syncs, MutableStateFlow(SyncState.Idle), MutableStateFlow(SyncMode.CONTINUOUS)) {}
        }
        compose.setContent { GroveTheme { RefusedDeleteDialogOf(vm) } }
        compose.onNodeWithText(copy, substring = true).assertExists()
        compose.onNodeWithTag("server_refused_delete_ok").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("server_refused_delete").assertDoesNotExist()

        runBlocking { sync.syncNow("again") }
        compose.waitForIdle()
        compose.onNodeWithTag("server_refused_delete").assertDoesNotExist()
    }

    @Test
    fun `a rejected sign-in offers the password, an offline device offers nothing`() {
        var asked = 0
        var state by mutableStateOf(ServerSyncState(problem = SyncProblem.SIGN_IN_REJECTED))
        compose.setContent {
            GroveTheme { Column { ServerSyncBanners(state, {}, { asked++ }, {}, {}) } }
        }
        compose.onNodeWithTag("server_reenter_password").performClick()
        assertEquals(1, asked)
        state = ServerSyncState(problem = SyncProblem.OFFLINE)
        compose.onNodeWithTag("server_problem_banner").assertExists()
        compose.onNodeWithTag("server_reenter_password").assertDoesNotExist()
        compose.onNodeWithTag("server_retry").assertDoesNotExist()
    }

    @Test
    fun `the password dialog hands over what was typed`() {
        var password: String? = null
        compose.setContent { GroveTheme { ServerSignInDialog(notSaved = false, { password = it }, {}) } }
        compose.onNodeWithTag("server_sign_in").assertIsNotEnabled()
        compose.onNodeWithTag("server_password").performTextInput("new")
        compose.onNodeWithTag("server_sign_in").performClick()
        assertEquals("new", password)
    }

    @Test
    fun `the banner opens the skipped files, which close once a name is changed`() {
        val config = VaultConfig.webDav()
        val rig = ReconcilerRig(tmp.root, vaultId = config.id)
        lateinit var sync: RemoteSync
        val vm = runBlocking {
            val accounts = RemoteAccounts(tmp.root) { SecretKeySpec(ByteArray(16), "AES") }
            accounts.connect(config.id, RemoteAccount("https://one", "u", "p"))
            rig.server.put("caf\u00e9.org", "one")
            rig.server.put("cafe\u0301.org", "two")
            val syncs = RemoteSyncs(accounts, Dispatchers.Unconfined) { vault, _ ->
                RemoteSync(vault.id, scope, rig.newReconciler(), onPassDone = { _, _ -> }).also { sync = it }
            }
            syncs.open(config)
            sync.syncNow("test")
            ServerSyncViewModel(syncs, MutableStateFlow(SyncState.Idle), MutableStateFlow(SyncMode.CONTINUOUS)) {}
        }
        var open by mutableStateOf(false)
        compose.setContent {
            GroveTheme {
                if (open) {
                    SkippedFilesScreen(vm) { open = false }
                } else {
                    Column { ServerSyncBannersOf(vm, onServerSignIn = {}, onSeeSkippedFiles = { open = true }) {} }
                }
            }
        }
        compose.onNodeWithText("2 files are not syncing").assertExists()
        compose.onNodeWithTag("server_skipped_see").performClick()
        compose.onNodeWithText("Composed form").assertExists()
        compose.onNodeWithText("Decomposed form").assertExists()

        rig.server.remove("cafe\u0301.org")
        rig.server.put("tea.org", "two")
        runBlocking { sync.syncNow("again") }
        compose.waitForIdle()
        assertEquals(false, open)
        compose.onNodeWithTag("server_skipped_banner").assertDoesNotExist()
    }
}
