package com.rrajath.grove.sync.remote

import com.rrajath.grove.vault.FileStore
import com.rrajath.grove.vault.RemoteVaultStore
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.vault.VaultBackend
import com.rrajath.grove.vault.VaultConfig
import com.rrajath.grove.vault.vaultWorkingCopy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Files whose changes haven't reached the server, as they were when the user was told about them. */
class UnsyncedChanges internal constructor(
    val files: Map<String, PendingChange>,
    /** Age and size of each file, null for a deleted one. */
    private val stamps: Map<String, String?>,
) {
    /** Whether [now] has no change that isn't in here, a further edit of the same file included. */
    internal fun covers(now: UnsyncedChanges): Boolean =
        now.files.keys.all { it in files && stamps[it] == now.stamps[it] }

    companion object {
        val NONE = UnsyncedChanges(emptyMap(), emptyMap())
    }
}

/**
 * Changes which vault is configured: a local folder, one on a server, or none on this device. Also
 * changes the server or login of the one that is on a server.
 *
 * A switch opens what the new place holds and never takes notes along. Nothing that exists only on
 * this device is deleted without the user giving it up.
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
    /** Opens the current vault's files anew, after its [RemoteVaultStore] was closed. */
    private val reopenVault: () -> Unit,
    private val openFolder: (treeUri: String) -> FileStore,
    /** Called once no vault is configured: waits until the app has closed the old one, and clears its index. */
    private val onVaultGone: suspend () -> Unit,
    /**
     * Called once the given vault has taken another one's place, or holds another server's notes:
     * waits until the app has it open, and clears what the app remembers of the old notes.
     */
    private val onVaultReplaced: suspend (VaultConfig) -> Unit,
    private val backend: (RemoteAccount) -> RemoteBackend,
    private val io: CoroutineDispatcher,
) {
    suspend fun vault(): VaultConfig? = currentVault()

    /** The login of the current vault, if it is on a server and its login can be read. */
    suspend fun account(): RemoteAccount? =
        serverVault()?.let { vault -> withContext(io) { accounts.load(vault.id) } }

    /** Changes what the user calls the current vault's server. */
    suspend fun rename(name: String) {
        serverVault()?.let { syncs.rename(it.id, name) }
    }

    private suspend fun serverVault(): VaultConfig? = currentVault()?.takeIf { it.backend is VaultBackend.Remote }

    // --- What isn't on the server yet

    /** What hasn't reached the server. Works in builds that can't sync the vault too. */
    suspend fun unsyncedChanges(): UnsyncedChanges {
        val vault = serverVault() ?: return UnsyncedChanges.NONE
        val sync = syncs.current.value?.takeIf { it.vaultId == vault.id }
        val files = sync?.pendingNow()
        return withContext(io) { stamped(vault, files ?: storedPendingChanges(filesDir, vault.id)) }
    }

    /** With no sync running, what is on disk is up to date. */
    private suspend fun storedChanges(vault: VaultConfig): UnsyncedChanges =
        withContext(io) { stamped(vault, storedPendingChanges(filesDir, vault.id)) }

    private fun stamped(vault: VaultConfig, files: Map<String, PendingChange>): UnsyncedChanges {
        val copy = WorkingCopy(vaultWorkingCopy(filesDir, vault.id))
        return UnsyncedChanges(files, files.keys.associateWith { path -> copy.stat(path)?.let { "${it.lastModified}:${it.size}" } })
    }

    /** How many files of the server's vault are on this device. */
    suspend fun fileCount(): Int = withContext(io) {
        serverVault()?.let { WorkingCopy(vaultWorkingCopy(filesDir, it.id)).list().size } ?: 0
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
     * Copies the files in [paths], or all when null, into the folder [treeUri]. Never changes a file
     * that is there already. Files that are gone are left out. Returns how many are there now.
     */
    suspend fun export(paths: Set<String>?, treeUri: String, onProgress: (CopyProgress) -> Unit = {}): Int =
        withContext(io) {
            val vault = serverVault() ?: return@withContext 0
            FolderCopy(vaultOf(vault).fileStore(), openFolder(treeUri), only = paths).copy(onProgress)
        }

    // --- Onto a server

    /** How many files the first sync would download from [account], those in subfolders included. */
    suspend fun filesOnServer(account: RemoteAccount): Int = withContext(io) {
        listServer(backend(account)).files.count { !isOwnCopy(it.path) }
    }

    /**
     * Puts the vault on the server of [account], where it holds only what is on that server.
     *
     * A local folder is replaced by a new vault and stays as it is. If this fails, the folder is
     * still the vault. A vault already on a server stays the same one: a new address or username
     * replaces its files, a new password nothing.
     *
     * Returns false, having changed nothing, when files would be replaced that have changes besides
     * [told], the ones the user agreed to lose.
     */
    suspend fun connect(account: RemoteAccount, told: UnsyncedChanges = UnsyncedChanges.NONE): Boolean {
        val old = currentVault()
        if (old?.backend is VaultBackend.Remote) return changeAccount(old, account, told)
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
        return true
    }

    private suspend fun changeAccount(vault: VaultConfig, account: RemoteAccount, told: UnsyncedChanges): Boolean {
        if (account()?.isSameFolder(account) == true) {
            syncs.connect(vault.id, account)
            return true
        }
        return withContext(NonCancellable) {
            val hasChanged = syncs.change {
                val old = vaultOf(vault)
                old.withWriteLock {
                    told.covers(storedChanges(vault)).also { if (it) replaceFiles(old, vault, account) }
                }
            }
            if (hasChanged) onVaultReplaced(vault)
            hasChanged
        }
    }

    private suspend fun replaceFiles(old: Vault, vault: VaultConfig, account: RemoteAccount) {
        // A save that waits for the lock would put a file of the old server among the new one's.
        close(old)
        try {
            withContext(io) { accounts.connect(vault.id, account) }
        } finally {
            reopenVault()
        }
    }

    private fun close(vault: Vault) {
        (vault.fileStore() as? RemoteVaultStore)?.close()
    }

    /** Deletes what is stored for a vault that isn't configured any more. What can't be deleted is never used. */
    private suspend fun deleteStored(vaultId: String) = withContext(io) {
        try {
            accounts.remove(vaultId)
        } catch (_: IOException) {
        }
    }

    // --- Off the server

    /**
     * Makes the folder [treeUri] the vault, as it is, and removes the server's vault from this
     * device. If this fails, the vault is still the server's, with nothing removed.
     *
     * Returns false, having changed nothing, when there are changes besides [told], the ones the
     * user agreed to lose.
     */
    suspend fun switchToFolder(treeUri: String, told: UnsyncedChanges): Boolean {
        val old = serverVault() ?: return true
        withContext(io) { openFolder(treeUri).checkRoot() }
        val folder = VaultConfig.local(treeUri)
        return leaveServer(old, told, next = folder) { onVaultReplaced(folder) }
    }

    /**
     * Removes the vault from this device: working copy, sync state and login. The server keeps its
     * files. Returns false, having changed nothing, when there are changes besides [told], the ones
     * the user agreed to lose.
     */
    suspend fun disconnect(told: UnsyncedChanges): Boolean {
        val old = serverVault() ?: return true
        return leaveServer(old, told, next = null) { onVaultGone() }
    }

    private suspend fun leaveServer(
        old: VaultConfig, told: UnsyncedChanges, next: VaultConfig?, onLeft: suspend () -> Unit,
    ): Boolean = syncs.leave {
        val vault = vaultOf(old)
        val isCovered = vault.withWriteLock {
            told.covers(storedChanges(old)).also {
                if (it) {
                    saveVault(next)
                    close(vault) // A save that waits for the lock fails, rather than being deleted unseen.
                }
            }
        }
        if (isCovered) {
            onLeft()
            deleteStored(old.id)
        }
        isCovered
    }
}
