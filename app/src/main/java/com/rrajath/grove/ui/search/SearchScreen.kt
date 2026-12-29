package com.rrajath.grove.ui.search

import androidx.compose.ui.res.pluralStringResource
import com.rrajath.grove.R
import androidx.annotation.StringRes
import com.rrajath.grove.ui.util.asString
import com.rrajath.grove.ui.util.backArrowGlyph
import com.rrajath.grove.ui.util.uppercaseForUi
import com.rrajath.grove.ui.attach.PreviewChip
import com.rrajath.grove.ui.attach.rememberPreviewChipText
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.EventBusy
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.PriorityHigh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.AlertDialog
import com.rrajath.grove.ui.components.GroveDropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rrajath.grove.org.INTRO_LINE_INDEX
import com.rrajath.grove.org.PlanningKind
import com.rrajath.grove.search.QuickStartOverrides
import com.rrajath.grove.search.SavedSearch
import com.rrajath.grove.search.Snippets
import com.rrajath.grove.ui.components.CustomDateRangePicker
import com.rrajath.grove.ui.components.GroveUndoSnackbar
import com.rrajath.grove.ui.components.Pill
import com.rrajath.grove.ui.components.PlanningDatesScreen
import com.rrajath.grove.ui.components.StatePickerSheet
import com.rrajath.grove.ui.components.SwipeAction
import com.rrajath.grove.ui.components.SwipeCommitRow
import com.rrajath.grove.ui.components.annotateOrgInline
import com.rrajath.grove.ui.components.ResultRowContent
import com.rrajath.grove.ui.components.ScrollJumpButtons
import com.rrajath.grove.ui.agenda.GroupHeader
import com.rrajath.grove.ui.components.notebookIcon
import com.rrajath.grove.ui.components.searchIcon
import com.rrajath.grove.ui.screens.IconGlyph
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.vault.NoteRef
import com.rrajath.grove.org.LocalDates
import java.time.LocalDate
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.text.style.TextOverflow
import com.rrajath.grove.ui.components.FlyUpPositionProvider
import com.rrajath.grove.clock.RunningClock
import com.rrajath.grove.ui.components.clock.RunningClockMark
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.ExperimentalLayoutApi

private val OPERATOR_CHIPS = listOf(
    "t.TAG", "i.STATE", "s.PERIOD", "d.PERIOD", "a.PERIOD", "c.PERIOD", "cr.PERIOD", "b.NOTEBOOK", "p.PRIORITY",
    "id.ID",
)


