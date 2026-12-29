package com.rrajath.grove.ui.editor

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.org.OrgHeadline
import com.rrajath.grove.ui.vault.headlineAtLine

/**
 * The toolbar `[[]]` long-press for editors backed by a [LinkPickerController] and a
 * [TextFieldState] (the [EditRegionScreen] editors, Dailies and capture): hosts the
 * file/heading [LinkPickerSheet] and the "use the ID?" dialog, and splices the
 * picked link into [textState]. Returns the long-press callback to hand to
 * [EditorToolbar]'s `onLinkLongPress`.
 *
 * The selection is captured when the picker opens, so the pick replaces it (and
 * uses it as the description) even though the sheet takes focus from the field.
 *
 * [editingFile] is the file the text is (or will be) saved in, which file links
 * are relative to; read when a target is picked, since a capture's can change as
 * its title is typed.
 */
@Composable
internal fun toolbarLinkPicker(
    picker: LinkPickerController,
    textState: TextFieldState,
    editingFile: () -> String,
): () -> Unit {
    val pickerState by picker.state.collectAsStateWithLifecycle()
    var pendingSel by remember { mutableStateOf<TextRange?>(null) }
    var pendingDesc by remember { mutableStateOf<String?>(null) }
    var idChoice by remember { mutableStateOf<LinkIdChoice?>(null) }

    fun splice(linkText: String) {
        val sel = pendingSel ?: textState.selection
        val lo = sel.min.coerceIn(0, textState.text.length)
        val hi = sel.max.coerceIn(lo, textState.text.length)
        textState.edit {
            replace(lo, hi, linkText)
            selection = TextRange(lo + linkText.length)
        }
        pendingSel = null
        pendingDesc = null
    }

    pickerState?.let { r ->
        fun confirm(doc: OrgDocument, file: String, heading: OrgHeadline?) {
            picker.cancel()
            when (val pick = resolveLinkPick(editingFile(), doc, file, heading, pendingDesc)) {
                is LinkPick.Direct -> splice(pick.link)
                is LinkPick.AskId -> idChoice = pick.choice
            }
        }
        LinkPickerSheet(
            state = r,
            onQueryChange = picker::queryChange,
            onPickNotebook = picker::pickNotebook,
            onDrillInto = picker::drillInto,
            onBack = picker::back,
            onCancel = picker::cancel,
            onConfirmFileOrHeading = {
                val doc = r.pickedDoc
                val file = r.pickedFile
                if (doc != null && file != null) {
                    confirm(doc, file, r.path.lastOrNull()?.let { doc.headlineAtLine(it) })
                }
            },
            onSelectSearchResult = picker::selectSearchResult,
            onConfirmHeading = { doc, file, heading -> confirm(doc, file, heading) },
        )
    }
    idChoice?.let { choice ->
        LinkIdChoiceDialog(
            choice = choice,
            onUseId = { idChoice = null; splice(choice.withId) },
            onUsePlain = { idChoice = null; splice(choice.withPlain) },
            onDismiss = { idChoice = null },
        )
    }

    return {
        val sel = textState.selection
        pendingSel = sel
        pendingDesc = if (sel.collapsed) null else textState.text.substring(sel.min, sel.max)
        picker.start()
    }
}
