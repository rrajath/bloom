package com.rrajath.grove.ui.vault

import com.rrajath.grove.data.BacklinkRow

/**
 * What [LinkedReferencesLoader] should find, in one call: the same steps it runs, minus the
 * concurrency and the [scopeLinkedReferences] at the end.
 */
internal fun computeLinkedReferences(
    targetId: String?,
    title: String,
    selfKey: Pair<String, Int>,
    linkCandidates: List<BacklinkRow>,
    mentionCandidates: List<BacklinkRow>,
    crumbs: Map<Pair<String, Int>, String>,
): LinkedReferencesResult {
    val split = splitMentionCandidates(targetId, mentionCandidates)
    val linked = linkedHits(targetId, selfKey, linkCandidates, crumbs)
    val plain = unlinkedHits(title, selfKey, split.plain, crumbs)
    return mergeLinkedReferences(linked, plain, unlinkedHits(title, selfKey, split.maybeLinked, crumbs), mentionCandidates)
}
