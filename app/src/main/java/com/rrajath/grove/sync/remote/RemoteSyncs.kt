package com.rrajath.grove.sync.remote

import com.rrajath.grove.BuildConfig
import com.rrajath.grove.vault.VaultBackend
import com.rrajath.grove.vault.VaultConfig
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Keeps a [RemoteSync] running for the configured vault while it is a remote one this build can
 * sync. At most one exists at a time: two would work from separate copies of the same sync state.
 */
class RemoteSyncs(
    private val accounts: RemoteAccounts,
    private val io: CoroutineDispatcher,
    private val remoteVaults: Boolean = BuildConfig.REMOTE_VAULTS,
    private val create: (VaultConfig, RemoteAccount) -> RemoteSync,
) {
    private val mutex = Mutex()
    private var vault: VaultConfig? = null

    /** The user just connected, which asks for a first sync in every sync mode. */
    private var connected = false

    private val _current = MutableStateFlow<RemoteSync?>(null)

    /** Null for a local vault, a vault whose sync is paused, or one whose login is missing. */
    val current: StateFlow<RemoteSync?> = _current

    private val _loginMissing = MutableStateFlow(false)

    /**
     * The vault is a remote one this build can sync, but its login can't be read, as on a restored
     * device. The address is gone with it, so the user has to go through setup again.
     */
    val loginMissing: StateFlow<Boolean> = _loginMissing

    private val _pausedVault = MutableStateFlow<String?>(null)

    /** The ID of the configured vault when it is a remote one this build can't sync ([VaultConfig.isSyncPaused]). */
    val pausedVault: StateFlow<String?> = _pausedVault

    /** Follows the vault setting. */
    suspend fun open(vault: VaultConfig?) = mutex.withLock {
        if (vault == this.vault) return@withLock
        stop()
        this.vault = vault
        start()
    }

    /**
     * Stores [account] for [vaultId] ([RemoteAccounts.connect]) with no pass running. A pass that
     * outlived the change would write what it remembers of the old server back, and against the new
     * one every file missing there would then count as deleted.
     */
    suspend fun connect(vaultId: String, account: RemoteAccount) {
        change {
            withContext(io) { accounts.connect(vaultId, account) }
            true
        }
    }

    /**
     * Runs [change], which stores another login for the vault, with no pass running and none
     * starting. Then syncs with the login that is stored. False if [change] says it changed nothing.
     */
    suspend fun change(change: suspend () -> Boolean): Boolean = withContext(NonCancellable) {
        mutex.withLock {
            stop()
            try {
                change().also { if (it) connected = true }
            } finally {
                start()
            }
        }
    }

    /**
     * Runs [leave], which takes the vault off its server or off the device, with no pass running
     * and none starting. If it returns false or throws, syncing goes on as before.
     */
    suspend fun leave(leave: suspend () -> Boolean): Boolean = withContext(NonCancellable) {
        mutex.withLock {
            stop()
            var hasLeft = false
            try {
                hasLeft = leave()
            } finally {
                if (!hasLeft) start()
            }
            hasLeft
        }
    }

    /** Changes the name of [vaultId]'s server. Sync goes on: nothing it uses changes. */
    suspend fun rename(vaultId: String, name: String) = mutex.withLock {
        withContext(io) { accounts.rename(vaultId, name) }
    }

    /** Replaces only the password of the current vault's login, then syncs. False if there is no login. */
    suspend fun signIn(password: String): Boolean {
        val vaultId = _current.value?.vaultId ?: return false
        val account = withContext(io) { accounts.load(vaultId) } ?: return false
        connect(vaultId, account.copy(password = password))
        return true
    }

    private suspend fun stop() {
        val old = _current.value
        _current.value = null
        _loginMissing.value = false
        _pausedVault.value = null
        old?.close()
    }

    private suspend fun start() {
        val vault = vault?.takeIf { it.backend is VaultBackend.Remote } ?: return
        if (vault.isSyncPaused(remoteVaults)) {
            _pausedVault.value = vault.id
            return
        }
        val account = withContext(io) { accounts.load(vault.id) }
        if (account == null) {
            _loginMissing.value = true
            return
        }
        val sync = create(vault, account)
        _current.value = sync
        if (connected) sync.request("connected") // i18n: sync log, stays English
        connected = false
    }
}
