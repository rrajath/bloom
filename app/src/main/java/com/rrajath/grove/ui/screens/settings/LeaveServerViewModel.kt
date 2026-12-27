package com.rrajath.grove.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rrajath.grove.sync.remote.UnsyncedChanges
import com.rrajath.grove.sync.remote.VaultMover
import com.rrajath.grove.ui.vault.factory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Takes the vault off its server: Settings › Sync › Disconnect, and the switch to a local folder,
 * which also starts from the "Sync is off" banner. Works in builds that can't sync the vault.
 */
class LeaveServerViewModel(private val mover: VaultMover) : ViewModel() {
    val prompt = PendingChangesPrompt(viewModelScope, mover)

    private val _isChoosingFolder = MutableStateFlow(false)

    /** The folder picker has to open; [folderPickerOpened] once it does. */
    val isChoosingFolder: StateFlow<Boolean> = _isChoosingFolder

    private val chooseFolder: suspend (UnsyncedChanges) -> Boolean = {
        _isChoosingFolder.value = true
        true
    }

    fun disconnect() = prompt.ask(ServerChange.DISCONNECT, mover::disconnect)

    /** Asks about changes that aren't on the server, if there are any, then for the folder. */
    fun switchToFolder() = prompt.ask(ServerChange.LOCAL_FOLDER, chooseFolder)

    fun folderPickerOpened() {
        _isChoosingFolder.value = false
    }

    /**
     * Opens the folder [treeUri] in place of the server's vault. Asks first if there are changes
     * the user wasn't told about: they changed something meanwhile, or the process died behind the
     * folder picker.
     */
    fun pick(treeUri: String) = prompt.carryOut(ServerChange.LOCAL_FOLDER, chooseFolder) { told ->
        mover.switchToFolder(treeUri, told)
    }

    companion object {
        val Factory = factory { app -> LeaveServerViewModel(app.vaultMover) }
    }
}
