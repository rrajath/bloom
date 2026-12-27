package com.rrajath.grove.ui.screens.settings

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.sync.remote.RemoteAccount
import com.rrajath.grove.sync.remote.UnsyncedChanges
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
    /** Asking whether to replace the local folder with the server, which holds this many files. */
    val confirmSwitch: Int? = null,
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

    /** Asks before the notes here are replaced by those of another server or account. */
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
     * Connects to the folder that was tested. In place of a local folder only once the user has
     * agreed ([WebDavSetupState.confirmSwitch], [confirmSwitch]). In place of another server or
     * account after [prompt] has asked, since the notes from there are replaced.
     */
    fun connect() {
        val account = testedAccount() ?: return
        prepare {
            if (mover.vault()?.backend is VaultBackend.Local) {
                val files = try {
                    mover.filesOnServer(account)
                } catch (_: IOException) {
                    // It passed the test before; testing again tells what is wrong now.
                    val result = withContext(io) { test(account) }
                    val failure = (result as? ConnectionResult.Failed)?.failure ?: ConnectionFailure.UNREACHABLE
                    return@prepare showFailure(failure)
                }
                // An edit meanwhile asks for another test, and this answer is about the old address.
                if (testedAccount(isPreparing = true) == account) _state.update { it.copy(confirmSwitch = files) }
                return@prepare
            }
            val old = mover.account()
            if (old?.isSameFolder(account) == true || mover.vault() == null) {
                save(account)
                return@prepare
            }
            // Without a readable login nobody knows whether it is the same server, so it asks too.
            val change = if (old?.address == account.address) ServerChange.ACCOUNT else ServerChange.ADDRESS
            prompt.ask(change) { told ->
                var isAnswered = true
                prepareNow { isAnswered = save(account, told) }
                isAnswered
            }
        }
    }

    private fun testedAccount(isPreparing: Boolean = false): RemoteAccount? {
        val form = _state.value
        if (form.notice !is SetupNotice.Works || form.testing || form.isPreparing != isPreparing) return null
        val url = parseWebDavAddress(form.address) ?: return null
        return RemoteAccount(url.toString(), form.username, form.password)
    }

    /** False if there are changes besides [told] that would be lost. */
    private suspend fun save(account: RemoteAccount, told: UnsyncedChanges = UnsyncedChanges.NONE): Boolean =
        mover.connect(account, told).also { isDone -> if (isDone) _state.update { it.copy(connected = true) } }

    /** Replaces the local folder with the server. */
    fun confirmSwitch() {
        val account = testedAccount() ?: return
        if (_state.value.confirmSwitch == null) return
        _state.update { it.copy(confirmSwitch = null) }
        prepare { save(account) }
    }

    fun cancelSwitch() = _state.update { it.copy(confirmSwitch = null) }

    private fun prepare(block: suspend () -> Unit): Job = viewModelScope.launch { prepareNow(block) }

    private suspend fun prepareNow(block: suspend () -> Unit) {
        _state.update { it.copy(isPreparing = true) }
        try {
            block()
        } catch (_: IOException) {
            _state.update { it.copy(notice = SetupNotice.NotSaved) }
        } catch (_: GeneralSecurityException) {
            _state.update { it.copy(notice = SetupNotice.NotSaved) }
        } finally {
            _state.update { it.copy(isPreparing = false) }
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
