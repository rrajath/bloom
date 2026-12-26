package com.rrajath.grove.sync.remote

import com.rrajath.grove.sync.RemoteConflicts
import com.rrajath.grove.vault.FileStore
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.vault.VaultBackend
import com.rrajath.grove.vault.VaultConfig
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** The vault can't leave the server while these notes are conflicted. */
class UnresolvedConflictsException(val notes: List<String>) : IOException("Unresolved conflicts")

/**
 * Changes which vault is configured: one on a server in place of a local folder, off the server into
 * a folder, to another server or login, or none on this device.
 *
 * Connecting a server never takes the local folder's notes along: the two are different vaults.
 * Nothing that exists only on this device is deleted without the user giving it up.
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
    /**
     * Called once the given vault has taken another one's place: waits until the app has it open,
     * and clears what the app remembers of the old one's notes.
     */
    private val onVaultReplaced: suspend (VaultConfig) -> Unit,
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

    /** How many files the first sync would download from [account], those in subfolders included. */
    suspend fun filesOnServer(account: RemoteAccount): Int = withContext(io) {
        listServer(backend(account)).files.count { !isOwnCopy(it.path) }
    }

    /**
     * Puts the vault on the server of [account]. A local folder is replaced by a new vault, which
     * holds only what is on the server; the folder stays as it is. If this fails, the folder is
     * still the vault. A vault already on a server only changes its address or login, and files not
     * on the old server go to the new one in its first sync.
     */
    suspend fun connect(account: RemoteAccount) {
        val old = currentVault()
        if (old?.backend is VaultBackend.Remote) {
            syncs.connect(old.id, account)
            saveVault(VaultConfig.webDav(previous = old))
            return
        }
        // Halfway, the login of a vault nobody configured would stay behind, or the old index.
        withContext(NonCancellable) {
            // Its own ID, so nothing an earlier vault left on this device can count as its files.
            val vault = VaultConfig.webDav()
            try {
                syncs.connect(vault.id, account)
                saveVault(vault)
            } catch (e: Throwable) {
                if (currentVault() == old) deleteStored(vault.id)
                throw e
            }
            if (old != null) {
                onVaultReplaced(vault)
                deleteStored(old.id)
            }
        }
    }

    /** Deletes what is stored for a vault that isn't configured any more. What can't be deleted is never used. */
    private suspend fun deleteStored(vaultId: String) = withContext(io) {
        try {
            accounts.remove(vaultId)
        } catch (_: IOException) {
        }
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