/** Full-text + faceted search, results grouped by file (design spec §9
 *  "Search B: panel"). Finding a specific note; for upcoming/overdue browsing
 *  see the dedicated Agenda screen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    initialQuery: String?,
    onBack: () -> Unit,
    onOpenNote: (NoteRef) -> Unit,
    /** A body/intro text match row: open that note in Read mode and reveal [bodyLineIndex]. */
    onOpenTextMatch: (NoteRef, bodyLineIndex: Int) -> Unit = { ref, _ -> onOpenNote(ref) },
    /** A result whose notebook file name matched the query: open that notebook's outline. */
    onOpenOutline: (fileName: String) -> Unit = {},
    /** A heading row's "Reveal" swipe cell: its notebook's outline, scrolled to it. */
    onShowInNotebook: (NoteRef) -> Unit = {},
    /**
     * Notebook to pin the search to on entry (the Outline's search action passes
     * the file you were reading). The pin is an ordinary notebook filter from
     * there on: the Filters sheet can point it at another file or widen it back
     * to all notebooks, and the mirrored `b.` token in the search field follows.
     */
    initialNotebook: String? = null,
    /** The vault's running clock, so its heading's result row shows a static mark. */
    runningClock: RunningClock? = null,
    viewModel: SearchViewModel = viewModel(factory = SearchViewModel.Factory),
) {
    val c = MaterialTheme.grove
    val state by viewModel.state.collectAsStateWithLifecycle()
    val savedSearches by viewModel.savedSearches.collectAsStateWithLifecycle()
    val keywords by viewModel.keywords.collectAsStateWithLifecycle()
    val snack by viewModel.snack.collectAsStateWithLifecycle()
    var advancedOpen by remember { mutableStateOf(false) }
    var filterPanelOpen by remember { mutableStateOf(false) }
    var saveDialogOpen by remember { mutableStateOf(false) }
    var statePickerFor by remember { mutableStateOf<SearchResult?>(null) }
    var schedulePickerFor by remember { mutableStateOf<SearchResult?>(null) }
    val focusRequester = remember { FocusRequester() }
    var fieldFocused by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    // Scrolling the results or hiding the keyboard ends "typing mode": the
    // field gives up focus, which hides the scope row (the meta row still
    // names any selected scope).
    val clearFocusOnScroll = remember(focusManager) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) focusManager.clearFocus()
                return Offset.Zero
            }
        }
    }
    val imeVisible = WindowInsets.isImeVisible
    var imeWasVisible by remember { mutableStateOf(false) }
    LaunchedEffect(imeVisible) {
        if (imeWasVisible && !imeVisible) focusManager.clearFocus()
        imeWasVisible = imeVisible
    }
    val listState = rememberLazyListState()
    // Saved along with the list position: the position is a row index, so a group
    // that re-expanded while a note was open would shift every row below it.
    val collapsedFiles = rememberSaveable(saver = CollapsedFilesSaver) { mutableStateMapOf() }

    // TextFieldValue (not the plain-String overload) so a programmatic change
    // (an operator chip tap or a Filters-panel selection mirroring into the
    // field) can place the cursor at the end instead of Compose's default of
    // resetting it to the start. Typed input keeps whatever selection the IME
    // reports; only changes that didn't originate from this field's own
    // onValueChange move the cursor.
    var fieldValue by remember { mutableStateOf(TextFieldValue(state.query)) }
    LaunchedEffect(state.query) {
        if (state.query != fieldValue.text) {
            fieldValue = TextFieldValue(state.query, selection = TextRange(state.query.length))
        }
    }

    // Restart the results at the top whenever a *query edit* produces a new
    // result set. Keying on the results (not the query) is deliberate: the query
    // updates on the keystroke but results land ~300ms later on the debounce, so
    // a query-keyed reset would scroll the stale list and the fresh one would
    // still inherit the old offset. Guarding on the query means a background
    // re-run (a sync finishing mid-search) doesn't yank the user off their spot.
    // Saveable, so coming back from an opened note isn't taken for a new query.
    var lastScrolledQuery by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(state.groups, state.days) {
        if (state.query != lastScrolledQuery) {
            listState.scrollToItem(0)
            lastScrolledQuery = state.query
        }
    }

    LaunchedEffect(initialQuery, initialNotebook) {
        val firstVisit = viewModel.enter(initialQuery, initialNotebook)
        // Returning from a note leaves the keyboard down, off the results.
        if (firstVisit && initialQuery.isNullOrBlank()) focusRequester.requestFocus()
    }

    // First back press (system gesture or the in-screen arrow) clears back to the
    // blank quick-start view rather than leaving the screen; only a blank state
    // pops the nav stack straight to the previous screen.
    val handleBack = { if (!state.isBlank) viewModel.resetToBlank() else onBack() }
    BackHandler(enabled = !state.isBlank, onBack = { viewModel.resetToBlank() })

    CompositionLocalProvider(LocalSearchRunningClock provides runningClock) {
    Scaffold(containerColor = c.bg) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            // Search field row
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconGlyph(backArrowGlyph(), onClick = handleBack)
                Row(
                    Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(c.surface)
                        .border(1.dp, c.line, RoundedCornerShape(13.dp))
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(searchIcon(), contentDescription = null, tint = c.ink3, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    BasicTextField(
                        value = fieldValue,
                        onValueChange = { new ->
                            fieldValue = new
                            viewModel.onQueryChange(new.text)
                        },
                        singleLine = true,
                        textStyle = TextStyle(fontFamily = PlexSans, fontSize = 15.sp, color = c.ink),
                        cursorBrush = SolidColor(c.accent),
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(focusRequester)
                            .onFocusChanged { fieldFocused = it.isFocused }
                            .testTag("search_field"),
                    )
                    if (state.query.isNotEmpty()) {
                        Text(
                            "×", fontFamily = PlexMono, fontSize = 15.sp, color = c.ink3,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { viewModel.onQueryChange("") }
                                .padding(4.dp),
                        )
                    }
                }
                if (state.query.isNotBlank()) {
                    Box {
                        IconGlyph("☆", onClick = { saveDialogOpen = true })
                        if (saveDialogOpen) {
                            SaveSearchDropdown(
                                savedSearches = savedSearches,
                                onDismiss = { saveDialogOpen = false },
                                onSaveOrOverwrite = viewModel::saveOrOverwriteSearch,
                            )
                        }
                    }
                }
            }

            if (fieldFocused) {
                SearchScopeRow(
                    scopes = state.scopes,
                    linkedNotesAvailable = state.linkedNotesAvailable,
                    onToggle = viewModel::toggleScope,
                )
            }

            // Meta row: result count on the left (hidden until there's an active
            // query/filter to count), Advanced toggle on the right.
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Counts are left out while a large search shows its first page:
                // the exact numbers follow a moment later in the same run.
                if (!state.isBlank && !state.countsPending) {
                    val summary = stringResource(
                        R.string.search_result_summary,
                        pluralStringResource(R.plurals.search_result_count, state.resultCount, state.resultCount),
                        pluralStringResource(R.plurals.search_notebook_count, state.notebookCount, state.notebookCount),
                    )
                    val scopeName = scopeSummary(state.scopes)
                    Text(
                        if (scopeName == null) summary
                        else stringResource(R.string.search_result_summary_with_scope, summary, scopeName),
                        fontFamily = PlexSans, fontSize = 12.sp, color = c.ink2,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                AdvancedToggle(active = advancedOpen, onClick = { advancedOpen = !advancedOpen })
            }

            if (advancedOpen) {
                AdvancedPanel(onChipTap = { op ->
                    viewModel.onQueryChange((state.query.trim() + " " + op.substringBefore('.') + ".").trim())
                })
            }

            val rowActions = ResultRowActions(
                onOpenNote = onOpenNote,
                onOpenTextMatch = onOpenTextMatch,
                onShowInNotebook = onShowInNotebook,
                onOpenStatePicker = { statePickerFor = it },
                onOpenSchedulePicker = { schedulePickerFor = it },
                onMarkDone = { viewModel.markDone(it.fileName, it.lineIndex, it.title) },
            )
            Box(Modifier.weight(1f).fillMaxWidth().nestedScroll(clearFocusOnScroll)) {
                when {
                    state.isBlank -> BlankState(
                        quickCounts = state.quickCounts,
                        activeStates = state.activeStates,
                        savedSearches = savedSearches,
                        onQuick = viewModel::applyQuickFilter,
                        onQuickQuery = viewModel::applyQuickQuery,
                        onSavedTap = viewModel::submit,
                        onRenameSaved = viewModel::renameSavedSearch,
                        onDeleteSaved = viewModel::deleteSavedSearch,
                    )
                    state.days?.isEmpty() ?: state.groups.isEmpty() ->
                        NoResultsState(onOpenFilters = { filterPanelOpen = true })
                    state.days != null -> DayResultsList(
                        listState = listState,
                        days = state.days!!,
                        matchedTerms = state.matchedTerms,
                        actions = rowActions,
                    )
                    else -> GroupedResultsList(
                        listState = listState,
                        groups = state.groups,
                        matchedTerms = state.matchedTerms,
                        collapsedFiles = collapsedFiles,
                        onOpenOutline = onOpenOutline,
                        actions = rowActions,
                    )
                }
                ScrollJumpButtons(
                    listState = listState,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                )
                GroveUndoSnackbar(
                    snack = snack,
                    onUndo = viewModel::undo,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
                )
            }

            FiltersBar(activeCount = state.filters.activeCount, onClick = { filterPanelOpen = true })
        }
    }
    }

    if (filterPanelOpen) {
        FilterPanel(
            filters = state.filters,
            catalog = state.catalog,
            resultCount = state.resultCount.takeUnless { state.countsPending },
            onToggleTag = viewModel::toggleTag,
            onToggleState = viewModel::toggleState,
            onTogglePriority = viewModel::togglePriority,
            onSetScheduled = viewModel::setScheduledPreset,
            onSetScheduledRange = viewModel::setScheduledRange,
            onSetDeadline = viewModel::setDeadlinePreset,
            onSetDeadlineRange = viewModel::setDeadlineRange,
            onSetActive = viewModel::setActivePreset,
            onSetActiveRange = viewModel::setActiveRange,
            onSetClosed = viewModel::setClosedPreset,
            onSetClosedRange = viewModel::setClosedRange,
            onSetCreated = viewModel::setCreatedPreset,
            onSetCreatedRange = viewModel::setCreatedRange,
            onToggleNotebook = viewModel::toggleNotebook,
            onClearNotebooks = viewModel::clearNotebooks,
            onClear = viewModel::clearFilters,
            onDismiss = { filterPanelOpen = false },
        )
    }

    statePickerFor?.let { result ->
        StatePickerSheet(
            title = result.title,
            keywords = keywords,
            current = result.keyword,
            onPick = { keyword ->
                viewModel.setState(result.fileName, result.lineIndex, result.title, keyword)
                statePickerFor = null
            },
            onDismiss = { statePickerFor = null },
        )
    }

    schedulePickerFor?.let { result ->
        PlanningDatesScreen(
            title = result.title,
            scheduled = result.scheduledTs,
            deadline = result.deadlineTs,
            active = result.activeTs,
            focus = PlanningKind.SCHEDULED,
            onDismiss = { schedulePickerFor = null },
            onConfirm = { sched, dead, active ->
                viewModel.setPlanningDates(result.fileName, result.lineIndex, result.title, sched, dead, active)
                schedulePickerFor = null
            },
        )
    }
}

/** One entry in the star button's dropdown: a saved search, or a Quick Start card ([quickStartId] set). */
private data class SaveTarget(val name: String, val quickStartId: String? = null)

/**
 * Star button's searchable dropdown: types continuously filter the combined
 * list of saved searches and quick-start card labels; picking one asks to
 * overwrite it, typing a name not in the list saves it as new. A Quick Start
 * card is overwritten by its id, so its translated label never has to match.
 */
@Composable
private fun SaveSearchDropdown(
    savedSearches: List<SavedSearch>,
    onDismiss: () -> Unit,
    onSaveOrOverwrite: (name: String, quickStartId: String?) -> Unit,
) {
    val c = MaterialTheme.grove
    var typed by remember { mutableStateOf("") }
    var confirmTarget by remember { mutableStateOf<SaveTarget?>(null) }
    val cardTargets = QuickStarts.Card.entries.map { SaveTarget(stringResource(it.labelRes), it.id) }
    val allTargets = remember(savedSearches, cardTargets) {
        val saved = savedSearches.filterNot { it.id in QuickStartOverrides.ids }.map { SaveTarget(it.name) }
        (cardTargets + saved).distinctBy { it.name.lowercase() }
    }
    val filtered = remember(typed, allTargets) {
        if (typed.isBlank()) allTargets else allTargets.filter { it.name.contains(typed, ignoreCase = true) }
    }
    val exactMatch = allTargets.any { it.name.equals(typed, ignoreCase = true) }

    GroveDropdownMenu(expanded = true, onDismissRequest = onDismiss) {
        Column(Modifier.width(230.dp).padding(horizontal = 12.dp, vertical = 6.dp)) {
            OutlinedTextField(
                value = typed,
                onValueChange = { typed = it },
                singleLine = true,
                placeholder = { Text(stringResource(R.string.search_save_name_hint), fontFamily = PlexSans, color = c.ink3, fontSize = 13.sp) },
                textStyle = TextStyle(fontFamily = PlexSans, fontSize = 13.sp, color = c.ink),
                modifier = Modifier.fillMaxWidth(),
            )
            if (typed.isNotBlank() && !exactMatch) {
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.search_save_as, typed),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = c.accent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onSaveOrOverwrite(typed, null); onDismiss() }
                        .padding(horizontal = 8.dp, vertical = 9.dp),
                )
            }
            if (filtered.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                HorizontalDivider(color = c.line)
                filtered.forEach { target ->
                    Text(
                        target.name,
                        fontFamily = PlexSans, fontSize = 13.sp, color = c.ink,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { confirmTarget = target }
                            .padding(horizontal = 8.dp, vertical = 9.dp),
                    )
                }
            }
        }
    }

    confirmTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmTarget = null },
            containerColor = c.surface,
            title = { Text(stringResource(R.string.search_overwrite_title, target.name), fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, color = c.ink) },
            text = {
                Text(
                    stringResource(R.string.search_overwrite_body),
                    fontFamily = PlexSans, fontSize = 13.sp, color = c.ink2,
                )
            },
            confirmButton = {
                TextButton(onClick = { onSaveOrOverwrite(target.name, target.quickStartId); confirmTarget = null; onDismiss() }) {
                    Text(stringResource(R.string.search_overwrite_confirm), color = c.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmTarget = null }) { Text(stringResource(R.string.action_cancel), color = c.ink2) }
            },
        )
    }
}

