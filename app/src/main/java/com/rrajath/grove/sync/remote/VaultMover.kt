package com.rrajath.grove.sync.remote

import com.rrajath.grove.sync.RemoteConflicts
import com.rrajath.grove.vault.FileStore
import com.rrajath.grove.vault.JvmFileStore
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.vault.VaultBackend
import com.rrajath.grove.vault.VaultConfig
import com.rrajath.grove.vault.vaultWorkingCopy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** What the first sync will do, in files. Whether those on both sides differ, only that sync finds out. */
data class MoveOnSummary(val onlyHere: Int, val onlyOnServer: Int, val onBoth: Int)

/** The vault can't leave the server while these notes are conflicted. */
class UnresolvedConflictsException(val notes: List<String>) : IOException("Unresolved conflicts")

/**
 * Changes where the configured vault lives: onto a server, off it into a folder, to another server
 * or login, or off this device. The vault keeps its ID through all but the last.
 *
 * Nothing is deleted before the vault's files are safe somewhere else, except in [disconnect],
 * where the user gives them up.
 */
class VaultMover(
    private val filesDir: File,
    private val accounts: RemoteAccounts,
    private val syncs: RemoteSyncs,
    private val currentVault: suspend () -> VaultConfig?,
    /** Stores the vault setting; null leaves the app without a vault. */
    private val saveVault: suspend (VaultConfig?) -> Unit,
    /** The app's [Vault] over this vault, whose lock its writers take. Waits until the app has it open. */
    private val vaultOf: suspend (VaultConfig) -> Vault,
    private val openFolder: (treeUri: String) -> FileStore,
    /** Called once no vault is configured: waits until the app has closed the old one, and clears its index. */
    private val onVaultGone: suspend () -> Unit,
    private val backend: (RemoteAccount) -> RemoteBackend,
    private val io: CoroutineDispatcher,
) {
    suspend fun vault(): VaultConfig? = currentVault()

    /** The login of the current vault, if it is on a server and its login can be read. */
    suspend fun account(): RemoteAccount? =
        serverVault()?.let { vault -> withContext(io) { accounts.load(vault.id) } }

    private suspend fun serverVault(): VaultConfig? = currentVault()?.takeIf { it.backend is VaultBackend.Remote }

    // --- What isn't on the server yet

    /** Files whose changes here haven't reached the server. Works in builds that can't sync the vault too. */
    suspend fun pendingChanges(): Map<String, PendingChange> {
        val vault = serverVault() ?: return emptyMap()
        val sync = syncs.current.value?.takeIf { it.vaultId == vault.id }
        return sync?.pendingNow() ?: withContext(io) { storedPendingChanges(filesDir, vault.id) }
    }

    /** Whether the vault's server answers right now, so that [syncNow] has a chance. */
    suspend fun isServerReachable(): Boolean {
        if (syncs.current.value == null) return false
        val account = account() ?: return false
        return try {
            withContext(io) { backend(account).listFolder("") }
            true
        } catch (_: IOException) {
            false
        }
    }

    suspend fun syncNow() {
        syncs.current.value?.syncNow("manual") // i18n: sync log, stays English
    }

    /**
     * Copies the files in [paths] into the folder [treeUri], under new names where it has others
     * already. Files that are gone are left out. Returns how many are there now.
     */
    suspend fun export(paths: Set<String>, treeUri: String): Int = withContext(io) {
        var count = 0
        val vault = serverVault() ?: return@withContext 0
        FolderCopy(vaultOf(vault).fileStore(), openFolder(treeUri), only = paths)
            .copy(OnDifferent.LEAVE_THERE) { count = it.total }
        count
    }

    // --- Onto a server

    /** Compares the vault with the server folder of [account] by file names. Changes nothing. */
    suspend fun summary(account: RemoteAccount): MoveOnSummary = withContext(io) {
        val here = currentVault()?.let { vaultOf(it).fileStore().listAllRaw() }.orEmpty()
            .mapTo(HashSet()) { nameKey(it.name) }
        val there = listServer(backend(account)).files.map { it.path }.filterNot(::isOwnCopy)
            .mapTo(HashSet(), ::nameKey)
        val both = here.count { it in there }
        MoveOnSummary(onlyHere = here.size - both, onlyOnServer = there.size - both, onBoth = both)
    }

    /**
     * Copies the vault in a local folder into a working copy and puts it on the server of [account].
     * The first sync does the rest: it has nothing to go by, so it overwrites nothing. The folder
     * stays as it is. If this fails or is cancelled, the vault is still the folder.
     */
    suspend fun moveOnto(account: RemoteAccount, onProgress: (CopyProgress) -> Unit) = withContext(io) {
        val local = checkNotNull(currentVault()) { "No vault to move" }
        check(local.backend is VaultBackend.Local) { "The vault is on a server already" }
        val folder = vaultOf(local)
        val tree = vaultWorkingCopy(filesDir, local.id)
        // The app's private storage tells names apart that differ only in case, as the server does.
        val copy = FolderCopy(folder.fileStore(), JvmFileStore(tree), ignoreCase = false) { target, source ->
            // Notes keep their dates, and the index sees the same files it knows.
            if (source.lastModified > 0) File(tree, target).setLastModified(source.lastModified)
        }
        val moved = VaultConfig.webDav(previous = local)
        try {
            // Whatever an earlier move left behind must not be taken for this vault.
            accounts.remove(local.id)
            if (!tree.mkdirs()) throw IOException("Couldn't create the working copy")
            copy.copy(OnDifferent.OVERWRITE, onProgress = onProgress)
            withContext(NonCancellable) {
                folder.withWriteLock {
                    copy.catchUp()
                    syncs.connect(local.id, account)
                    saveVault(moved)
                }
            }
        } catch (e: Throwable) {
            withContext(NonCancellable) { if (currentVault() == local) runCatching { accounts.remove(local.id) } }
            throw e
        }
        withContext(NonCancellable) {
            val now = vaultOf(moved)
            // Writers that waited for the lock still wrote to the folder.
            try {
                folder.withWriteLock { now.withWriteLock { copy.catchUp() } }
            } catch (_: FolderCopyException) { // The change is still in the folder, which stays.
            }
        }
    }

    /**
     * Puts the vault on the server of [account] without copying a folder: there is no vault yet, or
     * it is on a server and only the address or login changes. Files not on the old server go to
     * the new one in its first sync.
     */
    suspend fun connect(account: RemoteAccount) {
        val vault = VaultConfig.webDav(previous = currentVault())
        syncs.connect(vault.id, account)
        saveVault(vault)
    }

    // --- Off the server

    /** The notes with a conflict the user can resolve in the app, by name. */
    suspend fun conflicts(): List<String> = withContext(io) {
        serverVault()?.let { conflictsIn(vaultOf(it)) }.orEmpty()
    }

    private suspend fun conflictsIn(vault: Vault): List<String> =
        vault.fileStore().list().map { it.name }.filter { it.endsWith(".org") }
            .mapNotNull { RemoteConflicts.baseName(it) }.distinct().sorted()

    /** Prepares the move into the folder [treeUri]. Nothing is written before [MoveOff.move]. */
    suspend fun moveOff(treeUri: String): MoveOff {
        val vault = checkNotNull(serverVault()) { "The vault isn't on a server" }
        return MoveOff(vault, treeUri, FolderCopy(vaultOf(vault).fileStore(), openFolder(treeUri)))
    }

    inner class MoveOff internal constructor(
        private val vault: VaultConfig,
        private val treeUri: String,
        private val copy: FolderCopy,
    ) {
        /** What to ask the user before [move]. */
        suspend fun questions(): CopyQuestions = withContext(io) { copy.questions() }

        /**
         * Copies the whole working copy, changes that never reached the server included, makes the
         * folder the vault, and deletes the working copy and login. If anything fails before the
         * switch, the vault is still the server's and [move] can be called again.
         *
         * Throws [UnresolvedConflictsException] when there is a conflict, also one that a sync
         * found while the files were being copied.
         */
        suspend fun move(
            onDifferent: OnDifferent, keepsName: Set<String>, onProgress: (CopyProgress) -> Unit,
        ) = withContext(io) {
            requireNoConflicts(vaultOf(vault))
            copy.copy(onDifferent, keepsName, onProgress)
            syncs.leave {
                val old = vaultOf(vault)
                val local = VaultConfig.local(treeUri, previous = vault)
                old.withWriteLock {
                    requireNoConflicts(old)
                    copy.catchUp()
                    saveVault(local)
                }
                vaultOf(local)
                try {
                    // Writers that waited for the lock still wrote to the working copy.
                    old.withWriteLock { copy.catchUp() }
                    accounts.remove(vault.id)
                } catch (_: IOException) { // The move is done. What couldn't be copied or deleted stays on disk.
                }
                true
            }
            Unit
        }

        private suspend fun requireNoConflicts(vault: Vault) {
            val notes = conflictsIn(vault)
            if (notes.isNotEmpty()) throw UnresolvedConflictsException(notes)
        }
    }

    /**
     * Removes the vault from this device: working copy, sync state and login. The server keeps its
     * files. Returns false, having changed nothing, when there are pending changes besides
     * [accepted], the ones the user agreed to lose.
     */
    suspend fun disconnect(accepted: Set<String>): Boolean {
        val vault = serverVault() ?: return true
        return syncs.leave {
            val isAccepted = vaultOf(vault).withWriteLock {
                val pending = withContext(io) { storedPendingChanges(filesDir, vault.id) }
                (pending.keys - accepted).isEmpty().also { if (it) saveVault(null) }
            }
            if (isAccepted) {
                onVaultGone()
                try {
                    withContext(io) { accounts.remove(vault.id) }
                } catch (_: IOException) { // Without its login and state, what is left never syncs.
                }
            }
            isAccepted
        }
    }
}
