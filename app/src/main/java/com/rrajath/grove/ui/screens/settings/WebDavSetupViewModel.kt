package com.rrajath.grove.ui.screens.settings

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.sync.remote.CopyProgress
import com.rrajath.grove.sync.remote.FolderCopyException
import com.rrajath.grove.sync.remote.MoveOnSummary
import com.rrajath.grove.sync.remote.RemoteAccount
import com.rrajath.grove.sync.remote.VaultMover
import com.rrajath.grove.sync.remote.webdav.ConnectionFailure
import com.rrajath.grove.sync.remote.webdav.ConnectionResult
import com.rrajath.grove.sync.remote.webdav.parseWebDavAddress
import com.rrajath.grove.sync.remote.webdav.plainHttpProblem
import com.rrajath.grove.sync.remote.webdav.testConnection
import com.rrajath.grove.vault.VaultBackend
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import java.io.IOException
import java.security.GeneralSecurityException

enum class AddressError { INVALID, PUBLIC_HTTP }

sealed interface SetupNotice {
    data class Works(val files: Int) : SetupNotice
    data class Failed(val failure: ConnectionFailure) : SetupNotice
    data object NotSaved : SetupNotice

    /** The vault's folder couldn't be copied; [path] names the file, if it was one. */
    data class NotCopied(val path: String?) : SetupNotice
}

data class WebDavSetupState(
    val address: String = "",
    val username: String = "",
    val password: String = "",
    val addressError: AddressError? = null,
    val notice: SetupNotice? = null,
    val testing: Boolean = false,
    /** Asking whether to go on without encryption. */
    val confirmHttp: Boolean = false,
    /** What moving the vault here would do; shown instead of the form until the user starts it. */
    val summary: MoveOnSummary? = null,
    /** Copying the vault's folder, once started from [summary]. */
    val copying: CopyProgress? = null,
    /** Connect was tapped and its first step isn't done yet. */
    val isPreparing: Boolean = false,
    /** The vault is on the server now; the screen closes. */
    val connected: Boolean = false,
) {
    val canTest: Boolean
        get() = !testing && !isPreparing && address.isNotBlank() && username.isNotBlank() && password.isNotEmpty()

    /** Only what was tested can be saved: any edit clears [notice]. */
    val canConnect: Boolean get() = !testing && !isPreparing && notice is SetupNotice.Works
}

