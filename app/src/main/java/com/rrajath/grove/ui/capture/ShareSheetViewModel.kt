package com.rrajath.grove.ui.capture

import android.os.Bundle
import androidx.lifecycle.DEFAULT_ARGS_KEY
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.ShareIntake
import com.rrajath.grove.capture.ShareTemplateRules
import com.rrajath.grove.capture.SharedPayload
import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.org.OrgHeadline
import com.rrajath.grove.ui.vault.NoteRef
import com.rrajath.grove.ui.vault.relocateHeadline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Where the share sheet is in its life (design decision 2). */
sealed interface ShareSheetState {
    /** The sheet is showing and nothing has claimed the share yet. */
    data object Open : ShareSheetState

    /**
     * A one-tap template took the share; the sheet shows "Saved to <name>".
     * [saved] is where the entry landed, null until the write finishes.
     */
    data class SavedTemplate(
        val templateId: String,
        val templateName: String,
        val saved: ShareIntake.SavedEntry? = null,
    ) : ShareSheetState

    /** A template that needs input took the share; the Capture Editor is showing. */
    data class InEditor(val templateId: String) : ShareSheetState

    /** Nothing left to show: the activity finishes. */
    data object Closed : ShareSheetState
}

data class ShareSheetUi(val payload: SharedPayload, val state: ShareSheetState)

/**
 * Owns one share from arrival to resolution. The state and a single `resolved`
 * flag live in [handle], so the share survives process death and a restored
 * sheet never offers a share that was already claimed.
 *
 * The share the activity was launched with is [launchPayload], read again from
 * the launch intent each time, which the system keeps and hands back after
 * process death; it is never copied into [handle]. Only a share that replaces
 * it ([onNewShare]) is saved there, once. Saved state reaches the system in a
 * single binder transaction when the activity stops: three copies of a
 * 100,000-character share overflowed it and crashed the app.
 *
 * The share is resolved exactly once, and `resolved` alone decides that: the
 * first of [leave] (saves it to the default destination), "Don't Save"
 * ([discard]) or a template tap ([onTemplateTapped]) claims it, and every later
 * call finds it claimed. The state only says what to show. Every write runs on
 * [writeScope] (the application scope in production), so finishing the
 * activity can never cancel one in flight. All entry points are called on the
 * main thread, which is what makes the check-and-set of `resolved` atomic.
 */
