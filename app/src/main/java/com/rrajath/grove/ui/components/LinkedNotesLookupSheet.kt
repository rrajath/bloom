package com.rrajath.grove.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rrajath.grove.R
import com.rrajath.grove.linkednotes.LookupSection
import com.rrajath.grove.ui.newbadge.MarkNewFeatureSeen
import com.rrajath.grove.ui.newbadge.NewAnchors
import com.rrajath.grove.ui.editor.AutoLinkHeadingSuggestion
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.util.UiText
import com.rrajath.grove.ui.vault.LinkedNotesLookupViewModel
import com.rrajath.grove.ui.vault.LookupContent
import com.rrajath.grove.ui.vault.LookupRow
import com.rrajath.grove.ui.vault.LookupSectionTitle
import com.rrajath.grove.ui.vault.LookupSectionUi
import com.rrajath.grove.ui.vault.LookupTarget
import com.rrajath.grove.ui.vault.LookupUiState
import com.rrajath.grove.ui.vault.OutlineToast
import com.rrajath.grove.ui.vault.TREE_EXPAND_MILLIS
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/** How long the "Couldn't find that note" toast stays up (the app's ~1.9s toast). */
private const val NOT_FOUND_TOAST_MILLIS = 1_900L

/**
 * The Linked Notes Lookup sheet (opened from a Notebooks dock slot): a search
 * field focused on open, then Recent / folder / Dailies sections of linked
 * notes nodes. Picking a node records it in Recent and hands its resolved
 * [LookupTarget] to [onOpen]; the caller closes the sheet and navigates. A node
 * that no longer exists keeps the sheet open with a toast. Dismissing (Back,
 * swipe, scrim) only calls [onDismiss]: Recent is untouched.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LinkedNotesLookupSheet(
    onOpen: (LookupTarget) -> Unit,
    onDismiss: () -> Unit,
    viewModel: LinkedNotesLookupViewModel = viewModel(factory = LinkedNotesLookupViewModel.Factory),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val query by viewModel.queryText.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var toast by remember { mutableStateOf<OutlineToast?>(null) }
    val currentOnOpen by rememberUpdatedState(onOpen)

    // Opening the sheet is reaching the feature: its NEW dots retire when the sheet closes.
    MarkNewFeatureSeen(NewAnchors.LINKED_NOTES_LOOKUP_SHEET)
    // A fresh query and the latest index snapshot each time the sheet opens.
    LaunchedEffect(Unit) { viewModel.refresh() }
    // Design D7: focus only once the show animation has settled. Requested any
    // earlier, the field can take focus before the sheet's window attaches and
    // the keyboard never appears.
    LaunchedEffect(Unit) {
        snapshotFlow { sheetState.currentValue }.first { it == SheetValue.Expanded }
        focusRequester.requestFocus()
        keyboard?.show()
    }
    LaunchedEffect(Unit) {
        viewModel.events.collect { target ->
            if (target == LookupTarget.NotFound) {
                toast = OutlineToast(UiText.res(R.string.linked_notes_lookup_not_found), System.nanoTime())
            } else {
                currentOnOpen(target)
            }
        }
    }
    LaunchedEffect(toast) {
        if (toast != null) {
            delay(NOT_FOUND_TOAST_MILLIS)
            toast = null
        }
    }

    GroveModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        toast = toast,
    ) {
        LinkedNotesLookupSheetContent(
            state = state,
            query = query,
            onQueryChange = viewModel::setQuery,
            onToggleSection = viewModel::toggleSection,
            onPick = viewModel::pick,
            focusRequester = focusRequester,
        )
    }
}

/**
 * The body of [LinkedNotesLookupSheet]: title, search field and the sectioned
 * list. Stateless, so screenshot plates render it outside the sheet's window.
 */
