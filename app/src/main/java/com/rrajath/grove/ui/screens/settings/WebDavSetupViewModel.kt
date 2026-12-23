package com.rrajath.grove.ui.screens.settings

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.sync.remote.RemoteAccount
import com.rrajath.grove.sync.remote.RemoteAccounts
import com.rrajath.grove.sync.remote.webdav.ConnectionFailure
import com.rrajath.grove.sync.remote.webdav.ConnectionResult
import com.rrajath.grove.sync.remote.webdav.parseWebDavAddress
import com.rrajath.grove.sync.remote.webdav.plainHttpProblem
import com.rrajath.grove.sync.remote.webdav.testConnection
import com.rrajath.grove.vault.VaultConfig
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
    /** The vault is on the server now; the screen closes. */
    val connected: Boolean = false,
) {
    val canTest: Boolean
        get() = !testing && address.isNotBlank() && username.isNotBlank() && password.isNotEmpty()

    /** Only what was tested can be saved: any edit clears [notice]. */
    val canConnect: Boolean get() = !testing && notice is SetupNotice.Works
}

/** Settings › Sync › WebDAV: connects the vault to a server folder, after testing it. */
class WebDavSetupViewModel(
    /**
     * Keeps the address and username when the process dies while the user fetches an app password
     * from another app. Never the password: saved state is written to disk unencrypted.
     */
    private val handle: SavedStateHandle,
    private val accounts: RemoteAccounts,
    /** Stores a login; [com.rrajath.grove.sync.remote.RemoteSyncs.connect] in the app. */
    private val connectAccount: suspend (vaultId: String, account: RemoteAccount) -> Unit,
    private val currentVault: suspend () -> VaultConfig?,
    private val saveVault: suspend (VaultConfig) -> Unit,
    private val io: CoroutineDispatcher,
    private val httpProblem: (HttpUrl) -> ConnectionFailure? = { plainHttpProblem(it) },
    private val test: suspend (RemoteAccount) -> ConnectionResult = { testConnection(it) },
) : ViewModel() {

    private val _state = MutableStateFlow(
        WebDavSetupState(address = handle[ADDRESS] ?: "", username = handle[USERNAME] ?: ""),
    )
    val state: StateFlow<WebDavSetupState> = _state.asStateFlow()

    private var testJob: Job? = null

    /** The http:// address the user agreed to use unencrypted. */
    private var confirmedHttp: String? = null

    init {
        if (_state.value.address.isEmpty() && _state.value.username.isEmpty()) {
            viewModelScope.launch {
                val stored = currentVault()?.let { withContext(io) { accounts.load(it.id) } } ?: return@launch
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

    fun connect() {
        val form = _state.value
        val url = parseWebDavAddress(form.address)
        if (!form.canConnect || url == null) return
        _state.update { it.copy(testing = true) }
        viewModelScope.launch {
            val saved = try {
                val vault = VaultConfig.webDav(previous = currentVault())
                connectAccount(vault.id, RemoteAccount(url.toString(), form.username, form.password))
                saveVault(vault)
                true
            } catch (_: IOException) {
                false
            } catch (_: GeneralSecurityException) {
                false
            }
            _state.update {
                it.copy(testing = false, connected = saved, notice = if (saved) it.notice else SetupNotice.NotSaved)
            }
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
                    accounts = app.remoteAccounts,
                    connectAccount = app.remoteSyncs::connect,
                    currentVault = { app.settingsRepository.current().vault },
                    saveVault = app.settingsRepository::setRemoteVault,
                    io = app.dispatchers.io,
                ) as T
            }
        }
    }
}
