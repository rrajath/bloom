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
}
