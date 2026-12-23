package com.rrajath.grove.ui.editor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrajath.grove.R
import com.rrajath.grove.sync.ConflictResolution
import com.rrajath.grove.ui.screens.ConflictChoices
import com.rrajath.grove.ui.screens.ConflictTopBar
import com.rrajath.grove.ui.screens.ConflictWarningBanner
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove

/** The stale-file banner of a remote vault: no way to save without seeing the server's text first. */
@Composable
internal fun ChangedOnServerBanner(onCompare: () -> Unit, onReload: () -> Unit) {
    ConflictWarningBanner(
        title = stringResource(R.string.editor_changed_on_server),
        text = stringResource(R.string.editor_changed_on_server_text),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).testTag("stale_file_banner"),
    ) {
        // Pulled out by its own padding, so the labels line up with the text above.
        Row(Modifier.offset(x = (-8).dp)) {
            BannerAction(stringResource(R.string.editor_stale_compare), "stale_file_compare", onCompare)
            BannerAction(stringResource(R.string.editor_stale_reload), "stale_file_reload", onReload)
        }
    }
}

@Composable
internal fun BannerAction(label: String, tag: String, onClick: () -> Unit) {
    Text(
        label,
        fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
        color = MaterialTheme.grove.accent,
        modifier = Modifier
            .testTag(tag)
            .clip(RoundedCornerShape(7.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    )
}

/** The conflict screen for an editor's unsaved text, over the editor while [compare] is set. */
@Composable
internal fun StaleCompareScreen(
    fileName: String,
    compare: StaleCompare?,
    onResolve: (ConflictResolution) -> Unit,
    onClose: () -> Unit,
) {
    if (compare == null) return
    val focus = LocalFocusManager.current
    LaunchedEffect(Unit) { focus.clearFocus() }
    BackHandler(onBack = onClose)
    Scaffold(
        containerColor = MaterialTheme.grove.bg,
        topBar = { ConflictTopBar(fileName, onBack = onClose) },
        modifier = Modifier.testTag("stale_compare"),
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
        ) {
            ConflictChoices(
                warningTitle = stringResource(R.string.conflict_both_changed),
                warning = stringResource(R.string.conflict_both_changed_text),
                currentLabel = stringResource(R.string.conflict_this_device),
                copyLabel = stringResource(R.string.conflict_server_version),
                dateLabel = null,
                current = compare.mine,
                copy = compare.theirs,
                footnote = null,
                onResolve = onResolve,
            )
        }
    }
}