class ShareSheetViewModel(
    private val handle: SavedStateHandle,
    /** The share in the activity's launch intent; [handle] holds one only once [onNewShare] replaced it. */
    private val launchPayload: SharedPayload,
    private val writeScope: CoroutineScope,
    /** Saves to the Settings › Sharing default ([com.rrajath.grove.capture.ShareIntake.consumeShare]). */
    private val saveToDefault: suspend (SharedPayload) -> Unit,
    /**
     * Expands and inserts a template that needs no input (the one-tap save,
     * [ShareIntake.saveToTemplate]); null when it couldn't be saved.
     */
    private val saveToTemplate: suspend (CaptureTemplate, SharedPayload) -> ShareIntake.SavedEntry?,
) : ViewModel() {

    private val _ui = MutableStateFlow(ShareSheetUi(restorePayload(), restoreState()))

    /** Starts at the restored state, never at [ShareSheetState.Open] for a claimed share. */
    val ui: StateFlow<ShareSheetUi> = _ui.asStateFlow()

    /**
     * Counts the shares this sheet has shown (bumped by [onNewShare]), so each
     * share's Capture Editor gets a view model of its own: one share's draft
     * bookkeeping must never touch the next share's capture.
     */
    val generation: Int get() = handle[KEY_GENERATION] ?: 0

    private var resolved: Boolean
        get() = handle[KEY_RESOLVED] ?: false
        set(value) {
            handle[KEY_RESOLVED] = value
        }

    /**
     * The user left the sheet any way other than "Don't Save" or a template:
     * dismissed it, pressed Back, or the activity stopped. From
     * [ShareSheetState.Open] the share goes to the default destination; from
     * the "Saved to" confirmation the sheet just closes. The editor handles its
     * own leaving, so this does nothing there.
     */
    fun leave() {
        if (_ui.value.state is ShareSheetState.InEditor) return
        if (!resolved) {
            resolved = true
            val payload = _ui.value.payload
            writeScope.launch { saveToDefault(payload) }
        }
        if (_ui.value.state != ShareSheetState.Closed) setState(ShareSheetState.Closed)
    }

    /** "Don't Save": close the sheet and write nothing. */
    fun discard() {
        if (resolved) return
        resolved = true
        setState(ShareSheetState.Closed)
    }

    /**
     * A template tile was tapped: the share now belongs to [template]. One that
     * needs input opens the editor; any other saves at once and shows the
     * confirmation.
     */
    fun onTemplateTapped(template: CaptureTemplate) {
        if (resolved) return
        resolved = true
        if (ShareTemplateRules.needsInput(template)) {
            setState(ShareSheetState.InEditor(template.id))
        } else {
            val payload = _ui.value.payload
            val claimed = ShareSheetState.SavedTemplate(template.id, template.name)
            setState(claimed)
            writeScope.launch {
                val saved = saveToTemplate(template, payload)
                // Only if the sheet still shows this confirmation (a new share may have replaced it).
                // A failed save was already reported to the user; the sheet just closes.
                val next = if (saved != null) claimed.copy(saved = saved) else ShareSheetState.Closed
                if (_ui.value.state == claimed) setState(next)
            }
        }
    }

    /**
     * A new share arrived while this one was showing (`onNewIntent`): an open
     * sheet is resolved as if left, then the sheet shows [payload]. A share
     * already claimed by a template needs nothing more. The host saves an open
     * editor's draft before calling this.
     */
    fun onNewShare(payload: SharedPayload) {
        leave()
        handle[KEY_GENERATION] = generation + 1
        handle[SharedPayload.EXTRA] = payload.toBundle()
        resolved = false
        _ui.value = ShareSheetUi(payload, ShareSheetState.Open)
        saveState(ShareSheetState.Open)
    }

    private fun setState(state: ShareSheetState) {
        _ui.update { it.copy(state = state) }
        saveState(state)
    }

    private fun saveState(state: ShareSheetState) {
        handle[KEY_STATE] = when (state) {
            ShareSheetState.Open -> STATE_OPEN
            is ShareSheetState.SavedTemplate -> STATE_SAVED_TEMPLATE
            is ShareSheetState.InEditor -> STATE_IN_EDITOR
            ShareSheetState.Closed -> STATE_CLOSED
        }
        handle[KEY_TEMPLATE_ID] = (state as? ShareSheetState.SavedTemplate)?.templateId
            ?: (state as? ShareSheetState.InEditor)?.templateId
        handle[KEY_TEMPLATE_NAME] = (state as? ShareSheetState.SavedTemplate)?.templateName
        val saved = (state as? ShareSheetState.SavedTemplate)?.saved
        handle[KEY_SAVED_FILE] = saved?.fileName
        handle[KEY_SAVED_LINE] = saved?.lineIndex
        handle[KEY_SAVED_TITLE] = saved?.title
        handle[KEY_SAVED_ID] = saved?.id
        handle[KEY_SAVED_TEXT] = saved?.entryText
        handle[KEY_SAVED_IGNORED] = saved?.ignored
    }

    private fun restoreSaved(): ShareIntake.SavedEntry? {
        val file = handle.get<String>(KEY_SAVED_FILE) ?: return null
        return ShareIntake.SavedEntry(
            fileName = file,
            lineIndex = handle[KEY_SAVED_LINE] ?: 0,
            title = handle[KEY_SAVED_TITLE] ?: "",
            id = handle[KEY_SAVED_ID],
            entryText = handle[KEY_SAVED_TEXT] ?: "",
            ignored = handle[KEY_SAVED_IGNORED] ?: false,
        )
    }

    private fun restorePayload(): SharedPayload =
        SharedPayload.fromBundle(handle[SharedPayload.EXTRA]) ?: launchPayload

    private fun restoreState(): ShareSheetState {
        val templateId = handle.get<String>(KEY_TEMPLATE_ID).orEmpty()
        return when (handle.get<String>(KEY_STATE)) {
            STATE_SAVED_TEMPLATE ->
                ShareSheetState.SavedTemplate(templateId, handle[KEY_TEMPLATE_NAME] ?: "", restoreSaved())
            STATE_IN_EDITOR -> ShareSheetState.InEditor(templateId)
            STATE_CLOSED -> ShareSheetState.Closed
            else -> ShareSheetState.Open
        }
    }

    companion object {
        /**
         * Production wiring: writes on [GroveApplication.appScope], through [ShareIntake].
         * [launchPayload] parses the activity's launch intent. The handle gets no
         * defaults: by default it starts from the intent's extras and saves them
         * all, `EXTRA_TEXT` included.
         */
        fun factory(launchPayload: () -> SharedPayload) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                val app = extras[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as GroveApplication
                val noDefaults = MutableCreationExtras(extras).apply { set(DEFAULT_ARGS_KEY, Bundle.EMPTY) }
                return ShareSheetViewModel(
                    handle = noDefaults.createSavedStateHandle(),
                    launchPayload = launchPayload(),
                    writeScope = app.appScope,
                    saveToDefault = { ShareIntake.consumeShare(app, it) },
                    saveToTemplate = { template, payload ->
                        ShareIntake.saveToTemplate(ShareIntake.Deps.forApp(app), template, payload)
                    },
                ) as T
            }
        }

        private const val KEY_STATE = "share_sheet_state"
        private const val KEY_TEMPLATE_ID = "share_sheet_template_id"
        private const val KEY_TEMPLATE_NAME = "share_sheet_template_name"
        private const val KEY_RESOLVED = "share_sheet_resolved"
        private const val KEY_GENERATION = "share_sheet_generation"
        private const val KEY_SAVED_FILE = "share_sheet_saved_file"
        private const val KEY_SAVED_LINE = "share_sheet_saved_line"
        private const val KEY_SAVED_TITLE = "share_sheet_saved_title"
        private const val KEY_SAVED_ID = "share_sheet_saved_id"
        private const val KEY_SAVED_TEXT = "share_sheet_saved_text"
        private const val KEY_SAVED_IGNORED = "share_sheet_saved_ignored"

        private const val STATE_OPEN = "open"
        private const val STATE_SAVED_TEMPLATE = "saved_template"
        private const val STATE_IN_EDITOR = "in_editor"
        private const val STATE_CLOSED = "closed"
    }
}

/**
 * The heading a one-tap save wrote, found again in [doc] as the file is now: by
 * its `:ID:` when it has one, else by title at its saved line or, when that line
 * now holds something else (a sync added a heading above it), the one heading
 * with that title. Null when it is gone or ambiguous.
 */
internal fun locateSavedEntry(doc: OrgDocument, saved: ShareIntake.SavedEntry): OrgHeadline? =
    saved.id?.let { doc.findById(it) } ?: doc.relocateHeadline(saved.lineIndex, saved.title)

/**
 * The note "Open in Editor" opens for [saved]: its heading where [doc] has it
 * now ([locateSavedEntry]), else the saved position as a best effort.
 */
internal fun savedEntryNoteRef(doc: OrgDocument?, saved: ShareIntake.SavedEntry): NoteRef {
    val found = doc?.let { locateSavedEntry(it, saved) }
    return NoteRef(saved.fileName, found?.lineIndex ?: saved.lineIndex, found?.id ?: saved.id)
}