@Composable
internal fun LinkedNotesLookupSheetContent(
    state: LookupUiState,
    query: String,
    onQueryChange: (String) -> Unit,
    onToggleSection: (LookupSection) -> Unit,
    onPick: (LookupRow) -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
) {
    val c = MaterialTheme.grove
    Column(
        modifier
            .fillMaxSize()
            .imePadding()
            .padding(horizontal = 14.dp)
            .testTag("linked_notes_lookup_sheet"),
    ) {
        Text(
            stringResource(R.string.linked_notes_lookup_title),
            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp, color = c.ink,
        )
        Spacer(Modifier.height(12.dp))
        PickerSearchField(
            query = query,
            onQueryChange = onQueryChange,
            focusRequester = focusRequester,
            placeholder = stringResource(R.string.linked_notes_lookup_search_placeholder),
            modifier = Modifier.testTag("linked_notes_lookup_search"),
        )
        Spacer(Modifier.height(10.dp))

        val content = (state as? LookupUiState.Ready)?.content ?: return@Column
        if (content.isEmpty) {
            Text(
                stringResource(R.string.linked_notes_lookup_no_matches),
                fontFamily = PlexSans, fontSize = 13.sp, color = c.ink3,
                modifier = Modifier.padding(vertical = 12.dp).testTag("linked_notes_lookup_empty"),
            )
        } else {
            LookupList(content, onToggleSection, onPick, Modifier.weight(1f))
        }
    }
}

@Composable
private fun LookupList(
    content: LookupContent,
    onToggleSection: (LookupSection) -> Unit,
    onPick: (LookupRow) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier.testTag("linked_notes_lookup_list"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (section in content.sections) {
            item(key = "header:${section.section.storageKey}") {
                LookupSectionHeader(section, onClick = { onToggleSection(section.section) })
            }
            if (section.expanded) {
                items(section.rows, key = { "${section.section.storageKey}:${it.listKey}" }) { row ->
                    PickerRow(
                        icon = if (row.isHeading) null else notebookIcon(),
                        asterisk = row.isHeading,
                        title = row.node.title,
                        crumb = if (row.isHeading) row.fileTitle else null,
                        meta = null,
                        leadingSlot = 15.dp,
                        onClick = { onPick(row) },
                    )
                }
            }
        }
        item(key = "bottom-spacer") { Spacer(Modifier.height(4.dp)) }
    }
}

/** A list key unique within a section: file plus heading line (-1 for a file node). */
private val LookupRow.listKey: String
    get() = node.fileName + "#" + ((node as? AutoLinkHeadingSuggestion)?.lineIndex ?: -1)

/**
 * A section's header: a `▾` caret (turned to the reading direction while
 * collapsed), the history icon on Recent only (so a folder named "Recent"
 * can't pass for it), and the section name as typed.
 */
@Composable
private fun LookupSectionHeader(section: LookupSectionUi, onClick: () -> Unit) {
    val c = MaterialTheme.grove
    val label = when (val t = section.title) {
        LookupSectionTitle.Recent -> stringResource(R.string.linked_notes_lookup_recent)
        is LookupSectionTitle.Folder -> t.name ?: stringResource(R.string.linked_notes_lookup_whole_vault)
        is LookupSectionTitle.Dailies -> t.name
    }
    val closedAngle = if (LocalLayoutDirection.current == LayoutDirection.Rtl) 90f else -90f
    val caretRotation by animateFloatAsState(
        if (section.expanded) 0f else closedAngle,
        animationSpec = tween(TREE_EXPAND_MILLIS, easing = FastOutSlowInEasing),
        label = "lookupSectionCaret",
    )
    val stateText = stringResource(
        if (section.expanded) R.string.linked_notes_lookup_section_expanded else R.string.linked_notes_lookup_section_collapsed,
    )
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { stateDescription = stateText }
            .padding(horizontal = 4.dp, vertical = 6.dp)
            .testTag("linked_notes_lookup_header_${section.section.storageKey}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // A square box so the caret turns about its own center and stays level with the label.
        Box(Modifier.size(12.dp).rotate(caretRotation), contentAlignment = Alignment.Center) {
            Text("▾", fontFamily = PlexSans, fontSize = 10.sp, lineHeight = 10.sp, color = c.ink3) // i18n: glyph
        }
        Spacer(Modifier.width(6.dp))
        if (section.title == LookupSectionTitle.Recent) {
            Icon(historyIcon(), contentDescription = null, tint = c.ink3, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            label,
            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
            fontSize = 12.sp, letterSpacing = 0.07.em, color = c.ink3,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}
