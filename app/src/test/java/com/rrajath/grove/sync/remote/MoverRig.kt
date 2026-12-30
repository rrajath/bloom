package com.rrajath.grove.sync.remote

import com.rrajath.grove.vault.FileStore
import com.rrajath.grove.vault.JvmFileStore
import com.rrajath.grove.vault.RemoteVaultStore
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.vault.VaultBackend
import com.rrajath.grove.vault.VaultConfig
import com.rrajath.grove.vault.vaultDir
import com.rrajath.grove.vault.vaultWorkingCopy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import java.io.File

/**
 * [VaultMover] with real logins, sync and files, and servers in memory by address. Stands in for
 * the app: [config] is the vault setting, and [settle] what follows a change of it.
 */
class MoverRig(
    private val root: File, private val scope: CoroutineScope, private val io: CoroutineDispatcher,
    remoteVaults: Boolean = true,
    /** The rig whose process was killed: this one has its disk, servers and settings, and no memory of it. */
    killed: MoverRig? = null,
) {
    val filesDir = File(root, "app").apply { mkdirs() }
    val folder = File(root, "folder").apply { mkdirs() }
    val otherFolder = File(root, "other").apply { mkdirs() }

    val account = RemoteAccount("https://cloud.example.com/dav/", "alex", "secret")
    val server: FakeRemoteBackend = killed?.server ?: FakeRemoteBackend()
    val otherServer: FakeRemoteBackend = killed?.otherServer ?: FakeRemoteBackend()
    private fun serverOf(account: RemoteAccount) = if (account.isSameFolder(this.account)) server else otherServer

    var config: VaultConfig? = if (killed != null) killed.config else VaultConfig("v1", "folder", VaultBackend.Local(folder.path))
    private val vaults = HashMap<VaultConfig, Vault>()

    val localChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** The app's vault over [config]; one instance each, since the lock is in it. */
    fun vaultOf(config: VaultConfig): Vault = vaults.getOrPut(config) {
        when (val backend = config.backend) {
            is VaultBackend.Local -> Vault(JvmFileStore(File(backend.treeUri)))
            is VaultBackend.Remote -> Vault(RemoteVaultStore(config.id, JvmFileStore(vaultWorkingCopy(filesDir, config.id)), onChange = { localChanges.tryEmit(Unit) }))
        }
    }

    /** The vault that is on a server, or was last. */
    var serverVaultId: String = killed?.serverVaultId ?: "v1"
        private set
    val tree: File get() = vaultWorkingCopy(filesDir, serverVaultId)
    val vaultData: File get() = vaultDir(filesDir, serverVaultId)

    /** Fails every use of the login's key. */
    var keysFail = false
    private val keys: FakeKeys = killed?.keys ?: FakeKeys()
    val accounts = RemoteAccounts(
        filesDir, key = { if (keysFail) throw java.security.GeneralSecurityException() else keys(it) }, deleteKey = {},
    )
    val syncs = RemoteSyncs(accounts, io, remoteVaults) { vault, account ->
        val reconciler = Reconciler(vault.id, filesDir, serverOf(account), { vaultOf(vault) }, io)
        RemoteSync(vault.id, scope, reconciler, onPassDone = { _, result -> lastPass = result })
    }
    var lastPass: ReconcileResult? = null

    /** Makes the target folder of a move; [JvmFileStore] unless a test needs one that fails. */
    var openFolder: (String) -> FileStore = { JvmFileStore(File(it)) }
    var onVaultGone: suspend () -> Unit = {}
    var beforeSave: () -> Unit = {}
    val replaced = mutableListOf<VaultConfig>()

    val mover = VaultMover(
        filesDir, accounts, syncs,
        currentVault = { config },
        saveVault = {
            beforeSave()
            config = it
            if (it?.backend is VaultBackend.Remote) serverVaultId = it.id
        },
        vaultOf = ::vaultOf,
        reopenVault = { vaults.clear() },
        openFolder = { openFolder(it) },
        onVaultGone = { onVaultGone() },
        onVaultReplaced = { replaced += it },
        backend = ::serverOf,
        io = io,
    )

    suspend fun settle() = syncs.open(config)

    /** The vault is on [server] and in step with it. */
    suspend fun startOnServer(vararg files: Pair<String, String>) {
        config = VaultConfig.webDav().copy(id = "v1")
        accounts.connect("v1", account)
        files.forEach { (path, text) -> server.put(path, text) }
        settle()
        sync()
    }

    suspend fun sync(): ReconcileResult {
        lastPass = null
        syncs.current.value!!.syncNow("test")
        return lastPass!!
    }

    fun write(dir: File, path: String, text: String) = File(dir, path).apply { parentFile?.mkdirs() }.writeText(text)

    fun contents(dir: File): Map<String, String> = dir.walkTopDown().filter { it.isFile }
        .associate { it.relativeTo(dir).invariantSeparatorsPath to it.readText() }
}
