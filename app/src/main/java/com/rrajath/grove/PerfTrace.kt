package com.rrajath.grove

import android.os.Build
import android.os.Trace
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onEach

/**
 * System trace markers that count how often the planned-notes query runs, how
 * often a widget projects, and how often a widget draws, per vault write
 * (internal/perf-audit, 2026-12-09 plan, data item D2). Read them from a
 * Perfetto capture with `atrace_apps` set to this package; each [mark] is a
 * zero-length slice, so a count of slices by name is the count of events.
 *
 * The `LinkedNotes:` and `Search:` sections time the Linked Notes features (Backlinks load,
 * full-text search, link suggestions). They show by name in Perfetto and the
 * Android Studio profiler, and `:macrobenchmark`'s `RoamBenchmark` reads them
 * with `TraceSectionMetric` (internal/roam/roam-perf-test-plan.md).
 *
 * The `Sync:` sections time indexing the vault: a full sync pass and its
 * steps, and the single-file reindex after an in-app save. They measure the
 * work inside the app, so a first index or a save can be timed without the
 * delay an adb-injected tap adds before the work starts.
 *
 * The `RemoteSync:` sections time syncing a remote vault's working copy with its
 * server, which happens before indexing. Counting the slices matters as much as their length:
 * one [REMOTE_LIST_FOLDER] is one request, one [REMOTE_HASH] one file read in full.
 */
internal object PerfTrace {
    // i18n-begin: systrace section names, never shown
    const val AGENDA_NOTES = "PlannedNotes:agenda"
    const val CALENDAR_WIDGET_NOTES = "PlannedNotes:calendarWidget"
    const val LEDGER_WIDGET_NOTES = "PlannedNotes:ledgerWidget"
    const val WIDGET_NOTES = "PlannedNotes:widgets"
    const val CALENDAR_WIDGET_PROJECTION = "CalendarWidget:projection"
    const val CALENDAR_WIDGET_DRAW = "CalendarWidget:draw"
    const val LEDGER_WIDGET_DRAW = "LedgerWidget:draw"

    /** One Backlinks load: both vault lookups, matching and crumbs (async, crosses threads). */
    const val LINKED_NOTES_BACKLINKS = "LinkedNotes:backlinks"

    /** Inside [LINKED_NOTES_BACKLINKS]: loading the notes whose title or body has `id:<target>` (async). */
    const val LINKED_NOTES_BACKLINKS_LINK_QUERY = "LinkedNotes:backlinksLinkQuery"

    /** Inside [LINKED_NOTES_BACKLINKS]: loading the notes whose title or body has the target's title (async). */
    const val LINKED_NOTES_BACKLINKS_MENTION_QUERY = "LinkedNotes:backlinksMentionQuery"

    /** Inside [LINKED_NOTES_BACKLINKS]: parsing the link candidates for links that resolve to the target. */
    const val LINKED_NOTES_BACKLINKS_LINKED = "LinkedNotes:backlinksLinked"

    /** Inside [LINKED_NOTES_BACKLINKS]: finding the title in each mention candidate's plain text. */
    const val LINKED_NOTES_BACKLINKS_UNLINKED = "LinkedNotes:backlinksUnlinked"

    /** Unlinked matching for the mention rows holding `id:<target>`, after the linked half. */
    const val LINKED_NOTES_BACKLINKS_UNLINKED_DEFERRED = "LinkedNotes:backlinksUnlinkedDeferred"

    /** Inside [LINKED_NOTES_BACKLINKS]: loading the hit files' outlines and filling every hit's crumb (async). */
    const val LINKED_NOTES_BACKLINKS_CRUMBS = "LinkedNotes:backlinksCrumbs"

    /** One search run after the debounce: candidates, matching and grouping (async). */
    const val SEARCH_QUERY = "Search:query"

    /**
     * From the start of a search run until its first results are on screen: the
     * first page of files on a large search, the whole result otherwise (async).
     * [SEARCH_QUERY] still runs on until every row and the exact counts are built.
     */
    const val SEARCH_FIRST_PAGE = "Search:firstPage"

    /** Inside [SEARCH_QUERY]: loading the candidate rows from the index and mapping them (async). */
    const val SEARCH_CANDIDATES = "Search:candidates"

    /** Inside [SEARCH_QUERY]: matching every candidate against the query and sorting the matches. */
    const val SEARCH_MATCH = "Search:match"

    /** Inside [SEARCH_QUERY]: grouping matches by file and building the heading and snippet rows. */
    const val SEARCH_GROUP = "Search:group"

    /** Inside [SEARCH_QUERY]: matching file names and ordering the name-matched files. */
    const val SEARCH_NAMES = "Search:names"

    /** One filter of the link suggestion index, on the main thread, per keystroke. */
    const val LINKED_NOTES_SUGGEST_FILTER = "LinkedNotes:suggestFilter"

    /** Building the link suggestion index, once per index snapshot. */
    const val LINKED_NOTES_SUGGEST_INDEX = "LinkedNotes:suggestIndex"

