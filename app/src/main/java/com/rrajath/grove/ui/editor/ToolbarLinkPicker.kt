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
 * The toolbar `[[]]` long-press for editors backed by an [EditorViewModel] and a
 * [TextFieldState] (the [EditRegionScreen] editors and Dailies): hosts the
 * file/heading [LinkPickerSheet] and the "use the ID?" dialog, and splices the
 * picked link into [textState]. Returns the long-press callback to hand to
 * [EditorToolbar]'s `onLinkLongPress`.
 *
 * The selection is captured when the picker opens, so the pick replaces it (and
 * uses it as the description) even though the sheet takes focus from the field.
 */
@Composable
internal fun toolbarLinkPicker(
    viewModel: EditorViewModel,
    textState: TextFieldState,
    editingFile: String,
): () -> Unit {
    val linkPicker by viewModel.linkPicker.collectAsStateWithLifecycle()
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

    linkPicker?.let { r ->
        fun confirm(doc: OrgDocument, file: String, heading: OrgHeadline?) {
            viewModel.linkPickerCancel()
            when (val pick = resolveLinkPick(editingFile, doc, file, heading, pendingDesc)) {
                is LinkPick.Direct -> splice(pick.link)
                is LinkPick.AskId -> idChoice = pick.choice
            }
        }
        LinkPickerSheet(
            state = r,
            onQueryChange = viewModel::linkPickerQueryChange,
            onPickNotebook = viewModel::linkPickerPickNotebook,
            onDrillInto = viewModel::linkPickerDrillInto,
            onBack = viewModel::linkPickerBack,
            onCancel = viewModel::linkPickerCancel,
            onConfirmFileOrHeading = {
                val doc = r.pickedDoc
                val file = r.pickedFile
                if (doc != null && file != null) {
                    confirm(doc, file, r.path.lastOrNull()?.let { doc.headlineAtLine(it) })
                }
            },
            onSelectSearchResult = viewModel::linkPickerSelectSearchResult,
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
        viewModel.startLinkPicker()
    }
}