@Composable
private fun AdvancedToggle(active: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.grove
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) c.accent else c.surface2)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            "⚑ " + stringResource(R.string.search_advanced),
            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 12.sp,
            color = if (active) c.accentInk else c.ink2,
        )
    }
}

/** One line per operator, shown from the (i) button (see [AdvancedPanel]). */
private class OperatorHelp(
    /** Query syntax, shown as typed; null when the token itself has words to translate ([tokenRes]). */
    val token: String?,
    @StringRes val desc: Int,
    @StringRes val tokenRes: Int? = null,
)

// i18n-begin: operator tokens are query syntax
private val OPERATOR_LEGEND = listOf(
    OperatorHelp(null, R.string.search_op_and, tokenRes = R.string.search_op_and_token),
    OperatorHelp("OR", R.string.search_op_or),
    OperatorHelp("( … )", R.string.search_op_group),
    OperatorHelp(". prefix", R.string.search_op_not),
    OperatorHelp("\"…\"", R.string.search_op_quote),
    OperatorHelp("o.PROP", R.string.search_op_sort),
    OperatorHelp("t.TAG / tn.TAG", R.string.search_op_tag),
    OperatorHelp("i.STATE", R.string.search_op_state),
    OperatorHelp("it.TYPE", R.string.search_op_state_type),
    OperatorHelp("b.NOTEBOOK", R.string.search_op_notebook),
    OperatorHelp("id.PREFIX", R.string.search_op_id),
    OperatorHelp("p. / ps.", R.string.search_op_priority),
    OperatorHelp("s./d./cr.DAY", R.string.search_op_day),
    OperatorHelp("c./e.DAY", R.string.search_op_closed_event),
    OperatorHelp("X.OP.DAY", R.string.search_op_compare),
    OperatorHelp("now / Nh", R.string.search_op_moment),
    OperatorHelp("overdue / none", R.string.search_op_overdue_none),
)
// i18n-end

@Composable
private fun AdvancedPanel(onChipTap: (String) -> Unit) {
    val c = MaterialTheme.grove
    var legendOpen by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(13.dp))
            .padding(13.dp),
    ) {
        // The header is exactly the label's height, its line box trimmed to the
        // glyphs, so the card's 13dp top inset reads the same as the 13dp under
        // the chips. The ⓘ button is taller (13sp + 4dp padding): it lays out
        // as zero-height and overhangs the row, centred on the label, instead
        // of pushing the label down.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.search_operators), fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                fontSize = 11.5.sp, lineHeight = 11.5.sp, color = c.ink2,
                style = TextStyle(
                    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
                ),
                modifier = Modifier.weight(1f),
            )
            Box(
                Modifier.layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    layout(placeable.width, 0) { placeable.place(0, -placeable.height / 2) }
                },
            ) {
                Text(
                    "ⓘ", fontFamily = PlexMono, fontSize = 13.sp, color = c.ink3,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { legendOpen = true }
                        .padding(4.dp),
                )
                GroveDropdownMenu(expanded = legendOpen, onDismissRequest = { legendOpen = false }) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        OPERATOR_LEGEND.forEach { op ->
                            val token = op.token ?: stringResource(op.tokenRes!!)
                            val desc = stringResource(op.desc)
                            Text(
                                buildAnnotatedString {
                                    withStyle(SpanStyle(fontFamily = PlexMono, fontWeight = FontWeight.SemiBold, color = c.ink)) {
                                        append(token)
                                    }
                                    withStyle(SpanStyle(fontFamily = PlexSans, color = c.ink2)) {
                                        append("  $desc")
                                    }
                                },
                                fontSize = 12.sp,
                                modifier = Modifier.padding(vertical = 3.dp),
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OPERATOR_CHIPS.forEach { OpChip(it, onChipTap) }
        }
    }
}

@Composable
private fun OpChip(label: String, onTap: (String) -> Unit) {
    val c = MaterialTheme.grove
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(c.surface2)
            .clickable { onTap(label) }
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(label, fontFamily = PlexMono, fontSize = 11.sp, color = c.ink2)
    }
}

@Composable
private fun FiltersBar(activeCount: Int, onClick: () -> Unit) {
    val c = MaterialTheme.grove
    Column {
        HorizontalDivider(color = c.line)
        Row(Modifier.fillMaxWidth().background(c.surface).padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(13.dp))
                    .background(c.accent)
                    .clickable(onClick = onClick)
                    .padding(vertical = 13.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.FilterList, contentDescription = null, tint = c.accentInk, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(9.dp))
                Text(stringResource(R.string.search_filters_title), fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp, color = c.accentInk)
                if (activeCount > 0) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .defaultMinSize(minWidth = 19.dp, minHeight = 19.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(c.accentInk)
                            .padding(horizontal = 5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("$activeCount", fontFamily = PlexMono, fontWeight = FontWeight.Bold, fontSize = 11.sp, color = c.accent)
                    }
                }
            }
        }
    }
}

@Composable
private fun NoResultsState(onOpenFilters: () -> Unit) {
    val c = MaterialTheme.grove
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 52.dp)
            .testTag("search_empty"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.search_no_results_title), fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = c.ink)
        Text(
            stringResource(R.string.search_no_results_body),
            fontFamily = PlexSans, fontSize = 12.5.sp, color = c.ink2, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 7.dp),
        )
        Box(
            Modifier
                .padding(top = 16.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(c.surface2)
                .clickable(onClick = onOpenFilters)
                .padding(horizontal = 17.dp, vertical = 10.dp),
        ) {
            Text(stringResource(R.string.search_open_filters), fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = c.ink)
        }
    }
}

private data class QuickCard(
    val icon: ImageVector,
    val label: String,
    val meta: String,
    val fg: Color,
    val bg: Color,
    val onClick: () -> Unit,
)

