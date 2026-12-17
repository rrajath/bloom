package com.rrajath.grove.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrajath.grove.R
import com.rrajath.grove.capture.FilenameValidation
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.util.asString

/**
 * A vault-directory field with an inline autocomplete list of existing directories and
 * [FilenameValidation.errorForDirectory] inline errors, for a Roam template's target
 * directory. Same expanding-list shape as [NotebookFileField]. A blank [value] means the
 * vault root (or the folder [rootLabel] names), always offered as the first suggestion. Typing a directory that doesn't
 * exist yet is accepted as-is: it's created on the first capture into it, same as
 * [com.rrajath.grove.vault.Vault.createNotebook] already does for notebook files.
 *
 * With a [root], [value] is relative to that folder and the list offers only folders
 * under it, shown relative to it ([subfoldersOf]).
 */
@Composable
fun DirectoryField(
    value: String,
    onValueChange: (String) -> Unit,
    directories: List<String>,
    modifier: Modifier = Modifier,
    /** What a blank value means, shown as the first row: the vault root, or the folder it's relative to. */
    rootLabel: String = stringResource(R.string.directory_vault_root),
    placeholder: String = rootLabel,
    /** Vault-relative folder [value] is relative to ("" = the vault root); only folders under it are listed. */
    root: String = "",
) {
    val c = MaterialTheme.grove
    var menuOpen by remember { mutableStateOf(false) }
    val scoped = remember(directories, root) { subfoldersOf(root, directories) }
    val filteredDirectories by remember(scoped, value) {
        derivedStateOf {
            if (value.isBlank()) scoped
            else scoped.filter { it.contains(value, ignoreCase = true) }
        }
    }
    val error = FilenameValidation.errorForDirectory(value)

    Column(modifier) {
        OutlinedTextField(
            value = value,
            onValueChange = { onValueChange(it); menuOpen = true },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { state -> menuOpen = state.isFocused },
            isError = error != null,
            supportingText = {
                if (error != null) {
                    Text(error.asString(), color = c.red, fontFamily = PlexSans, fontSize = 12.sp)
                }
            },
            textStyle = TextStyle(fontFamily = PlexMono),
            placeholder = { Text(placeholder, fontFamily = PlexMono, color = c.ink3) },
            trailingIcon = {
                Text(
                    "▾", fontFamily = PlexMono, fontSize = 16.sp, color = c.ink2,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { menuOpen = !menuOpen }
                        .padding(8.dp),
                )
            },
        )
        AnimatedVisibility(menuOpen) {
            Column(
                Modifier
                    .padding(top = 6.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(13.dp))
                    .background(c.surface2)
                    .padding(6.dp)
                    .heightIn(max = 176.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    rootLabel, fontFamily = PlexMono, fontSize = 13.5.sp, color = c.ink,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(9.dp))
                        .clickable {
                            onValueChange("")
                            menuOpen = false
                        }
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                )
                filteredDirectories.forEach { dir ->
                    Text(
                        dir, fontFamily = PlexMono, fontSize = 13.5.sp, color = c.ink,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .clickable {
                                onValueChange(dir)
                                menuOpen = false
                            }
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}

/**
 * The folders in [directories] (vault-relative) that sit under [root], relative to it;
 * [root] itself is left out, since a blank value already means it. An empty [root] is
 * the vault root and keeps every folder.
 */
fun subfoldersOf(root: String, directories: List<String>): List<String> {
    val r = root.trim('/')
    if (r.isEmpty()) return directories
    return directories.mapNotNull { dir -> dir.trim('/').removePrefix("$r/").takeIf { it != dir.trim('/') && it.isNotEmpty() } }
}

/**
 * A pick-only vault-folder field with the same chrome as [DirectoryField], for
 * Settings § Linked Notes' folder. Typing only filters the list; the choice changes
 * only when a row is tapped, so [onPick] fires once per deliberate pick and the
 * caller can confirm it first. [selected] null means nothing picked yet (the field
 * shows [placeholder]); "" is the whole vault, offered as the first row as
 * [rootLabel]. A typed folder that isn't in [directories] (an empty folder made in
 * a file manager isn't indexed) is offered as a last "Use “…”" row; picking it
 * creates nothing on disk.
 *
 * [prefix] is a fixed, non-editable path the value is relative to (the Dailies
 * location's `custom/`), drawn by M3 on the start side so it mirrors in RTL. It shows
 * whenever the field holds a path: a picked subfolder, or a typed filter.
 */
@Composable
fun FolderPickerField(
    selected: String?,
    onPick: (String) -> Unit,
    directories: List<String>,
    rootLabel: String,
    placeholder: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    /** A line under the field (12sp, `ink2`, or `red` with [isError]), e.g. a prompt to pick a folder. */
    supportingText: String? = null,
    /** Fixed text before the value, e.g. `custom/`; null for none. */
    prefix: String? = null,
    /** Focusing the field opens its list, so [FocusRequester.requestFocus] opens it from outside. */
    focusRequester: FocusRequester = remember { FocusRequester() },
) {
    val c = MaterialTheme.grove
    val focusManager = LocalFocusManager.current
    var menuOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val display = when (selected) {
        null -> ""
        "" -> rootLabel
        else -> selected
    }
    val typed = query.trim().trim('/')
    val filtered by remember(directories, typed) {
        derivedStateOf {
            if (typed.isEmpty()) directories
            else directories.filter { it.contains(typed, ignoreCase = true) }
        }
    }
    val offerTyped = typed.isNotEmpty() && typed !in directories &&
        FilenameValidation.errorForDirectory(typed) == null

    val showPrefix = prefix != null &&
        (!selected.isNullOrEmpty() || (menuOpen && query.isNotEmpty()))

    fun pick(folder: String) {
        menuOpen = false
        query = ""
        focusManager.clearFocus()
        onPick(folder)
    }

    Column(modifier) {
        OutlinedTextField(
            // Closed, the field shows the choice; open, it's a filter box with the choice as its hint.
            value = if (menuOpen) query else display,
            onValueChange = { query = it; menuOpen = true },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester)
                .onFocusChanged { state ->
                    menuOpen = state.isFocused
                    if (!state.isFocused) query = ""
                },
            isError = isError,
            supportingText = supportingText?.let {
                { Text(it, color = if (isError) c.red else c.ink2, fontFamily = PlexSans, fontSize = 12.sp) }
            },
            textStyle = TextStyle(fontFamily = PlexMono),
            prefix = if (showPrefix) ({ Text(prefix.orEmpty(), fontFamily = PlexMono, color = c.ink2) }) else null,
            placeholder = { Text(display.ifEmpty { placeholder }, fontFamily = PlexMono, color = c.ink3) },
            trailingIcon = {
                Text(
                    "▾", fontFamily = PlexMono, fontSize = 16.sp, color = c.ink2,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { menuOpen = !menuOpen }
                        .padding(8.dp),
                )
            },
        )
        AnimatedVisibility(menuOpen) {
            Column(
                Modifier
                    .padding(top = 6.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(13.dp))
                    .background(c.surface2)
                    .padding(6.dp)
                    .heightIn(max = 176.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                FolderPickerRow(rootLabel, active = selected == "") { pick("") }
                filtered.forEach { dir -> FolderPickerRow(dir, active = selected == dir) { pick(dir) } }
                if (offerTyped) {
                    FolderPickerRow(stringResource(R.string.directory_use_typed, typed), active = false) { pick(typed) }
                }
            }
        }
    }
}

/** One [FolderPickerField] row; the current choice gets [DropdownPicker]'s `accentSoft` fill. */
@Composable
private fun FolderPickerRow(label: String, active: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.grove
    Text(
        label, fontFamily = PlexMono, fontSize = 13.5.sp, color = c.ink,
        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(if (active) c.accentSoft else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
    )
}
