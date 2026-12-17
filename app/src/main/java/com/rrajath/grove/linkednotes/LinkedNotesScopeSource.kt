package com.rrajath.grove.linkednotes

import com.rrajath.grove.attach.AttachConfig
import com.rrajath.grove.attach.AttachConfigSource
import com.rrajath.grove.settings.LinkedNotesSystem
import com.rrajath.grove.settings.SettingsSource
import com.rrajath.grove.sync.SyncResult
import kotlinx.coroutines.CancellationException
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
 * A picked folder is always [LinkedNotesState.Active]; whether it is on disk
 * only sets [LinkedNotesState.Active.exists], which drives the Linked Notes
 * page's neutral does-not-exist-yet hint (design §6). A folder that isn't
 * created yet, or was renamed or deleted outside Bloom, keeps features on;
 * they find no files until a note is written there. An empty folder exists.
 * Before the first sync pass ([syncPasses] still null) the folder reads as
 * existing without a check. After that it's checked again after every pass
 * and whenever the index gains or loses its last file under the folder, so
 * the first note written there clears the hint. A failed lookup reads as
 * present. The stored folder is never changed here; [SettingsSource] is read-only.
 *
 * Two answers keep the check cheap. `folderListed` says, as a live flow,
 * whether the index holds any file under the folder
 * (`IndexDao.anyNotebookUnderFlow` in the app): when it does, the folder is
 * there with no storage call. Only when it doesn't (an empty or a missing
 * folder not created yet, or an index being rebuilt) does `dirExists` ask the vault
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
                val notOnDisk = LinkedNotesScope(LinkedNotesState.Active(folder, exists = false), inputs.attach)
                combine(syncPasses, folderListed(folder).distinctUntilChanged()) { pass, listed -> pass to listed }
                    .map { (pass, listed) ->
                        if (pass == null || listed || onDisk(folder, dirExists)) present else notOnDisk
                    }
            }
        }
        .distinctUntilChanged()
        .stateIn(appScope, SharingStarted.Eagerly, LinkedNotesScope.Off)

    /** [dirExists], with a failed lookup read as present: the hint is only for a folder known to be absent. */
    private suspend fun onDisk(folder: String, dirExists: suspend (String) -> Boolean): Boolean =
        try {
            dirExists(folder)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            true
        }
}