@Composable
private fun BlankState(
    quickCounts: QuickCounts,
    activeStates: List<String>,
    savedSearches: List<SavedSearch>,
    onQuick: (SearchFilters) -> Unit,
    onQuickQuery: (String) -> Unit,
    onSavedTap: (String) -> Unit,
    onRenameSaved: (id: String, name: String) -> Unit,
    onDeleteSaved: (id: String) -> Unit,
) {
    val c = MaterialTheme.grove
    // A card whose id has been overwritten (star button, save dropdown) runs its
    // saved query text via onQuickQuery instead of its built-in search, so
    // "overwrite" changes what the card itself searches for. A built-in that is
    // a filter preset goes through onQuick so the Filters chips light up. See
    // [QuickStarts] (shared with the Agenda widget) and [QuickStartOverrides].
    fun open(card: QuickStarts.Card) {
        val override = QuickStarts.overrideQuery(card, savedSearches)
        val filters = QuickStarts.builtInFilters(card, activeStates)
        when {
            override != null -> onQuickQuery(override)
            filters != null -> onQuick(filters)
            else -> onQuickQuery(QuickStarts.builtInQuery(card, activeStates))
        }
    }
    val cards = listOf(
        QuickCard(
            Icons.Filled.PriorityHigh, stringResource(QuickStarts.Card.OVERDUE.labelRes),
            pluralStringResource(R.plurals.search_quick_overdue_meta, quickCounts.overdue, quickCounts.overdue), c.red, c.redSoft,
        ) { open(QuickStarts.Card.OVERDUE) },
        QuickCard(
            Icons.Filled.Schedule, stringResource(QuickStarts.Card.TODAY.labelRes),
            pluralStringResource(R.plurals.search_quick_today_meta, quickCounts.today, quickCounts.today), c.amber, c.amberSoft,
        ) { open(QuickStarts.Card.TODAY) },
        QuickCard(
            Icons.Filled.CheckBoxOutlineBlank, stringResource(QuickStarts.Card.OPEN_TASKS.labelRes),
            pluralStringResource(R.plurals.search_quick_open_meta, quickCounts.openTasks, quickCounts.openTasks),
            c.blue, c.blueSoft,
        ) { open(QuickStarts.Card.OPEN_TASKS) },
        QuickCard(
            Icons.Filled.EventBusy, stringResource(QuickStarts.Card.UNSCHEDULED.labelRes),
            pluralStringResource(R.plurals.search_quick_unscheduled_meta, quickCounts.unscheduled, quickCounts.unscheduled),
            c.synTag, c.accentSoft,
        ) { open(QuickStarts.Card.UNSCHEDULED) },
    )
    // Override rows are surfaced only through their Quick Start card above, not
    // as a second entry in the list below.
    val listedSavedSearches = remember(savedSearches) { savedSearches.filterNot { it.id in QuickStartOverrides.ids } }
    var menuTarget by remember { mutableStateOf<SavedSearch?>(null) }
    var renameTarget by remember { mutableStateOf<SavedSearch?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp)) {
        Text(
            stringResource(R.string.search_section_quick_start).uppercaseForUi(),
            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, letterSpacing = 0.07.em, color = c.ink3,
            modifier = Modifier.padding(top = 4.dp, bottom = 10.dp),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickCardView(cards[0], Modifier.weight(1f))
            QuickCardView(cards[1], Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickCardView(cards[2], Modifier.weight(1f))
            QuickCardView(cards[3], Modifier.weight(1f))
        }

        if (listedSavedSearches.isNotEmpty()) {
            Text(
                stringResource(R.string.search_section_saved).uppercaseForUi(),
                fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, letterSpacing = 0.07.em, color = c.ink3,
                modifier = Modifier.padding(top = 18.dp, bottom = 6.dp),
            )
            listedSavedSearches.forEach { saved ->
                Box {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .combinedClickable(
                                onClick = { onSavedTap(saved.query) },
                                onLongClick = { menuTarget = saved },
                            )
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        // Top, not CenterVertically: centering against the whole two-line
                        // Column (title + query) sinks the star between the lines instead of
                        // level with the title.
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text("★", fontFamily = PlexSans, fontSize = 14.sp, color = c.accent)
                        Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)) {
                            Text(saved.name, fontFamily = PlexSans, fontWeight = FontWeight.Medium, fontSize = 14.sp, color = c.ink)
                            Text(
                                saved.query, fontFamily = PlexMono, fontSize = 11.sp, color = c.ink3,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                    GroveDropdownMenu(
                        expanded = menuTarget?.id == saved.id,
                        onDismissRequest = { menuTarget = null },
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_rename), fontFamily = PlexSans, color = c.ink) },
                            onClick = { menuTarget = null; renameTarget = saved },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_delete), fontFamily = PlexSans, color = c.red) },
                            onClick = { menuTarget = null; onDeleteSaved(saved.id) },
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }

    renameTarget?.let { target ->
        var name by remember(target.id) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = c.surface,
            title = {
                Text(stringResource(R.string.search_rename_title), fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, color = c.ink)
            },
            text = {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.search_rename_hint), fontFamily = PlexSans, color = c.ink3) },
                    textStyle = TextStyle(fontFamily = PlexSans, color = c.ink),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRenameSaved(target.id, name)
                        renameTarget = null
                    },
                    enabled = name.isNotBlank(),
                ) { Text(stringResource(R.string.action_rename), color = c.accent, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text(stringResource(R.string.action_cancel), color = c.ink2) }
            },
        )
    }
}

@Composable
private fun QuickCardView(card: QuickCard, modifier: Modifier = Modifier) {
    val c = MaterialTheme.grove
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(14.dp))
            .clickable(onClick = card.onClick)
            .padding(horizontal = 13.dp, vertical = 12.dp),
    ) {
        Box(
            Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(card.bg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(card.icon, contentDescription = null, tint = card.fg, modifier = Modifier.size(16.dp))
        }
        Text(
            card.label, fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.ink,
            modifier = Modifier.padding(top = 10.dp),
        )
        Text(card.meta, fontFamily = PlexSans, fontSize = 11.5.sp, color = c.ink2, modifier = Modifier.padding(top = 3.dp))
    }
}

/** Keeps the names of the collapsed notebooks; an expanded one is the default. */
private val CollapsedFilesSaver = listSaver<SnapshotStateMap<String, Boolean>, String>(
    save = { files -> files.filterValues { it }.keys.toList() },
    restore = { names -> mutableStateMapOf<String, Boolean>().apply { names.forEach { put(it, true) } } },
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupedResultsList(
    listState: LazyListState,
    groups: List<SearchFileGroup>,
    matchedTerms: List<String>,
    collapsedFiles: SnapshotStateMap<String, Boolean>,
    onOpenOutline: (fileName: String) -> Unit,
    actions: ResultRowActions,
) {
    var openRowKey by remember { mutableStateOf<String?>(null) }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .testTag("search_results_list"),
    ) {
        groups.forEach { group ->
            val collapsed = collapsedFiles[group.fileName] == true
            stickyHeader(key = "file-${group.fileName}") {
                FileGroupHeader(
                    fileName = group.fileName,
                    count = group.rows.size,
                    isNameMatch = group.hasFileRow,
                    collapsed = collapsed,
                    onToggle = { collapsedFiles[group.fileName] = !collapsed },
                )
            }
            if (group.hasFileRow) {
                // Stays visible even when the group is collapsed: it is the
                // file itself matching, not one of the line matches.
                item(key = "filematch-${group.fileName}", contentType = "filematch") {
                    FileMatchRow(
                        fileName = group.fileName,
                        nameMatch = group.nameMatch,
                        showDivider = group.rows.isNotEmpty() && !collapsed,
                        onOpen = { onOpenOutline(group.fileName) },
                    )
                }
            }
            if (!collapsed) {
                itemsIndexed(
                    group.rows,
                    key = { _, row -> "${group.fileName}-${row.key}" },
                    contentType = { _, row -> if (row is SearchRow.Heading) "heading" else "text" },
                ) { index, row ->
                    if (index > 0) HorizontalDivider(color = MaterialTheme.grove.line)
                    when (row) {
                        // Only a heading can take a TODO state or a date, so only
                        // heading rows get the swipe actions.
                        is SearchRow.Heading -> {
                            val rowKey = "${group.fileName}-${row.key}"
                            ResultSwipeRow(
                                result = row.result,
                                matchedTerms = matchedTerms,
                                actions = actions,
                                isOpen = { openRowKey == rowKey },
                                onOpenChanged = { open ->
                                    if (open) openRowKey = rowKey
                                    else if (openRowKey == rowKey) openRowKey = null
                                },
                            )
                        }
                        // Open the heading (or intro note) directly in Read mode, scrolled
                        // to and highlighting the matched body line.
                        is SearchRow.Text -> TextMatchRow(row.snippet, row.chips, group.fileName, row.lineIndex, matchedTerms) {
                            actions.onOpenTextMatch(NoteRef(group.fileName, row.lineIndex), row.bodyLineIndex)
                        }
                    }
                }
            }
        }
    }
}

