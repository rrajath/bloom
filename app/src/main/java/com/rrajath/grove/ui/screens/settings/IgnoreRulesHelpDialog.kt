package com.rrajath.grove.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrajath.grove.R
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove

/** The gitignore pattern format docs, opened by the help dialog's link. */
internal const val GITIGNORE_PATTERN_FORMAT_URL = "https://git-scm.com/docs/gitignore#_pattern_format" // i18n: URL

internal const val IGNORE_HELP_DIALOG_TAG = "settings_ignore_help_dialog"
internal const val IGNORE_HELP_LINK_TAG = "settings_ignore_help_link"

/**
 * Help for Settings › Notebooks › Ignore list, opened by the info button next to its title:
 * the last-match rule, then example patterns (each a mono code span beside its meaning),
 * the whitelist recipe, the excluded-folder limit, and a link to the gitignore docs.
 * Patterns are literal gitignore syntax, so they are never translated.
 */
@Composable
internal fun IgnoreRulesHelpDialog(onDismiss: () -> Unit) {
    val c = MaterialTheme.grove
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        modifier = Modifier.testTag(IGNORE_HELP_DIALOG_TAG),
        title = {
            Text(
                stringResource(R.string.settings_ignore_help_title),
                fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp, color = c.ink,
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.settings_ignore_help_intro),
                    fontFamily = PlexSans, fontSize = 14.sp, lineHeight = 20.sp, color = c.ink2,
                )
                ExampleList(
                    listOf(
                        "archive" to R.string.settings_ignore_help_any_name, // i18n: gitignore pattern
                        "/scratch.org" to R.string.settings_ignore_help_root_only, // i18n: gitignore pattern
                        "drafts/" to R.string.settings_ignore_help_folders_only, // i18n: gitignore pattern
                        "*.bak" to R.string.settings_ignore_help_wildcard, // i18n: gitignore pattern
                        "projects/**/*.org" to R.string.settings_ignore_help_double_star, // i18n: gitignore pattern
                    ),
                )
                Heading(stringResource(R.string.settings_ignore_help_whitelist_heading))
                ExampleList(
                    listOf(
                        "*\n!*/\n!todos.org" to R.string.settings_ignore_help_whitelist, // i18n: gitignore patterns
                    ),
                )
                Heading(stringResource(R.string.settings_ignore_help_excluded_heading))
                ExampleList(
                    listOf(
                        "archive\n!archive/keep.org" to R.string.settings_ignore_help_excluded_folder, // i18n: gitignore patterns
                        "archive/*\n!archive/keep.org" to R.string.settings_ignore_help_excluded_contents, // i18n: gitignore patterns
                    ),
                )
                Row(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button) { openWebLink(context, GITIGNORE_PATTERN_FORMAT_URL) }
                        .padding(vertical = 6.dp)
                        .testTag(IGNORE_HELP_LINK_TAG),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        stringResource(R.string.settings_ignore_help_link),
                        fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                        textDecoration = TextDecoration.Underline, color = c.accent,
                    )
                    ExternalLinkArrow()
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    stringResource(R.string.action_done),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, color = c.accent,
                )
            }
        },
    )
}

/** Sub-heading inside the help dialog: PlexSans SemiBold 13sp `ink`. */
@Composable
private fun Heading(text: String) {
    Text(
        text,
        fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = MaterialTheme.grove.ink,
        modifier = Modifier.padding(top = 2.dp),
    )
}

/**
 * Pattern / meaning pairs: the pattern as an inline code span (PlexMono 12.5sp `ink` on
 * `surface2`, 5dp radius, always left-to-right, never wrapped, since a wrapped pattern
 * reads as two lines), its meaning beside it in 13sp `ink2`. A pattern wider than half
 * the row (long patterns, large font scales) puts its meaning underneath instead.
 */
@Composable
private fun ExampleList(examples: List<Pair<String, Int>>) {
    val c = MaterialTheme.grove
    Column(
        Modifier.padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for ((pattern, meaning) in examples) {
            PatternRow(
                pattern = {
                    Text(
                        pattern,
                        style = TextStyle(textDirection = TextDirection.Ltr),
                        softWrap = false,
                        fontFamily = PlexMono, fontSize = 12.5.sp, lineHeight = 19.sp, color = c.ink,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(c.surface2)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                },
                meaning = {
                    Text(
                        stringResource(meaning),
                        fontFamily = PlexSans, fontSize = 13.sp, lineHeight = 18.sp, color = c.ink2,
                    )
                },
            )
        }
    }
}

/** Lays [pattern] and [meaning] side by side 12dp apart, or stacked 4dp apart when the pattern takes over half the width. */
@Composable
private fun PatternRow(pattern: @Composable () -> Unit, meaning: @Composable () -> Unit) {
    Layout(contents = listOf(pattern, meaning)) { (patternM, meaningM), constraints ->
        val max = constraints.maxWidth
        val p = patternM.first().measure(Constraints(maxWidth = max))
        val gap = 12.dp.roundToPx()
        if (p.width <= max / 2) {
            val m = meaningM.first().measure(Constraints(maxWidth = (max - p.width - gap).coerceAtLeast(0)))
            layout(max, maxOf(p.height, m.height)) {
                p.placeRelative(0, 0)
                m.placeRelative(p.width + gap, 0)
            }
        } else {
            val m = meaningM.first().measure(Constraints(maxWidth = max))
            val below = 4.dp.roundToPx()
            layout(max, p.height + below + m.height) {
                p.placeRelative(0, 0)
                m.placeRelative(0, p.height + below)
            }
        }
    }
}
