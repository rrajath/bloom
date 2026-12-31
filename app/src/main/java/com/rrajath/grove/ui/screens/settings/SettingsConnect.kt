package com.rrajath.grove.ui.screens.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.rrajath.grove.R
import com.rrajath.grove.ui.newbadge.NewAnchors
import com.rrajath.grove.ui.newbadge.NewDot
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove

/** Where the Settings hub's Website and Connect links go (About links prototype, option A2). */
internal object BloomLinks {
    const val WEBSITE = "https://bloom.rrajath.com"
    const val PRIVACY_POLICY = "https://bloom.rrajath.com/privacy-policy"
    const val REPOSITORY = "https://github.com/rrajath/bloom"
    const val GITHUB_PROFILE = "https://github.com/rrajath"
    const val MASTODON_PROFILE = "https://social.lol/@rrajath"

    // i18n: web address and handles, shown and read out as-is.
    const val WEBSITE_LABEL = "bloom.rrajath.com"
    const val GITHUB_HANDLE = "rrajath"
    const val MASTODON_HANDLE = "@rrajath@social.lol"
}

/** Opens [url] in whatever app handles it (a browser, or a Mastodon client that claims the link). */
internal fun openWebLink(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.settings_link_no_browser, Toast.LENGTH_SHORT).show()
    }
}

/** Trailing mark for a row that leaves the app: `↗`, mirrored to `↖` in right-to-left layouts. */
@Composable
internal fun ExternalLinkArrow() {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Text(
        if (rtl) "↖" else "↗", // i18n: arrow glyph, not text
        fontFamily = PlexMono, fontSize = 14.sp, color = MaterialTheme.grove.ink2,
    )
}

/** The ABOUT section's Website row: label, the address in mono beneath it, `↗`. */
@Composable
internal fun WebsiteRow() {
    val context = LocalContext.current
    SettingsRow(
        label = stringResource(R.string.settings_about_website),
        descriptionContent = {
            Text(
                BloomLinks.WEBSITE_LABEL,
                fontFamily = PlexMono, fontSize = 11.5.sp, color = MaterialTheme.grove.ink2,
            )
        },
        labelBadge = { NewDot(NewAnchors.SETTINGS_ABOUT_WEBSITE) },
        onClick = { openWebLink(context, BloomLinks.WEBSITE) },
        modifier = Modifier.testTag("settings_website_row"),
    ) {
        ExternalLinkArrow()
    }
}

/** The ABOUT section's Privacy policy row, which Google Play requires inside the app. */
@Composable
internal fun PrivacyPolicyRow() {
    val context = LocalContext.current
    SettingsRow(
        spec = SettingSpecs.AboutPrivacyPolicy,
        onClick = { openWebLink(context, BloomLinks.PRIVACY_POLICY) },
    ) {
        ExternalLinkArrow()
    }
}

/**
 * The CONNECT section's card: a "Star on GitHub" row (amber star tile, opens the repository)
 * and a "Follow me" row whose GitHub and Mastodon buttons open the author's profiles. The
 * Follow me row itself does nothing when tapped; only its buttons react.
 */
@Composable
internal fun ConnectGroup() {
    val c = MaterialTheme.grove
    val context = LocalContext.current
    SettingsGroup {
        LeadingTileRow(
            tileColor = c.amberSoft,
            tile = {
                Icon(Icons.Filled.Star, contentDescription = null, tint = c.amber, modifier = Modifier.size(19.dp))
            },
            label = stringResource(R.string.settings_connect_star_title),
            description = stringResource(R.string.settings_connect_star_summary, stringResource(R.string.app_name)),
            verticalPadding = 13.dp,
            modifier = Modifier
                .testTag("settings_connect_star")
                .clickable { openWebLink(context, BloomLinks.REPOSITORY) },
        ) {
            ExternalLinkArrow()
        }
        // Inset to the text column: 15dp row padding + 36dp tile + 14dp gap.
        HorizontalDivider(color = c.line, modifier = Modifier.padding(start = 65.dp, end = 15.dp))
        LeadingTileRow(
            tileColor = c.surface2,
            tile = {
                Icon(
                    painterResource(R.drawable.ic_person_add), contentDescription = null,
                    tint = c.ink, modifier = Modifier.size(20.dp),
                )
            },
            label = stringResource(R.string.settings_connect_follow_title),
            description = stringResource(R.string.settings_connect_follow_summary),
            verticalPadding = 12.dp,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                FollowButton(
                    icon = R.drawable.ic_brand_github,
                    description = stringResource(R.string.settings_connect_follow_github_cd, BloomLinks.GITHUB_HANDLE),
                    modifier = Modifier.testTag("settings_follow_github"),
                ) { openWebLink(context, BloomLinks.GITHUB_PROFILE) }
                FollowButton(
                    icon = R.drawable.ic_brand_mastodon,
                    description = stringResource(R.string.settings_connect_follow_mastodon_cd, BloomLinks.MASTODON_HANDLE),
                    modifier = Modifier.testTag("settings_follow_mastodon"),
                ) { openWebLink(context, BloomLinks.MASTODON_PROFILE) }
            }
        }
    }
}

/** A settings row led by a 36dp rounded icon tile, 14dp from the label column. */
@Composable
private fun LeadingTileRow(
    tileColor: Color,
    tile: @Composable () -> Unit,
    label: String,
    description: String,
    verticalPadding: Dp,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit,
) {
    val c = MaterialTheme.grove
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 15.dp, vertical = verticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(tileColor),
            contentAlignment = Alignment.Center,
        ) { tile() }
        Column(Modifier.weight(1f)) {
            Text(label, fontFamily = PlexSans, fontWeight = FontWeight.Medium, fontSize = 14.5.sp, color = c.ink)
            Text(
                description,
                fontFamily = PlexSans, fontSize = 12.sp, color = c.ink2,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        trailing()
    }
}

/** A 44dp square button holding a brand mark, for the Follow me row. */
@Composable
private fun FollowButton(
    @DrawableRes icon: Int,
    description: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val c = MaterialTheme.grove
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier
            .size(44.dp)
            .clip(shape)
            .background(c.surface2)
            .border(1.dp, c.line2, shape)
            .semantics { contentDescription = description }
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = c.ink, modifier = Modifier.size(20.dp))
    }
}
