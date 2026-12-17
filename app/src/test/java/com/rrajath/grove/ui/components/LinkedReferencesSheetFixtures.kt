package com.rrajath.grove.ui.components

import com.rrajath.grove.ui.vault.LinkedReferenceFileGroup
import com.rrajath.grove.ui.vault.LinkedReferenceHit
import com.rrajath.grove.ui.vault.LinkedReferencesResult

/** Backlinks for `org-roam/idea.org` with one in-folder source and one outside the folder. */
internal object LinkedReferencesSheetFixtures {
    private fun hit(file: String, line: Int, crumb: String, body: String) = LinkedReferenceHit(
        fileName = file,
        lineIndex = line,
        orgId = null,
        customId = null,
        crumb = crumb,
        body = body,
        matchedTarget = "id:idea-1",
    )

    val inFolder = LinkedReferenceFileGroup(
        "org-roam/near.org",
        listOf(hit("org-roam/near.org", 4, "Reading notes", "Builds on [[id:idea-1][Spaced repetition]] for long-term recall.")),
    )
    val outside = LinkedReferenceFileGroup(
        "inbox.org",
        listOf(hit("inbox.org", 2, "Inbox › Try this", "Set up decks for [[id:idea-1][Spaced repetition]].")),
    )

    /** "org-roam" chosen: the outside file is listed after the folder's groups. */
    val withOutside = LinkedReferencesResult(
        linkedByFile = listOf(inFolder),
        unlinked = emptyList(),
        outsideLinked = listOf(outside),
        folder = "org-roam",
    )

    /** "Whole vault" chosen: every source is in the folder. */
    val wholeVault = LinkedReferencesResult(
        linkedByFile = listOf(outside, inFolder),
        unlinked = emptyList(),
    )
}
