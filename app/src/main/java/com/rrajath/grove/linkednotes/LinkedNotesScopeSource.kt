package com.rrajath.grove.linkednotes

import com.rrajath.grove.attach.AttachConfig
import com.rrajath.grove.attach.AttachConfigSource
import com.rrajath.grove.settings.LinkedNotesSystem
import com.rrajath.grove.settings.SettingsSource
import com.rrajath.grove.sync.SyncResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * The app's current [LinkedNotesScope], rebuilt from Settings § Linked Notes,
 * the attachment folder, and the vault's folders (design §6).
 *
 * A picked folder counts as missing only when it isn't on disk: renamed or
 * deleted outside Bloom. An empty folder is present. Before the first sync
 * pass ([syncPasses] still null) the folder reads Active without a check;
 * features find no files in the meantime, which is harmless. After that the
 * folder is checked again after every pass, so a folder deleted outside
 * Bloom is reported on the next sync, and one that comes back clears it.
 * The stored folder is never changed here; [SettingsSource] is read-only.
 *
 * Two answers keep the check cheap. `folderListed` says, as a live flow,
 * whether the index holds any file under the folder
 * (`IndexDao.anyNotebookUnderFlow` in the app): when it does, the folder is
 * there with no storage call. Only when it doesn't (an empty or a missing
 * folder, or an index being rebuilt) does `dirExists` ask the vault
 * (`FileStore.dirExists` in the app).
 */
class LinkedNotesScopeSource(
    settings: SettingsSource,
    attachConfig: AttachConfigSource,
    /** The last finished sync pass (`SyncTrigger.lastResult`): null before the first, then a new value per pass. */
    syncPasses: Flow<SyncResult?>,
    folderListed: (folder: String) -> Flow<Boolean>,
    dirExists: suspend (folder: String) -> Boolean,
    appScope: CoroutineScope,
) {
    private data class Inputs(
        val system: LinkedNotesSystem,
        val folder: String?,
        val attach: AttachConfig,
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    val scope: StateFlow<LinkedNotesScope> = combine(
        settings.settings,
        attachConfig.config,
    ) { s, attach ->
        Inputs(s.linkedNotesSystem, s.orgRoamFolder, attach ?: attachConfig.current())
    }
        .distinctUntilChanged()
        .flatMapLatest { inputs ->
            val present = LinkedNotesScope.of(inputs.system, inputs.folder, { true }, inputs.attach)
            val folder = (present.state as? LinkedNotesState.Active)?.folder
            if (folder.isNullOrEmpty()) {
                flowOf(present)
            } else {
                val missing = LinkedNotesScope(LinkedNotesState.FolderMissing(folder), inputs.attach)
                combine(syncPasses, folderListed(folder).distinctUntilChanged()) { pass, listed -> pass to listed }
                    .map { (pass, listed) ->
                        if (pass == null || listed || dirExists(folder)) present else missing
                    }
            }
        }
        .distinctUntilChanged()
        .stateIn(appScope, SharingStarted.Eagerly, LinkedNotesScope.Off)
}