/** Settings › Sync › WebDAV: connects the vault to a server folder, after testing it. */
class WebDavSetupViewModel(
    /**
     * Keeps the address and username when the process dies while the user fetches an app password
     * from another app. Never the password: saved state is written to disk unencrypted.
     */
    private val handle: SavedStateHandle,
    private val mover: VaultMover,
    private val io: CoroutineDispatcher,
    private val httpProblem: (HttpUrl) -> ConnectionFailure? = { plainHttpProblem(it) },
    private val test: suspend (RemoteAccount) -> ConnectionResult = { testConnection(it) },
) : ViewModel() {

    private val _state = MutableStateFlow(
        WebDavSetupState(address = handle[ADDRESS] ?: "", username = handle[USERNAME] ?: ""),
    )
    val state: StateFlow<WebDavSetupState> = _state.asStateFlow()

    /** Asks what to do with changes the old server doesn't have, before a new one is used. */
    val prompt = PendingChangesPrompt(viewModelScope, mover)

    private var testJob: Job? = null

    /** The http:// address the user agreed to use unencrypted. */
    private var confirmedHttp: String? = null

    init {
        if (_state.value.address.isEmpty() && _state.value.username.isEmpty()) {
            viewModelScope.launch {
                val stored = mover.account() ?: return@launch
                _state.update {
                    // Typing may have begun meanwhile.
                    if (it != WebDavSetupState()) it
                    else it.copy(address = stored.address, username = stored.username, password = stored.password)
                }
            }
        }
    }

    fun setAddress(value: String) {
        handle[ADDRESS] = value
        edit { it.copy(address = value, addressError = null) }
    }

    fun setUsername(value: String) {
        handle[USERNAME] = value
        edit { it.copy(username = value) }
    }

    fun setPassword(value: String) = edit { it.copy(password = value) }

    private fun edit(change: (WebDavSetupState) -> WebDavSetupState) {
        testJob?.cancel()
        _state.update { change(it).copy(notice = null, testing = false) }
    }

    fun testConnection() {
        val form = _state.value
        if (!form.canTest) return
        val url = parseWebDavAddress(form.address)
        if (url == null) {
            _state.update { it.copy(addressError = AddressError.INVALID, notice = null) }
            return
        }
        _state.update { it.copy(testing = true, notice = null, addressError = null) }
        testJob = viewModelScope.launch {
            if (!url.isHttps) {
                val problem = withContext(io) { httpProblem(url) }
                if (problem != null) return@launch showFailure(problem)
                if (confirmedHttp != url.toString()) {
                    _state.update { it.copy(testing = false, confirmHttp = true) }
                    return@launch
                }
            }
            when (val result = withContext(io) { test(RemoteAccount(url.toString(), form.username, form.password)) }) {
                is ConnectionResult.Works ->
                    _state.update { it.copy(testing = false, notice = SetupNotice.Works(result.files)) }
                is ConnectionResult.Failed -> showFailure(result.failure)
            }
        }
    }

    private fun showFailure(failure: ConnectionFailure) = _state.update {
        if (failure == ConnectionFailure.PUBLIC_HTTP) {
            it.copy(testing = false, addressError = AddressError.PUBLIC_HTTP)
        } else {
            it.copy(testing = false, notice = SetupNotice.Failed(failure))
        }
    }

    fun confirmUnencrypted() {
        confirmedHttp = parseWebDavAddress(_state.value.address)?.toString()
        _state.update { it.copy(confirmHttp = false) }
        testConnection()
    }

    fun cancelUnencrypted() = _state.update { it.copy(confirmHttp = false) }

    /**
     * Connects to the folder that was tested. A vault in a local folder is copied there, so the
     * user first sees what will happen ([WebDavSetupState.summary]). One on another server or
     * account first asks about changes that never reached that one.
     */
    fun connect() {
        val account = testedAccount() ?: return
        prepare(SetupNotice.NotSaved) {
            val vault = mover.vault()
            if (vault?.backend is VaultBackend.Local) {
                val summary = try {
                    mover.summary(account)
                } catch (_: IOException) {
                    // The vault's own folder or the server; the test tells which.
                    val result = withContext(io) { test(account) }
                    if (result is ConnectionResult.Failed) return@prepare showFailure(result.failure)
                    return@prepare _state.update { it.copy(notice = SetupNotice.NotCopied(null)) }
                }
                return@prepare _state.update { it.copy(summary = summary) }
            }
            val old = mover.account()
            if (old == null || old.isSameFolder(account)) return@prepare save(account)
            val change = if (old.address != account.address) ServerChange.ADDRESS else ServerChange.ACCOUNT
            prompt.ask(change) {
                prepareNow(SetupNotice.NotSaved) { save(account) }
                true
            }
        }
    }

    private fun testedAccount(): RemoteAccount? {
        val form = _state.value
        val url = parseWebDavAddress(form.address)?.takeIf { form.canConnect } ?: return null
        return RemoteAccount(url.toString(), form.username, form.password)
    }

    private suspend fun save(account: RemoteAccount) {
        mover.connect(account)
        _state.update { it.copy(connected = true) }
    }

    /** Starts the move [WebDavSetupState.summary] describes. */
    fun startMove() {
        val account = testedAccount() ?: return
        if (_state.value.summary == null) return
        moveJob = prepare(SetupNotice.NotCopied(null)) {
            mover.moveOnto(account) { progress -> _state.update { it.copy(copying = progress) } }
            _state.update { it.copy(connected = true) }
        }
    }

    /** Back from the summary to the form. Stops the copying: the vault is still the folder. */
    fun cancelMove() {
        moveJob?.cancel()
        _state.update { it.copy(summary = null) }
    }

    private var moveJob: Job? = null

    private fun prepare(onFailure: SetupNotice, block: suspend () -> Unit): Job =
        viewModelScope.launch { prepareNow(onFailure, block) }

    private suspend fun prepareNow(onFailure: SetupNotice, block: suspend () -> Unit) {
        fun fail(notice: SetupNotice) = _state.update { it.copy(notice = notice, summary = null) }
        _state.update { it.copy(isPreparing = true) }
        try {
            block()
        } catch (e: FolderCopyException) {
            fail(SetupNotice.NotCopied(e.path))
        } catch (_: IOException) {
            fail(onFailure)
        } catch (_: GeneralSecurityException) {
            fail(SetupNotice.NotSaved)
        } finally {
            _state.update { it.copy(isPreparing = false, copying = null) }
        }
    }

    companion object {
        private const val ADDRESS = "address"
        private const val USERNAME = "username"

        val Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                val app = extras[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as GroveApplication
                return WebDavSetupViewModel(
                    handle = extras.createSavedStateHandle(),
                    mover = app.vaultMover,
                    io = app.dispatchers.io,
                ) as T
            }
        }
    }
}