/** What a heading result row's tap and swipe cells do, shared by both result layouts. */
private class ResultRowActions(
    val onOpenNote: (NoteRef) -> Unit,
    val onOpenTextMatch: (NoteRef, Int) -> Unit,
    val onShowInNotebook: (NoteRef) -> Unit,
    val onOpenStatePicker: (SearchResult) -> Unit,
    val onOpenSchedulePicker: (SearchResult) -> Unit,
    val onMarkDone: (SearchResult) -> Unit,
)

/**
 * A heading result wrapped in its swipe actions, Agenda-style. Left-to-right:
 * a long swipe marks an open task done (Orgzly's swipe-to-done); a partial
 * swipe settles open as [Done | State]. On a heading with nothing to complete
 * (no keyword, or already done) State is the only action and fires on
 * release. Right-to-left: a long swipe schedules; a partial swipe shows
 * [Reveal | Schedule] (Reveal opens the heading in its notebook's outline).
 */
@Composable
private fun ResultSwipeRow(
    result: SearchResult,
    matchedTerms: List<String>,
    actions: ResultRowActions,
    isOpen: () -> Boolean,
    onOpenChanged: (Boolean) -> Unit,
) {
    val c = MaterialTheme.grove
    val ref = NoteRef(result.fileName, result.lineIndex)
    val bookIcon = notebookIcon()
    val canMarkDone = result.keyword != null && !result.isDone
    val forceClose by remember { derivedStateOf { !isOpen() } }
    val state = SwipeAction("⟳", stringResource(R.string.search_swipe_state), c.amber, c.amberSoft) { actions.onOpenStatePicker(result) }
    val done = SwipeAction(label = stringResource(R.string.swipe_done), fg = c.green, bg = c.greenSoft, icon = Icons.Default.Check) {
        actions.onMarkDone(result)
    }
    SwipeCommitRow(
        leftAction = if (canMarkDone) done else state,
        leftSecondaryAction = if (canMarkDone) state else null,
        rightAction = SwipeAction(
            label = stringResource(R.string.search_swipe_schedule),
            fg = c.blue,
            bg = c.blueSoft,
            icon = Icons.Outlined.CalendarMonth,
        ) { actions.onOpenSchedulePicker(result) },
        rightSecondaryAction = SwipeAction(label = stringResource(R.string.swipe_reveal), fg = c.accent, bg = c.accentSoft, icon = bookIcon) {
            actions.onShowInNotebook(ref)
        },
        forceClose = forceClose,
        onOpenChanged = onOpenChanged,
        onTap = { actions.onOpenNote(ref) },
        // Agenda's row radius, so the swipe underlay and flood get rounded ends too.
        shape = RoundedCornerShape(12.dp),
    ) {
        val running = LocalSearchRunningClock.current
        SearchResultRow(
            result, matchedTerms,
            isClocking = running != null && running.fileName == result.fileName && running.lineIndex == result.lineIndex,
        )
    }
}

/** The running clock, provided by [SearchScreen] so result rows deep in the list can mark it. */
private val LocalSearchRunningClock = compositionLocalOf<RunningClock?> { null }

/**
 * The `ad.N` layout: day sections (Overdue first) under the Agenda's
 * [GroupHeader], heading rows only. Headers scroll with the list, as on the
 * Agenda screen. A note can sit in several sections (an event spanning days).
 */
@Composable
private fun DayResultsList(
    listState: LazyListState,
    days: List<SearchDayGroup>,
    matchedTerms: List<String>,
    actions: ResultRowActions,
) {
    var openRowKey by remember { mutableStateOf<String?>(null) }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .testTag("search_results_list"),
    ) {
        days.forEach { day ->
            val rowKeys = dayRowKeys(day)
            item(key = "day-${day.key}", contentType = "dayHeader") {
                Box(Modifier.padding(top = 10.dp)) { GroupHeader(day.label.asString(), day.results.size) }
            }
            itemsIndexed(
                day.results,
                key = { i, _ -> rowKeys[i] },
                contentType = { _, _ -> "heading" },
            ) { index, result ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.grove.line)
                val rowKey = rowKeys[index]
                ResultSwipeRow(
                    result = result,
                    matchedTerms = matchedTerms,
                    actions = actions,
                    isOpen = { openRowKey == rowKey },
                    onOpenChanged = { open ->
                        if (open) openRowKey = rowKey
                        else if (openRowKey == rowKey) openRowKey = null
                    },
                )
            }
        }
    }
}

@Composable
private fun FileGroupHeader(
    fileName: String,
    count: Int,
    isNameMatch: Boolean,
    collapsed: Boolean,
    onToggle: () -> Unit,
) {
    val c = MaterialTheme.grove
    val angle by animateFloatAsState(if (collapsed) -90f else 0f, label = "groupCaret")
    Row(
        Modifier
            .fillMaxWidth()
            .background(c.bg)
            .clickable(onClick = onToggle)
            .padding(vertical = 9.dp, horizontal = 6.dp),
        // Top, not CenterVertically: the caret sits level with the file name,
        // not between it and the folder/count line.
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            "▾", fontFamily = PlexSans, fontSize = 11.sp, color = c.ink3,
            modifier = Modifier.padding(top = 1.dp).graphicsLayer { rotationZ = angle },
        )
        Spacer(Modifier.width(9.dp))
        // Two lines so a long (e.g. timestamped roam) name wraps on its own line
        // instead of squeezing the count into a one-letter-wide column.
        Column(Modifier.weight(1f)) {
            val folder = fileName.substringBeforeLast('/', missingDelimiterValue = "")
            val label = when {
                count == 0 && isNameMatch -> stringResource(R.string.search_file_match)
                else -> pluralStringResource(R.plurals.search_match_count, count, count)
            }
            Text(
                fileName.substringAfterLast('/'),
                fontFamily = PlexMono, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp, color = c.ink,
            )
            Text(
                if (folder.isEmpty()) label else "$folder/ · $label",
                fontFamily = PlexSans, fontSize = 11.5.sp, color = c.ink3,
                modifier = Modifier.padding(top = 1.dp),
            )
        }
    }
}

/**
 * The synthetic first row of a group whose notebook *file name* matched the
 * query (see [FilenameMatch]). Tapping it opens that notebook's outline. Shown
 * even when the group is collapsed, and it is the only row when no line inside
 * the file matched.
 */
@Composable
private fun FileMatchRow(
    fileName: String,
    /** Null when the file matched on a filter (e.g. its `#+filetags:`), not its name. */
    nameMatch: FilenameMatch?,
    showDivider: Boolean,
    onOpen: () -> Unit,
) {
    val c = MaterialTheme.grove
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onOpen)
                .padding(start = 16.dp, top = 10.dp, end = 11.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                notebookIcon(),
                contentDescription = null,
                tint = c.accent,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    highlightedFileName(fileName, nameMatch?.ranges.orEmpty(), c),
                    fontFamily = PlexMono,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    color = c.ink,
                )
                // A title hit shows the matched #+title: (highlighted) in place of
                // the generic subtitle, since the base name may not contain the words.
                val titled = nameMatch?.takeIf { it.title != null }
                if (titled != null) {
                    Text(
                        highlightedText(titled.title.orEmpty(), titled.titleRanges, c),
                        fontFamily = PlexSans,
                        fontSize = 11.5.sp,
                        color = c.ink3,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 1.dp),
                    )
                } else {
                    Text(
                        stringResource(if (nameMatch != null) R.string.search_notebook_name_match else R.string.search_notebook_level_match),
                        fontFamily = PlexSans,
                        fontSize = 11.5.sp,
                        color = c.ink3,
                        modifier = Modifier.padding(top = 1.dp),
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text("›", fontFamily = PlexMono, fontSize = 15.sp, color = c.ink3)
        }
        if (showDivider) HorizontalDivider(color = c.line)
    }
}

/** The base file name with the query-matched offsets emphasised. */
private fun highlightedFileName(
    fileName: String,
    ranges: List<IntRange>,
    c: com.rrajath.grove.ui.theme.GroveColors,
): AnnotatedString = highlightedText(fileName.substringAfterLast('/'), ranges, c)

