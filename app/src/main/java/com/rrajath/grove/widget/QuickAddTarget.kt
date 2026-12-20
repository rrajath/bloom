package com.rrajath.grove.widget

import com.rrajath.grove.R
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.ui.util.UiText
import com.rrajath.grove.ui.vault.IgnoredTarget
import com.rrajath.grove.vault.Vault

/**
 * Where the widget quick-add composer saves a task: a file plus an optional
 * heading path inside it (empty = bottom of the file). Set in Settings § Widget;
 * until then it follows the file of Settings § Sharing's "Shared content target"
 * (never its heading), which is
 * what the composer always used before it had a target of its own.
 */
data class QuickAddTarget(val fileName: String, val headingPath: List<String>) {

    /** "tasks › Work › Inbox": shown in the composer and on the Settings § Widget row. */
    val label: String get() = (listOf(fileName.removeSuffix(".org")) + headingPath).joinToString(" › ")

    companion object {
        fun from(settings: GroveSettings): QuickAddTarget {
            val file = settings.quickAddTargetFile
                ?: return QuickAddTarget(resolveShareTargetFile(settings), emptyList())
            return QuickAddTarget(file, splitPath(settings.quickAddHeadingPath))
        }

        private fun splitPath(path: String): List<String> = path.split('/').filter { it.isNotEmpty() }

        /**
         * Settings § Sharing's "Shared content target", resolved exactly like
         * [com.rrajath.grove.capture.ShareIntake.consumeShare] does for a
         * shared link/text.
         */
        private fun resolveShareTargetFile(settings: GroveSettings): String {
            val target = settings.shareTargetFile.trim().ifBlank { GroveSettings.DEFAULT_SHARE_TARGET }
            return if (target.endsWith(".org")) target else "$target.org"
        }
    }
}

/**
 * The toast after a quick add into [target]: "Added to tasks › Work", or the missing-heading
 * text when [headingFound] is false, plus the ignored sentence when [vault]'s ignore rules
 * hide the file.
 */
fun quickAddMessage(vault: Vault?, target: QuickAddTarget, headingFound: Boolean): UiText {
    val normal = if (headingFound) {
        UiText.res(R.string.widget_quick_add_added, target.label)
    } else {
        UiText.res(
            R.string.widget_quick_add_heading_missing,
            target.headingPath.last(),
            target.fileName.removeSuffix(".org"),
        )
    }
    return IgnoredTarget.savedMessage(vault, target.fileName, normal)
}
