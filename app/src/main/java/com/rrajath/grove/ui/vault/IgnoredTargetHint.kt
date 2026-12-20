package com.rrajath.grove.ui.vault

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.util.asString
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.flow.StateFlow

/** Test tag of every "in your ignore list" hint under a target setting. */
const val IGNORED_TARGET_HINT_TAG = "ignored_target_hint"

/**
 * The vault the hints check; null (the default) means the app's live [GroveApplication.vault].
 * Tests provide their own so they can change the rules under a rendered screen.
 */
val LocalIgnoredTargetVault = staticCompositionLocalOf<StateFlow<Vault?>?> { null }

/**
 * The [IgnoredTarget.hint] for [path] against the app's live vault, or null. The vault is
 * rebuilt whenever the ignore rules change (a Settings edit or a new `.orgzlyignore` read at
 * sync), so the hint follows them without the screen doing anything.
 */
@Composable
fun rememberIgnoredTargetHint(path: String, isDir: Boolean = false): String? {
    val flow = LocalIgnoredTargetVault.current
        ?: (LocalContext.current.applicationContext as? GroveApplication)?.vault
        ?: return null
    val vault by flow.collectAsStateWithLifecycle()
    return remember(vault, path, isDir) { IgnoredTarget.hint(vault, path, isDir) }?.asString()
}

/**
 * [text] as a caption under a settings row's description (the Ignore list's caption style:
 * PlexSans 11sp / 15sp line `ink3`, 6dp above).
 */
@Composable
fun IgnoredTargetCaption(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        fontFamily = PlexSans,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        color = MaterialTheme.grove.ink3,
        modifier = modifier.padding(top = 6.dp).testTag(IGNORED_TARGET_HINT_TAG),
    )
}