    /** Sorting the node index into the Lookup sheet's folder and Dailies sections, once per index snapshot (off main). */
    const val LINKED_NOTES_LOOKUP_SECTIONS = "LinkedNotes:lookupSections"

    /** One Lookup sheet state: Recent plus the query filter over the sorted sections (off main). */
    const val LINKED_NOTES_LOOKUP_FILTER = "LinkedNotes:lookupFilter"

    /**
     * One full sync pass ([com.rrajath.grove.sync.SyncEngine.sync]): list, diff,
     * read, parse and index every changed file (async). A first index and a
     * no-change re-sync are both one of these.
     */
    const val SYNC_PASS = "Sync:pass"

    /** Listing the vault, once per sync pass: the part a no-change re-sync can't skip (async). */
    const val SYNC_LIST = "Sync:list"

    /** Reading one changed file's text from the vault, once per file (async, up to 3 at once). */
    const val SYNC_READ = "Sync:read"

    /** Parsing one changed file into index rows, once per file (async, up to 3 at once). */
    const val SYNC_PARSE = "Sync:parse"

    /** Writing one batch of parsed files to the index, one transaction each (async). */
    const val SYNC_COMMIT = "Sync:commit"

    /** Reindexing the one file an in-app save just wrote ([com.rrajath.grove.sync.SyncEngine.reindexOne], async). */
    const val SYNC_REINDEX_ONE = "Sync:reindexOne"

    /** One pass between a remote vault's working copy and its server, without the indexing after it (async). */
    const val REMOTE_PASS = "RemoteSync:pass"

    /** Inside [REMOTE_PASS]: listing both sides and deciding what to do per file; includes [REMOTE_LIST_SERVER] (async). */
    const val REMOTE_PLAN = "RemoteSync:plan"

    /** Inside [REMOTE_PLAN]: listing every folder on the server (async). */
    const val REMOTE_LIST_SERVER = "RemoteSync:listServer"

    /** Inside [REMOTE_LIST_SERVER]: listing one folder, a single request (async). */
    const val REMOTE_LIST_FOLDER = "RemoteSync:listFolder"

    /** Inside [REMOTE_PASS]: carrying out all planned steps, one file after another (async). */
    const val REMOTE_STEPS = "RemoteSync:steps"

    /** Inside [REMOTE_STEPS]: one file's request, transfer and write to a synced temp file (async). */
    const val REMOTE_DOWNLOAD = "RemoteSync:download"

    /** Inside [REMOTE_STEPS]: sending one file, with the checks before and after it (async). */
    const val REMOTE_UPLOAD = "RemoteSync:upload"

    /** Comparing the working copy with the baselines for the sync status, before and after a pass (async). */
    const val REMOTE_PENDING_CHANGES = "RemoteSync:pendingChanges"

    /** Walking the whole working copy once. */
    const val REMOTE_SCAN = "RemoteSync:scan"

    /** Reading and hashing one working-copy file whose hash wasn't remembered. */
    const val REMOTE_HASH = "RemoteSync:hash"

    /** Rewriting the baselines file in full. */
    const val REMOTE_SAVE_BASELINES = "RemoteSync:saveBaselines"

    /** Rewriting the remembered hashes file in full. */
    const val REMOTE_SAVE_HASHES = "RemoteSync:saveHashes"
    // i18n-end

    private val asyncCookie = AtomicInteger()

    /** A zero-length slice named [name]; a no-op unless the app is being traced. */
    fun mark(name: String) {
        Trace.beginSection(name)
        Trace.endSection()
    }

    /** Runs [block] inside a section named [name]. */
    inline fun <T> section(name: String, block: () -> T): T {
        Trace.beginSection(name)
        try {
            return block()
        } finally {
            Trace.endSection()
        }
    }

    /**
     * Runs [block], which may suspend, inside an async section named [name]. Unlike
     * [section], the slice may begin and end on different threads, so it can
     * wrap work that suspends or hops dispatchers. A cancelled [block] still
     * ends its slice. Async sections need API 29; older devices skip the slice.
     */
    inline fun <T> asyncSection(name: String, block: () -> T): T {
        val cookie = beginAsync(name)
        try {
            return block()
        } finally {
            endAsync(name, cookie)
        }
    }

    /**
     * An async section that starts now and ends at the first [end] call: for a
     * span whose end is somewhere inside other work, not at the end of a block.
     * Later [end] calls do nothing, so a `finally` can close it safely too.
     */
    class Span(private val name: String) {
        private val cookie = beginAsync(name)
        private var ended = false

        fun end() {
            if (ended) return
            ended = true
            endAsync(name, cookie)
        }
    }

    @PublishedApi
    internal fun beginAsync(name: String): Int {
        val cookie = asyncCookie.incrementAndGet()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Trace.beginAsyncSection(name, cookie)
        return cookie
    }

    @PublishedApi
    internal fun endAsync(name: String, cookie: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Trace.endAsyncSection(name, cookie)
    }
}

/** Marks every emission (one Room query each) with [name], see [PerfTrace]. */
internal fun <T> Flow<T>.traceEmissions(name: String): Flow<T> = onEach { PerfTrace.mark(name) }