/** [base] with the query-matched offsets [ranges] emphasised. */
private fun highlightedText(
    base: String,
    ranges: List<IntRange>,
    c: com.rrajath.grove.ui.theme.GroveColors,
): AnnotatedString {
    return buildAnnotatedString {
        append(base)
        ranges.forEach { range ->
            val start = range.first.coerceIn(0, base.length)
            val end = (range.last + 1).coerceIn(start, base.length)
            if (end > start) {
                addStyle(
                    SpanStyle(color = c.amber, background = c.amberSoft, fontWeight = FontWeight.SemiBold),
                    start, end,
                )
            }
        }
    }
}

private enum class PillKind { SCHEDULED, DEADLINE, ACTIVE, CLOSED, CREATED }

@Composable
private fun DatePillText(label: String, overdue: Boolean, kind: PillKind) {
    val c = MaterialTheme.grove
    val (fg, bg) = when {
        // Bare active timestamps are events, never overdue-styled.
        kind == PillKind.ACTIVE -> c.violet to c.violetSoft
        overdue -> c.red to c.redSoft
        kind == PillKind.DEADLINE -> c.amber to c.amberSoft
        else -> c.blue to c.blueSoft
    }
    val icon = when (kind) {
        PillKind.DEADLINE -> Icons.Filled.Flag
        PillKind.ACTIVE -> Icons.Filled.Circle
        else -> Icons.Outlined.CalendarMonth
    }
    Row(
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(bg).padding(horizontal = 7.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(if (kind == PillKind.ACTIVE) 7.5.dp else 10.5.dp),
        )
        Text(
            label,
            fontFamily = PlexMono, fontWeight = FontWeight.SemiBold, fontSize = 10.5.sp, color = fg,
        )
    }
}

/**
 * Renders org inline markup (links show their description, not `[[url][desc]]`; rows are
 * themselves clickable so links are styled-only, not independently tappable) and overlays
 * search-term highlighting on top, computed against the already-rendered text so positions
 * stay correct even when link syntax shortens it.
 */
private fun highlightedOrgText(text: String, terms: List<String>, c: com.rrajath.grove.ui.theme.GroveColors): AnnotatedString {
    val base = annotateOrgInline(text, c)
    val highlights = Snippets.highlightRanges(base.text, terms)
    if (highlights.isEmpty()) return base
    return buildAnnotatedString {
        append(base)
        highlights.forEach { range ->
            addStyle(searchMatchStyle(c), range.first, (range.last + 1).coerceAtMost(base.text.length))
        }
    }
}

/**
 * A full-text hit: just the matched words with a few words of context (see
 * [com.rrajath.grove.search.Snippets.windows]), no title and no swipe actions.
 */
@Composable
private fun TextMatchRow(
    snippet: String,
    chips: List<PreviewChip>,
    fileName: String,
    lineIndex: Int,
    matchedTerms: List<String>,
    onTap: () -> Unit,
) {
    val c = MaterialTheme.grove
    val highlighted = remember(snippet, matchedTerms, c) { highlightedPlainText(snippet, matchedTerms, c) }
    // 1j: attachment links as preview chips, with matches highlighted inside the label.
    val text = rememberPreviewChipText(highlighted, chips, fileName, lineIndex, TEXT_MATCH_SIZE, matchedTerms)
    Text(
        text.text,
        inlineContent = text.inlineContent,
        fontFamily = PlexSans, fontSize = TEXT_MATCH_SIZE, lineHeight = 1.5.em, color = c.ink2,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onTap)
            .testTag("search_result_row")
            .padding(start = 16.dp, top = 10.dp, end = 11.dp, bottom = 10.dp),
    )
}

/** Text-match row text size; its attachment chips use it too. */
private val TEXT_MATCH_SIZE = 13.5.sp

/** [text] with every occurrence of [terms] in the match highlight. */
private fun highlightedPlainText(text: String, terms: List<String>, c: com.rrajath.grove.ui.theme.GroveColors): AnnotatedString =
    highlightMatches(text, terms, c)

