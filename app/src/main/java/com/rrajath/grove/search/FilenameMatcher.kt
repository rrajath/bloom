package com.rrajath.grove.search

/**
 * Matches a search query's plain-text terms against notebook file names /
 * vault-relative paths and `#+title:` values, so a file can be surfaced by its
 * name or title even when none of its notes contain the text (PRD §11). That
 * includes files with no notes at all, such as a fresh org-roam node that is
 * only a property drawer and `#+` keywords.
 *
 * Content matching is untouched by this: it runs as a separate, additive pass in
 * [com.rrajath.grove.ui.search.SearchViewModel] and never feeds [QueryMatcher]
 * or the FTS candidate query, so the FTS-parity guarantee still holds.
 */
object FilenameMatcher {

    /** Strongest kind of match a single term scored against the base name.
     *  Ordinal order matters: it is the rank key for floating files. */
    enum class Quality { CONTAINS, PREFIX, EXACT }

    /**
     * A notebook to match: its vault-relative path and its `#+title:`, if any.
     * With [matchPath] false only the title is searched (positive and negated
     * terms alike) and the hit carries no base-name ranges; the Linked Notes
     * search scope uses this to find org-roam nodes by title alone.
     */
    data class Candidate(
        val fileName: String,
        val title: String? = null,
        val matchPath: Boolean = true,
    )

    data class Hit(
        val fileName: String,
        val quality: Quality,
        /** Match offsets within the base name (last path segment), merged and
         *  sorted, for highlighting. Empty when only a folder segment or the
         *  title matched. */
        val ranges: List<IntRange>,
        /** Match offsets within [title], merged and sorted. Empty when the
         *  title didn't contribute to the match. */
        val titleRanges: List<IntRange> = emptyList(),
        val title: String? = null,
    )

    /**
     * One [Hit] per file name that some OR-group's non-negated text terms all
     * appear in (as case-insensitive substrings of the full vault-relative
     * path), with no negated text term appearing in the path. Path-only
     * overload of [match] for callers without titles.
     */
    fun match(fileNames: Iterable<String>, query: SearchQuery): List<Hit> =
        match(fileNames.map { Candidate(it) }, query)

    /**
     * One [Hit] per candidate where some OR-group's non-negated text terms each
     * appear (as a case-insensitive substring) in the vault-relative path or the
     * title, and no negated text term appears in either.
     *
     * Facet conditions (state, tag, dates, `b.`) are ignored here: a file is not
     * a note and cannot satisfy them, and the file row is an extra affordance,
     * not a note result. Notebook scoping from the Filters sheet is applied by
     * the caller instead.
     *
     * Terms shorter than [FtsQuery.MIN_TERM_CHARS] never name-match, mirroring
     * the floor the content search applies.
     */
    @JvmName("matchCandidates")
    fun match(files: List<Candidate>, query: SearchQuery): List<Hit> {
        val groups = query.groups
            .map { it.textTerms() }
            .filter { it.positives.isNotEmpty() }
        if (groups.isEmpty()) return emptyList()

        return files.distinctBy { it.fileName }.mapNotNull { file ->
            val lowerPath = if (file.matchPath) file.fileName.lowercase() else ""
            val lowerTitle = file.title?.lowercase().orEmpty()
            fun has(term: String) =
                (file.matchPath && lowerPath.contains(term)) || lowerTitle.contains(term)
            groups.firstNotNullOfOrNull { g ->
                when {
                    g.negatives.any(::has) -> null
                    !g.positives.all(::has) -> null
                    else -> hitFor(file, g.positives)
                }
            }
        }
    }

    private data class GroupTerms(val positives: List<String>, val negatives: List<String>)

    private fun List<Term>.textTerms(): GroupTerms {
        val positives = mutableListOf<String>()
        val negatives = mutableListOf<String>()
        for (term in this) {
            val condition = term.condition
            if (condition !is Condition.Text) continue
            val value = condition.term.lowercase()
            if (value.codePointCount(0, value.length) < FtsQuery.MIN_TERM_CHARS) continue
            (if (term.negated) negatives else positives) += value
        }
        return GroupTerms(positives, negatives)
    }

    private fun hitFor(file: Candidate, terms: List<String>): Hit {
        // A title-only candidate has no base name to score or highlight.
        val base = if (file.matchPath) file.fileName.substringAfterLast('/') else ""
        val lowerBase = base.lowercase()
        val baseStem = lowerBase.removeSuffix(".org")
        val lowerTitle = file.title?.trim()?.lowercase().orEmpty()
        var quality = Quality.CONTAINS
        if (lowerTitle.isNotEmpty() && lowerTitle == terms.joinToString(" ")) quality = Quality.EXACT
        for (term in terms) {
            when {
                baseStem == term || lowerBase == term || lowerTitle == term -> quality = maxOf(quality, Quality.EXACT)
                lowerBase.startsWith(term) || lowerTitle.startsWith(term) -> quality = maxOf(quality, Quality.PREFIX)
            }
        }
        return Hit(
            fileName = file.fileName,
            quality = quality,
            ranges = rangesIn(lowerBase, terms),
            titleRanges = file.title?.let { rangesIn(it.lowercase(), terms) }.orEmpty(),
            title = file.title,
        )
    }

    private fun rangesIn(lowerText: String, terms: List<String>): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        for (term in terms) {
            var from = lowerText.indexOf(term)
            while (from >= 0) {
                ranges += from until from + term.length
                from = lowerText.indexOf(term, from + term.length)
            }
        }
        return mergeRanges(ranges)
    }

    private fun mergeRanges(ranges: List<IntRange>): List<IntRange> {
        if (ranges.isEmpty()) return emptyList()
        val sorted = ranges.sortedBy { it.first }
        val merged = mutableListOf(sorted.first())
        for (range in sorted.drop(1)) {
            val last = merged.last()
            if (range.first <= last.last + 1) {
                merged[merged.lastIndex] = last.first..maxOf(last.last, range.last)
            } else {
                merged += range
            }
        }
        return merged
    }
}
