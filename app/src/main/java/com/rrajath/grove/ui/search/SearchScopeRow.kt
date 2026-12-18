package com.rrajath.grove.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrajath.grove.R
import com.rrajath.grove.ui.newbadge.MarkNewFeatureSeen
import com.rrajath.grove.ui.newbadge.NewAnchors
import com.rrajath.grove.ui.newbadge.NewDot
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove

/**
 * "Search scope:" followed by one pill per [SearchScope] (Linked Notes only
 * when [linkedNotesAvailable]). Shown under the
 * search field only while the field is focused; the screen's meta row names
 * the selected scopes while this row is hidden. Pills reuse the Filters
 * sheet's [PanelChip] so selection reads the same in both places.
 */
@Composable
internal fun SearchScopeRow(
    scopes: Set<SearchScope>,
    linkedNotesAvailable: Boolean,
    onToggle: (SearchScope) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = MaterialTheme.grove
    MarkNewFeatureSeen(NewAnchors.SEARCH_SCOPES)
    Row(
        modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 4.dp)
            .testTag("search_scope_row"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.search_scope_label),
            fontFamily = PlexSans, fontSize = 12.sp, color = c.ink2,
        )
        NewDot(NewAnchors.SEARCH_SCOPES, Modifier.padding(start = 4.dp))
        Spacer(Modifier.width(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PanelChip(stringResource(R.string.search_scope_headings), included = SearchScope.HEADINGS in scopes) {
                onToggle(SearchScope.HEADINGS)
            }
            PanelChip(stringResource(R.string.search_scope_filenames), included = SearchScope.FILENAMES in scopes) {
                onToggle(SearchScope.FILENAMES)
            }
            if (linkedNotesAvailable) {
                PanelChip(
                    stringResource(R.string.search_scope_linked_notes),
                    included = SearchScope.LINKED_NOTES in scopes,
                ) { onToggle(SearchScope.LINKED_NOTES) }
            }
        }
    }
}

/**
 * The selected scopes as the result summary names them, in chip order, joined
 * by a localized separator; null when none is selected.
 */
@Composable
internal fun scopeSummary(scopes: Set<SearchScope>): String? {
    if (scopes.isEmpty()) return null
    val names = SearchScope.entries.filter { it in scopes }.map { scopeName(it) }
    return names.joinToString(stringResource(R.string.search_scope_separator))
}

@Composable
private fun scopeName(scope: SearchScope): String = stringResource(
    when (scope) {
        SearchScope.HEADINGS -> R.string.search_scope_headings
        SearchScope.FILENAMES -> R.string.search_scope_filenames
        SearchScope.LINKED_NOTES -> R.string.search_scope_linked_notes
    },
)