@Composable
private fun SearchResultRow(result: SearchResult, matchedTerms: List<String>, isClocking: Boolean = false) {
    val c = MaterialTheme.grove
    val titleText = remember(result.title, matchedTerms, c) { highlightedOrgText(result.title, matchedTerms, c) }
    // A done-type item's dates are no longer actionable, so they're not worth
    // surfacing in results (unlike the still-open items these pills exist for).
    val showDates = !result.isDone
    val hasMeta = (showDates && (result.scheduledLabel != null || result.deadlineLabel != null || result.activeLabels.isNotEmpty())) ||
        result.tagLine.isNotEmpty()
    ResultRowContent(
        keyword = result.keyword,
        isDone = result.isDone,
        priority = result.priority,
        titleText = titleText,
        snippetText = null,
        titleWeight = FontWeight.Normal,
        titleTrailing = if (isClocking) {
            { RunningClockMark(14.dp, c.green, contentDescription = stringResource(R.string.clock_clocked_in)) }
        } else {
            null
        },
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .testTag("search_result_row")
            .padding(start = 16.dp, top = 9.dp, end = 11.dp, bottom = 11.dp),
        metaContent = if (hasMeta) {
            {
                FlowRow(
                    modifier = Modifier.padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (showDates) {
                        result.deadlineLabel?.let { DatePillText(it, overdue = result.deadlineOverdue, kind = PillKind.DEADLINE) }
                        result.scheduledLabel?.let { DatePillText(it, overdue = false, kind = PillKind.SCHEDULED) }
                        result.activeLabels.forEach { DatePillText(it, overdue = false, kind = PillKind.ACTIVE) }
                    }
                    if (result.tagLine.isNotEmpty()) {
                        Text(result.tagLine, fontFamily = PlexMono, fontSize = 11.sp, color = c.synTag)
                    }
                }
            }
        } else null,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterPanel(
    filters: SearchFilters,
    catalog: SearchCatalog,
    /** Null while a large search's counts are still being built. */
    resultCount: Int?,
    onToggleTag: (String) -> Unit,
    onToggleState: (String) -> Unit,
    onTogglePriority: (String) -> Unit,
    onSetScheduled: (DatePreset) -> Unit,
    onSetScheduledRange: (LocalDate, LocalDate) -> Unit,
    onSetDeadline: (DatePreset) -> Unit,
    onSetDeadlineRange: (LocalDate, LocalDate) -> Unit,
    onSetActive: (DatePreset) -> Unit,
    onSetActiveRange: (LocalDate, LocalDate) -> Unit,
    onSetClosed: (DatePreset) -> Unit,
    onSetClosedRange: (LocalDate, LocalDate) -> Unit,
    onSetCreated: (DatePreset) -> Unit,
    onSetCreatedRange: (LocalDate, LocalDate) -> Unit,
    onToggleNotebook: (String) -> Unit,
    onClearNotebooks: () -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = MaterialTheme.grove
    var rangeTarget by remember { mutableStateOf<PillKind?>(null) }
    // Hundreds of tags/notebooks would otherwise flood the sheet: each section
    // starts at 10 and grows by 10 per "Load more" tap; reset whenever the
    // panel is freshly opened since it's recomposed from scratch each time.
    var visibleNotebooks by remember(catalog.notebooks) { mutableIntStateOf(minOf(10, catalog.notebooks.size)) }
    var visibleTags by remember(catalog.tags) { mutableIntStateOf(minOf(10, catalog.tags.size)) }
    // Past TYPEAHEAD_THRESHOLD a section swaps its chip list for a type-to-pick
    // field. Chips picked that way stick for this sheet session even once tapped
    // back to neutral, so a filter can be re-applied without retyping it.
    val notebookTypeahead = useFacetTypeahead(catalog.notebooks.size)
    val tagTypeahead = useFacetTypeahead(catalog.tags.size)
    val pickedNotebooks = remember {
        mutableStateListOf<String>().apply { addAll((filters.notebooks + filters.excludedNotebooks).sorted()) }
    }
    val pickedTags = remember {
        mutableStateListOf<String>().apply { addAll((filters.tags + filters.excludedTags).sorted()) }
    }
    com.rrajath.grove.ui.components.GroveModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.search_filters_title), fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 16.5.sp, color = c.ink)
                    Text(
                        if (filters.activeCount > 0) {
                            pluralStringResource(R.plurals.search_filters_active_count, filters.activeCount, filters.activeCount)
                        } else {
                            stringResource(R.string.search_filters_none_active)
                        },
                        fontFamily = PlexSans, fontSize = 11.5.sp, color = c.ink2,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (filters.activeCount > 0) {
                    Text(
                        stringResource(R.string.search_filters_reset),
                        fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = c.ink2,
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .clickable(onClick = onClear)
                            .padding(horizontal = 11.dp, vertical = 8.dp),
                    )
                }
            }
            HorizontalDivider(color = c.line, modifier = Modifier.padding(top = 8.dp))

            Column(
                Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
            ) {
                if (notebookTypeahead) FilterSection(stringResource(R.string.search_filters_section_notebook), negatable = true) {
                    val shown = shownFacetChips(pickedNotebooks, filters.notebooks + filters.excludedNotebooks)
                    FacetTypeaheadField(
                        hint = stringResource(R.string.search_filter_notebook_hint),
                        pool = catalog.notebooks,
                        exclude = shown.toSet(),
                        display = { it },
                        testTag = "filter_notebook_field",
                    ) { nb ->
                        if (nb !in pickedNotebooks) pickedNotebooks += nb
                        onToggleNotebook(nb)
                    }
                    PanelChip(stringResource(R.string.search_filters_all_notebooks), filters.notebooks.isEmpty() && filters.excludedNotebooks.isEmpty()) {
                        onClearNotebooks()
                    }
                    shown.forEach { nb ->
                        val st = facetState(nb, filters.notebooks, filters.excludedNotebooks)
                        PanelChip(nb, included = st == FacetState.INCLUDED, excluded = st == FacetState.EXCLUDED) {
                            if (nb !in pickedNotebooks) pickedNotebooks += nb
                            onToggleNotebook(nb)
                        }
                    }
                } else FilterSection(stringResource(R.string.search_filters_section_notebook), negatable = true) {
                    PanelChip(stringResource(R.string.search_filters_all_notebooks), filters.notebooks.isEmpty() && filters.excludedNotebooks.isEmpty()) {
                        onClearNotebooks()
                    }
                    catalog.notebooks.take(visibleNotebooks).forEach { nb ->
                        val st = facetState(nb, filters.notebooks, filters.excludedNotebooks)
                        PanelChip(nb, included = st == FacetState.INCLUDED, excluded = st == FacetState.EXCLUDED) {
                            onToggleNotebook(nb)
                        }
                    }
                    if (visibleNotebooks < catalog.notebooks.size) {
                        LoadMoreChip(catalog.notebooks.size - visibleNotebooks) {
                            visibleNotebooks = minOf(visibleNotebooks + 10, catalog.notebooks.size)
                        }
                    }
                }
                if (tagTypeahead) {
                    FilterSection(stringResource(R.string.search_filters_section_tags), negatable = true) {
                        val shown = shownFacetChips(pickedTags, filters.tags + filters.excludedTags)
                        FacetTypeaheadField(
                            hint = stringResource(R.string.search_filter_tag_hint),
                            pool = catalog.tags,
                            exclude = shown.toSet(),
                            display = { ":$it:" },
                            testTag = "filter_tag_field",
                        ) { tag ->
                            if (tag !in pickedTags) pickedTags += tag
                            onToggleTag(tag)
                        }
                        shown.forEach { tag ->
                            val st = facetState(tag, filters.tags, filters.excludedTags)
                            PanelChip(":$tag:", included = st == FacetState.INCLUDED, excluded = st == FacetState.EXCLUDED) {
                                if (tag !in pickedTags) pickedTags += tag
                                onToggleTag(tag)
                            }
                        }
                    }
                } else if (catalog.tags.isNotEmpty()) {
                    FilterSection(stringResource(R.string.search_filters_section_tags), negatable = true) {
                        catalog.tags.take(visibleTags).forEach { tag ->
                            val st = facetState(tag, filters.tags, filters.excludedTags)
                            PanelChip(":$tag:", included = st == FacetState.INCLUDED, excluded = st == FacetState.EXCLUDED) {
                                onToggleTag(tag)
                            }
                        }
                        if (visibleTags < catalog.tags.size) {
                            LoadMoreChip(catalog.tags.size - visibleTags) {
                                visibleTags = minOf(visibleTags + 10, catalog.tags.size)
                            }
                        }
                    }
                }
                if (catalog.states.isNotEmpty()) {
                    FilterSection(stringResource(R.string.search_filters_section_state), negatable = true) {
                        catalog.states.forEach { st ->
                            val label = if (st == NO_STATE) stringResource(R.string.search_filters_no_state) else st
                            val chipState = facetState(st, filters.states, filters.excludedStates)
                            PanelChip(label, included = chipState == FacetState.INCLUDED, excluded = chipState == FacetState.EXCLUDED) {
                                onToggleState(st)
                            }
                        }
                    }
                }
                FilterSection(stringResource(R.string.search_filters_section_scheduled)) {
                    DatePreset.entries.filter { it != DatePreset.ANY && it != DatePreset.CUSTOM }.forEach { preset ->
                        PanelChip(stringResource(preset.labelRes), filters.scheduled == preset) { onSetScheduled(preset) }
                    }
                    PanelChip(customRangeLabel(filters.scheduledRange), filters.scheduled == DatePreset.CUSTOM) {
                        if (filters.scheduled == DatePreset.CUSTOM) onSetScheduled(DatePreset.CUSTOM)
                        else rangeTarget = PillKind.SCHEDULED
                    }
                }
                FilterSection(stringResource(R.string.search_filters_section_deadline)) {
                    DatePreset.entries.filter { it != DatePreset.ANY && it != DatePreset.CUSTOM }.forEach { preset ->
                        PanelChip(stringResource(preset.labelRes), filters.deadline == preset) { onSetDeadline(preset) }
                    }
                    PanelChip(customRangeLabel(filters.deadlineRange), filters.deadline == DatePreset.CUSTOM) {
                        if (filters.deadline == DatePreset.CUSTOM) onSetDeadline(DatePreset.CUSTOM)
                        else rangeTarget = PillKind.DEADLINE
                    }
                }
                FilterSection(stringResource(R.string.search_filters_section_active)) {
                    DatePreset.entries.filter { it != DatePreset.ANY && it != DatePreset.CUSTOM }.forEach { preset ->
                        PanelChip(stringResource(preset.labelRes), filters.active == preset) { onSetActive(preset) }
                    }
                    PanelChip(customRangeLabel(filters.activeRange), filters.active == DatePreset.CUSTOM) {
                        if (filters.active == DatePreset.CUSTOM) onSetActive(DatePreset.CUSTOM)
                        else rangeTarget = PillKind.ACTIVE
                    }
                }
                FilterSection(stringResource(R.string.search_filters_section_closed)) {
                    DatePreset.entries.filter { it != DatePreset.ANY && it != DatePreset.CUSTOM }.forEach { preset ->
                        PanelChip(stringResource(preset.labelRes), filters.closed == preset) { onSetClosed(preset) }
                    }
                    PanelChip(customRangeLabel(filters.closedRange), filters.closed == DatePreset.CUSTOM) {
                        if (filters.closed == DatePreset.CUSTOM) onSetClosed(DatePreset.CUSTOM)
                        else rangeTarget = PillKind.CLOSED
                    }
                }
                FilterSection(stringResource(R.string.search_filters_section_created)) {
                    DatePreset.entries.filter { it != DatePreset.ANY && it != DatePreset.CUSTOM }.forEach { preset ->
                        PanelChip(stringResource(preset.labelRes), filters.created == preset) { onSetCreated(preset) }
                    }
                    PanelChip(customRangeLabel(filters.createdRange), filters.created == DatePreset.CUSTOM) {
                        if (filters.created == DatePreset.CUSTOM) onSetCreated(DatePreset.CUSTOM)
                        else rangeTarget = PillKind.CREATED
                    }
                }
                FilterSection(stringResource(R.string.search_filters_section_priority), negatable = true) {
                    listOf("A", "B", "C").forEach { p ->
                        val st = facetState(p, filters.priorities, filters.excludedPriorities)
                        PanelChip("[#$p]", included = st == FacetState.INCLUDED, excluded = st == FacetState.EXCLUDED) {
                            onTogglePriority(p)
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }

            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(13.dp))
                        .background(c.accent)
                        .clickable(onClick = onDismiss)
                        .padding(vertical = 13.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        when {
                            resultCount == null -> stringResource(R.string.search_filters_show_results_pending)
                            resultCount > 0 -> pluralStringResource(R.plurals.search_filters_show_results, resultCount, resultCount)
                            else -> stringResource(R.string.search_filters_no_matches)
                        },
                        fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.accentInk,
                    )
                }
            }
        }
    }

    rangeTarget?.let { target ->
        val current = when (target) {
            PillKind.SCHEDULED -> filters.scheduledRange
            PillKind.DEADLINE -> filters.deadlineRange
            PillKind.ACTIVE -> filters.activeRange
            PillKind.CLOSED -> filters.closedRange
            PillKind.CREATED -> filters.createdRange
        }
        CustomDateRangePicker(
            initialStart = current?.start,
            initialEnd = current?.end,
            onDismiss = { rangeTarget = null },
            onConfirm = { start, end ->
                when (target) {
                    PillKind.SCHEDULED -> onSetScheduledRange(start, end)
                    PillKind.DEADLINE -> onSetDeadlineRange(start, end)
                    PillKind.ACTIVE -> onSetActiveRange(start, end)
                    PillKind.CLOSED -> onSetClosedRange(start, end)
                    PillKind.CREATED -> onSetCreatedRange(start, end)
                }
                rangeTarget = null
            },
        )
    }
}

