package com.rrajath.grove.ui.vault

import com.rrajath.grove.R
import com.rrajath.grove.ui.util.UiText
import com.rrajath.grove.vault.Vault

/**
 * How save surfaces word a target the vault ignore rules hide (Settings › Notebooks ›
 * Ignore list). A save into an ignored file still writes it; the file just never shows in
 * Notebooks, search or Agenda, so the user is told so where it happens:
 * - [savedMessage]: the confirmation after a capture, quick add or share;
 * - [hint]: the line under a setting that picks a save target, and the Daily note notice.
 */
object IgnoredTarget {

    /**
     * [normal] (today's confirmation, which already names the file) when [path] isn't
     * ignored, else [normal] followed by "It's in your ignore list, so it won't show in Bloom."
     */
    fun savedMessage(vault: Vault?, path: String, normal: UiText): UiText =
        if (isIgnored(vault, path)) ignoredMessage(normal) else normal

    /** [normal] with the ignored sentence added, for a caller that already knows the target is ignored. */
    fun ignoredMessage(normal: UiText): UiText =
        UiText.res(R.string.ignored_target_saved, normal, UiText.res(R.string.app_name))

    /**
     * The hint under a target setting when [path] (a file, or a folder when [isDir]) is
     * ignored, else null. A file inside an ignored folder counts as ignored.
     */
    fun hint(vault: Vault?, path: String, isDir: Boolean = false): UiText? =
        if (isIgnored(vault, path, isDir)) ignoredHint(isDir) else null

    /** The hint for a target already known to be ignored ("This file is in your ignore list..."). */
    fun ignoredHint(isDir: Boolean = false): UiText = UiText.res(
        if (isDir) R.string.ignored_target_hint_folder else R.string.ignored_target_hint_file,
        UiText.res(R.string.app_name),
    )

    /** Whether [path] is ignored; false with no vault or a blank path. */
    fun isIgnored(vault: Vault?, path: String, isDir: Boolean = false): Boolean =
        vault != null && path.isNotBlank() && vault.isIgnored(path, isDir)
}
