package com.rrajath.grove.ui.search

/**
 * Narrows a full text search to part of the vault. No scope selected keeps the
 * full search (headings, bodies, tags and file names); any selection matches
 * only the selected parts, and several selected match in any of them.
 */
enum class SearchScope {
    /** Heading titles only: no body text, no tags. */
    HEADINGS,

    /** Notebook file names (vault-relative paths) only. */
    FILENAMES,

    /**
     * Org-roam node titles in the linked notes folder only: ID'd headings by
     * title, ID'd files by `#+title:` (never by path). Only offered while
     * linked notes are active; see [com.rrajath.grove.linkednotes.LinkedNotesScope.nodeKey].
     */
    LINKED_NOTES,
}