@Composable
private fun customRangeLabel(range: DateRange?): String {
    if (range == null) return stringResource(R.string.search_filters_custom_range)
    val fmt = LocalDates.formatter("dMMM", "d MMM")
    return stringResource(R.string.search_filters_range_format, range.start.format(fmt), range.end.format(fmt))
}

/** [negatable] sections show a hint next to the label that tapping a chip a
 *  second time excludes it, since those are the only facets whose chips cycle
 *  through [FacetState.EXCLUDED] (see [cycleFacet]) rather than just toggling. */
@Composable
private fun FilterSection(label: String, negatable: Boolean = false, content: @Composable FlowRowScope.() -> Unit) {
    val c = MaterialTheme.grove
    Column(Modifier.padding(top = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label.uppercase(),
                fontFamily = PlexSans, fontSize = 11.sp, letterSpacing = 0.07.em, color = c.ink3,
            )
            if (negatable) {
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(R.string.search_filters_tap_again_to_exclude),
                    fontFamily = PlexSans, fontSize = 10.5.sp, color = c.ink3,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            content()
        }
        HorizontalDivider(color = c.line, modifier = Modifier.padding(top = 14.dp))
    }
}

/** [excluded] renders a NOT-styled chip (see [FacetState.EXCLUDED]); date
 *  presets and other non-tri-state chips just pass [included]. */
@Composable
internal fun PanelChip(label: String, included: Boolean, excluded: Boolean = false, onClick: () -> Unit) {
    val c = MaterialTheme.grove
    val bg = when {
        included -> c.accent
        excluded -> c.redSoft
        else -> c.surface
    }
    val border = when {
        included -> Color.Transparent
        excluded -> c.red
        else -> c.line
    }
    val fg = when {
        included -> c.accentInk
        excluded -> c.red
        else -> c.ink2
    }
    Box(
        Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(
            if (excluded) "¬ $label" else label,
            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp,
            color = fg,
        )
    }
}

/**
 * Typeahead field for a filter section too big to list (see [useFacetTypeahead]),
 * taking a full FlowRow line, with [hint] shown inside it while empty. Typing opens a
 * fly-up list of [facetSuggestions] above the field (never over it, and clear of
 * the IME below); picking one calls [onPick] and clears the field so the next
 * pick can follow. IME Done picks the top suggestion.
 */
@Composable
private fun FacetTypeaheadField(
    hint: String,
    pool: List<String>,
    exclude: Set<String>,
    display: (String) -> String,
    testTag: String,
    onPick: (String) -> Unit,
) {
    val c = MaterialTheme.grove
    var query by remember { mutableStateOf("") }
    var focused by remember { mutableStateOf(false) }
    // Separate from focus: the non-focusable popup sees taps on the IME (another
    // window) as outside touches and dismisses itself, so each keystroke must
    // reopen it or the list vanishes after the first character.
    var menuOpen by remember { mutableStateOf(false) }
    var fieldWidthPx by remember { mutableIntStateOf(0) }
    val suggestions = remember(query, pool, exclude) { facetSuggestions(pool, query, exclude) }
    fun pick(name: String) {
        onPick(name)
        query = ""
    }
    Box(Modifier.fillMaxWidth().onSizeChanged { fieldWidthPx = it.width }) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(36.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(c.surface)
                .border(1.dp, if (focused) c.accent else c.line, RoundedCornerShape(9.dp))
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = query,
                onValueChange = { query = it; menuOpen = true },
                singleLine = true,
                textStyle = TextStyle(fontFamily = PlexSans, fontSize = 13.5.sp, color = c.ink),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { suggestions.firstOrNull()?.let(::pick) }),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text(
                                hint,
                                fontFamily = PlexSans, fontSize = 13.5.sp, color = c.ink3,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { focused = it.isFocused; menuOpen = it.isFocused }
                    .testTag(testTag),
            )
            if (query.isNotEmpty()) {
                Text(
                    "×", fontFamily = PlexMono, fontSize = 15.sp, color = c.ink3,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { query = "" }
                        .padding(4.dp),
                )
            }
        }
        if (focused && menuOpen && suggestions.isNotEmpty()) {
            val density = LocalDensity.current
            val gapPx = with(density) { 6.dp.roundToPx() }
            Popup(
                popupPositionProvider = remember(gapPx) { FlyUpPositionProvider(gapPx) },
                onDismissRequest = { menuOpen = false },
                // Non-focusable so typed characters keep reaching the field.
                properties = PopupProperties(focusable = false),
            ) {
                Column(
                    Modifier
                        .width(with(density) { fieldWidthPx.toDp() })
                        .clip(RoundedCornerShape(12.dp))
                        .background(c.surface2)
                        .border(1.dp, c.line, RoundedCornerShape(12.dp))
                        .heightIn(max = 240.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                ) {
                    suggestions.forEach { name ->
                        Text(
                            display(name),
                            fontFamily = PlexSans, fontSize = 13.sp, color = c.ink,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { pick(name) }
                                .padding(horizontal = 8.dp, vertical = 9.dp)
                                .testTag("${testTag}_suggestion"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LoadMoreChip(remaining: Int, onClick: () -> Unit) {
    val c = MaterialTheme.grove
    Box(
        Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(c.surface2)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(
            minOf(10, remaining).let { pluralStringResource(R.plurals.search_filters_load_more, it, it) },
            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp, color = c.ink2,
        )
    }
}

/**
 * Stable LazyColumn keys for [day]'s rows: `day-file@line`, so a row keeps its
 * item state (swipe offset) when an earlier row comes or goes. A heading can
 * be on one day twice (its planned date plus an event, or two events), so a
 * repeat gets `#n` for its nth occurrence.
 */
internal fun dayRowKeys(day: SearchDayGroup): List<String> {
    val seen = HashMap<String, Int>()
    return day.results.map { r ->
        val base = "${day.key}-${r.fileName}@${r.lineIndex}"
        val n = seen.merge(base, 1, Int::plus)!! - 1
        if (n == 0) base else "$base#$n"
    }
}
