package com.rrajath.grove.clock

import com.rrajath.grove.data.RunningClockRow
import com.rrajath.grove.org.ClockOutPolicy
import com.rrajath.grove.org.CookieRecount
import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.org.OrgHeadline
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.org.OrgMutations
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.org.clocks
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.SettingsSource
import com.rrajath.grove.vault.AutoArchive
import com.rrajath.grove.vault.FileEntry
import com.rrajath.grove.vault.StateChangeResult
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Duration
import java.time.LocalDateTime

/**
 * Which open clock: its file and its start stamp. [ClockService] re-finds the
 * open `CLOCK:` line by these, so a clock survives lines shifting above it, and
 * an external edit that closed it is noticed instead of overwritten.
 * [occurrence] tells apart open clocks of one file that share a stamp (hand
 * written, or copied): it is the clock's place among them in file order.
 */
data class ClockId(val fileName: String, val start: LocalDateTime, val occurrence: Int = 0)

/**
 * A heading with an open clock, as the index last saw it: [id] says which
 * clock, the rest is for display. [lineIndex] is only a hint for finding the
 * heading again; the clock is matched by [id].
 */
data class RunningClock(
    val id: ClockId,
    val lineIndex: Int,
    val title: String,
    val keyword: String?,
) {
    val fileName: String get() = id.fileName
    val start: LocalDateTime get() = id.start
}

/**
 * One file a clock action rewrote: [before] is what an undo writes back, [doc]
 * the parse of [after]. [revisionBefore] / [revisionAfter] are the file's
 * [Vault.revision] around the save, so an editor holding a buffer of this file
 * can tell the write landed on the version it loaded (see [ClockService.writes]).
 */
data class FileWrite(
    val fileName: String,
    val before: String,
    val after: String,
    val doc: OrgDocument,
    val revisionBefore: String? = null,
    val revisionAfter: String? = null,
)

/** What the user picked for an open clock in the resolve dialog. */
sealed interface ClockFix {
    /** Close it at [at] (`org-resolve-clocks`' keep / keep-until). */
    data class OutAt(val at: LocalDateTime) : ClockFix

    /** Delete it (`C`). */
    data object Cancel : ClockFix

    /** Leave it open, dangling, next to the new clock. */
    data object Keep : ClockFix
}

sealed interface ClockResult {
    /**
     * The files were written; [writes] carries their before/after text for undo.
     * [buffer] is the new text of the unsaved buffer a buffer action was given
     * ([ClockService.clockInBuffer]), which nothing wrote to disk.
     */
    data class Done(val writes: List<FileWrite>, val buffer: String? = null) : ClockResult

    /** Another clock runs (and looks fine); clocking in would switch off it, so ask first. */
    data class NeedsSwitch(val current: RunningClock) : ClockResult

    /** The heading's own clock was already running and nothing else needed closing. */
    data object Continues : ClockResult

    /** Clocking in would close [clocks] that look dangling; ask how to fix each first, keyed by [RunningClock.id]. */
    data class NeedsResolution(val clocks: List<RunningClock>) : ClockResult

    /** The heading or its open clock is gone from the file (edited elsewhere). */
    data object NotFound : ClockResult
}

/**
 * Every clock edit goes through here, so one running clock per vault holds the
 * way `org-clock-in` keeps one per Emacs: clocking in closes the clock already
 * running (at the same minute, so no time falls between them) and only asks
 * first when that clock looks dangling (see [STALE_AFTER]) or several are open.
 *
 * Running state is never stored here. [running] maps the index's open-clock
 * rows, which come from the `.org` files like everything else in it, so a clock
 * started in Emacs and synced in shows up the same as one started in Bloom.
 * Each action runs under the vault's write lock ([Vault.withWriteLock]),
 * re-reads its files ([Vault.open]) instead of trusting a cached document,
 * saves them, and hands them to [reindex], so the index (and with it
 * [running], the notification and the widget) catches up at once.
 */
class ClockService(
    private val vault: StateFlow<Vault?>,
    /** The index's open-clock rows, observed: [running] and its pruning follow it. */
    runningRows: Flow<List<RunningClockRow>>,
    private val settings: SettingsSource,
    /**
     * Index a saved file: its name, its new text, that text's parse and the entry
     * stat'd after the write (null when the store gave none), so the index needn't
     * parse or stat it again.
     */
    private val reindex: suspend (fileName: String, text: String, doc: OrgDocument, written: FileEntry?) -> Unit,
    scope: CoroutineScope,
    private val now: () -> LocalDateTime = LocalDateTime::now,
    /** Exact clock-in moments for live timers; see [ClockStartSeconds]. */
    val startSeconds: ClockStartSeconds = ClockStartSeconds(),
    /**
     * The open-clock rows read from the index now, for a decision. [runningRows]
     * may be a shared flow replaying an older emission, so this is a fresh query.
     */
    private val readRunningRows: suspend () -> List<RunningClockRow> = { runningRows.first() },
) {
    private val _writes = MutableSharedFlow<List<FileWrite>>(extraBufferCapacity = 16)

    /**
     * Every file set a clock action saved, as it lands. An editor holding an
     * unsaved buffer of one of those files uses it to move onto the new
     * revision when the write missed the lines it owns.
     */
    val writes: SharedFlow<List<FileWrite>> = _writes

    /** Open clocks, newest start first; the first is "the" running clock. */
    val running: StateFlow<List<RunningClock>> = runningRows
        .map { rows ->
            // Forget start seconds kept for clocks no longer open (one collector
            // over the rows, not a second one just for this).
            rows.toRunningClocks().also { clocks -> startSeconds.prune(clocks.map { it.id }, now()) }
        }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /**
     * Open clocks read from the index now. For a decision made right after a
     * cold start, when [running] may still hold its `emptyList()` seed.
     */
    suspend fun openClocks(): List<RunningClock> = readRunningRows().toRunningClocks()

    /**
     * Clock in on the heading at [lineIndex] of [fileName]. [base] stands in for
     * that file's disk text, when the caller holds unsaved edits to it that this
     * write should keep. [fixes] answers an earlier [ClockResult.NeedsResolution];
     * [switchConfirmed] an earlier [ClockResult.NeedsSwitch].
     */
    suspend fun clockIn(
        fileName: String,
        lineIndex: Int,
        base: OrgDocument? = null,
        fixes: Map<ClockId, ClockFix> = emptyMap(),
        switchConfirmed: Boolean = false,
    ): ClockResult = locked { vault ->
        val settings = settings.settings.first()
        val exact = now()
        val at = exact.withSecond(0).withNano(0)
        val batch = Batch(vault, base?.let { fileName to it })
        val doc = batch.doc(fileName) ?: return@locked ClockResult.NotFound
        val target = doc.headlines.firstOrNull { it.lineIndex == lineIndex } ?: return@locked ClockResult.NotFound

        // Every other open clock, re-checked against the files themselves. The
        // target's own open clock is matched by its start, not its indexed
        // line, which a stale index may have wrong.
        val own = doc.clocks(target).filter { it.isRunning }.mapTo(HashSet()) { it.start }
        val others = readRunningRows().toRunningClocks()
            .filterNot { it.fileName == fileName && it.start in own }
            .filter { batch.locate(it.id, it.lineIndex) != null }
        gate(others, fixes, switchConfirmed, at)?.let { return@locked it }

        // Close/cancel other open clocks BEFORE inserting the new clock: if the
        // new clock starts in the same minute as an open clock lower in the same
        // file, inserting first shifts that clock's line and occurrence rank,
        // causing closeInto to close the brand-new clock instead. Closing/canceling
        // never adds or removes headlines, so target's ordinal stays invariant.
        val targetOrdinal = doc.headlines.indexOf(target)
        for (other in others.bottomUp()) {
            when (val fix = fixes[other.id] ?: ClockFix.OutAt(at)) {
                is ClockFix.OutAt -> closeInto(batch, settings, other.id, fix.at, other.lineIndex)
                ClockFix.Cancel -> cancelInto(batch, other.id, other.lineIndex)
                ClockFix.Keep -> Unit
            }
        }

        val updatedDoc = batch.doc(fileName) ?: return@locked ClockResult.NotFound
        val updatedTarget = updatedDoc.headlines.getOrNull(targetOrdinal) ?: return@locked ClockResult.NotFound
        val switchTo = settings.clockInState?.takeIf { it in updatedDoc.keywords.all }
        OrgMutations.clockIn(updatedDoc, updatedTarget, at, switchTo)?.let {
            batch.put(fileName, it.text)
            // Before the write lands, so the notification it triggers already counts from it.
            if (!it.stateOnlyChanged) startSeconds.record(ClockId(fileName, at), exact)
        }
        commit(batch).takeIf { it.isNotEmpty() }?.let { ClockResult.Done(it) } ?: ClockResult.Continues
    }

    /**
     * Clock out [clock] at [at] (`org-clock-out`), switching state per Settings.
     * [base], as for [clockIn], stands in for the clock's file. [lineHint] is
     * where its heading was last seen, tried first.
     */
    suspend fun clockOut(
        clock: ClockId,
        at: LocalDateTime = now(),
        base: OrgDocument? = null,
        lineHint: Int = -1,
    ): ClockResult = locked { vault ->
        val batch = Batch(vault, base?.let { clock.fileName to it })
        if (!closeInto(batch, settings.settings.first(), clock, at.withSecond(0).withNano(0), lineHint)) {
            return@locked ClockResult.NotFound
        }
        ClockResult.Done(commit(batch))
    }

    suspend fun clockOut(clock: RunningClock, at: LocalDateTime = now(), base: OrgDocument? = null): ClockResult =
        clockOut(clock.id, at, base, clock.lineIndex)

    /** Cancel [clock] (`org-clock-cancel`): its open line goes, nothing is logged. */
    suspend fun cancel(clock: ClockId, base: OrgDocument? = null, lineHint: Int = -1): ClockResult = locked { vault ->
        val batch = Batch(vault, base?.let { clock.fileName to it })
        if (!cancelInto(batch, clock, lineHint)) return@locked ClockResult.NotFound
        ClockResult.Done(commit(batch))
    }

    suspend fun cancel(clock: RunningClock, base: OrgDocument? = null): ClockResult =
        cancel(clock.id, base, clock.lineIndex)

    /**
     * Clock in on the heading at [lineIndex] of [buffer], an editor's or a
     * capture's unsaved text, without saving it: the new clock (and the close of
     * any other clock open in [buffer]) lands in [ClockResult.Done.buffer] only,
     * for the caller to put back in its field. Clocks running anywhere else,
     * including elsewhere in [fileName] outside the buffer, are closed on disk
     * right away, so one clock still runs at a time. [fileName] is the buffer's
     * file (null for a capture draft with none yet); an indexed clock of that
     * file whose start [buffer] also holds is the buffer's, not the disk's.
     * [fixes] and [switchConfirmed] answer the gates as for [clockIn].
     */
    suspend fun clockInBuffer(
        fileName: String?,
        buffer: OrgDocument,
        lineIndex: Int,
        fixes: Map<ClockId, ClockFix> = emptyMap(),
        switchConfirmed: Boolean = false,
    ): ClockResult = locked { vault ->
        val settings = settings.settings.first()
        val exact = now()
        val at = exact.withSecond(0).withNano(0)
        val target = buffer.headlines.firstOrNull { it.lineIndex == lineIndex } ?: return@locked ClockResult.NotFound
        val bufferFile = fileName ?: BUFFER_FILE
        val own = buffer.clocks(target).filter { it.isRunning }.mapTo(HashSet()) { it.start }

        // Open clocks the buffer itself holds on other headings, then the
        // index's, minus those the buffer holds (it's the newer copy of them).
        val inBuffer = buffer.headlines.filter { it.lineIndex != lineIndex }.flatMap { h ->
            buffer.clocks(h).filter { it.isRunning && it.start !in own }
                .mapNotNull { e -> e.start?.let { RunningClock(ClockId(bufferFile, it), h.lineIndex, h.title, h.keyword) } }
        }.withOccurrences()
        val bufferStarts = buffer.headlines.flatMapTo(HashSet()) { h -> buffer.clocks(h).filter { it.isRunning }.map { it.start } }
        val batch = Batch(vault, null)
        val onDisk = readRunningRows().toRunningClocks()
            .filterNot { it.fileName == fileName && it.start in bufferStarts }
            .filter { batch.locate(it.id, it.lineIndex) != null }
        gate(inBuffer + onDisk, fixes, switchConfirmed, at)?.let { return@locked it }

        // Close/cancel in-buffer clocks before inserting the new clock so a
        // same-minute switch above an open clock cannot collide on occurrence rank.
        val targetOrdinal = buffer.headlines.indexOf(target)
        var doc = buffer
        for (other in inBuffer.bottomUp()) {
            val fix = fixes[other.id] ?: ClockFix.OutAt(at)
            // Bottom-up, so the same-stamp clocks above [other] are all still open and its rank holds.
            val h = doc.headlines.filter { h -> doc.clocks(h).any { it.isRunning && it.start == other.start } }
                .getOrNull(other.id.occurrence) ?: continue
            val text = when (fix) {
                is ClockFix.OutAt -> closeInBuffer(doc, h, settings, fix.at, other.start)
                ClockFix.Cancel -> OrgMutations.cancelClock(doc, h, start = other.start)
                ClockFix.Keep -> null
            } ?: continue
            doc = OrgParser.parse(text, buffer.keywords)
        }
        val updatedTarget = doc.headlines.getOrNull(targetOrdinal) ?: return@locked ClockResult.NotFound
        val switchTo = settings.clockInState?.takeIf { it in doc.keywords.all }
        OrgMutations.clockIn(doc, updatedTarget, at, switchTo)?.let {
            doc = OrgParser.parse(it.text, buffer.keywords)
            if (!it.stateOnlyChanged) startSeconds.record(ClockId(bufferFile, at), exact)
        }
        for (other in onDisk.bottomUp()) {
            when (val fix = fixes[other.id] ?: ClockFix.OutAt(at)) {
                is ClockFix.OutAt -> closeInto(batch, settings, other.id, fix.at, other.lineIndex)
                ClockFix.Cancel -> cancelInto(batch, other.id, other.lineIndex)
                ClockFix.Keep -> Unit
            }
        }
        val writes = commit(batch)
        if (doc.text == buffer.text && writes.isEmpty()) ClockResult.Continues
        else ClockResult.Done(writes, buffer = doc.text)
    }

    /**
     * Clock out the heading at [lineIndex] of [buffer] (its running clock), in
     * the buffer only, switching state per Settings as [clockOut] does, minus
     * auto-archive, which needs the file on disk. Null when no clock runs there.
     */
    suspend fun clockOutBuffer(buffer: OrgDocument, lineIndex: Int): String? {
        val h = buffer.headlines.firstOrNull { it.lineIndex == lineIndex } ?: return null
        return closeInBuffer(buffer, h, settings.settings.first(), now().withSecond(0).withNano(0), start = null)
    }

    /** Cancel the running clock of the heading at [lineIndex] of [buffer], in the buffer only. */
    fun cancelBuffer(buffer: OrgDocument, lineIndex: Int): String? {
        val h = buffer.headlines.firstOrNull { it.lineIndex == lineIndex } ?: return null
        return OrgMutations.cancelClock(buffer, h)
    }

    /**
     * Close [h]'s clock (the one started at [start], or its first open one) at
     * [at] in [doc]'s text, then switch to `clockOutState` as a plain keyword
     * change. Null when no such clock runs.
     */
    private fun closeInBuffer(
        doc: OrgDocument,
        h: OrgHeadline,
        settings: GroveSettings,
        at: LocalDateTime,
        start: LocalDateTime?,
    ): String? {
        val closed = OrgMutations.clockOut(doc, h, at, settings.discardZeroClocks, start = start) ?: return null
        val switchTo = settings.clockOutState?.takeIf { it in doc.keywords.all } ?: return closed
        val redoc = OrgParser.parse(closed, doc.keywords)
        val again = redoc.headlines.firstOrNull { it.lineIndex == h.lineIndex } ?: return closed
        if (again.keyword == switchTo) return closed
        return OrgMutations.changeKeyword(redoc, again, switchTo, redoc.keywords, at, ClockOutPolicy(whenDone = false))
    }

    /**
     * The confirmation a clock-in needs before closing [others], or null to go
     * ahead: the resolve dialog when they look dangling (several open, or one
     * running past [STALE_AFTER]) and some are unanswered, else the switch
     * dialog for the one other clock, unless [fixes] or [switchConfirmed]
     * already answered it.
     */
    private fun gate(
        others: List<RunningClock>,
        fixes: Map<ClockId, ClockFix>,
        switchConfirmed: Boolean,
        at: LocalDateTime,
    ): ClockResult? {
        if (others.isEmpty()) return null
        val dangling = others.size > 1 || others.any { Duration.between(it.start, at) >= STALE_AFTER }
        if (dangling) {
            val unanswered = others.filter { fixes[it.id] == null }
            return if (unanswered.isNotEmpty()) ClockResult.NeedsResolution(unanswered) else null
        }
        return if (switchConfirmed || fixes.isNotEmpty()) null else ClockResult.NeedsSwitch(others.single())
    }

    /** [block] under the vault's write lock, or [ClockResult.NotFound] when no vault comes up. */
    private suspend fun locked(block: suspend (Vault) -> ClockResult): ClockResult {
        val vault = awaitVault() ?: return ClockResult.NotFound
        return vault.withWriteLock { block(vault) }
    }

    /**
     * Close [clock] at [at] into [batch], then switch its state to
     * `clockOutState` when set (`org-clock-out-switch-to-state`), with the same
     * done/repeat/auto-archive semantics as any other state change, and with
     * clock-out-on-done off, as Emacs binds it there. False when the clock is gone.
     */
    private suspend fun closeInto(
        batch: Batch,
        settings: GroveSettings,
        clock: ClockId,
        at: LocalDateTime,
        lineHint: Int,
    ): Boolean {
        val (doc, h) = batch.locate(clock, lineHint) ?: return false
        val closed = OrgMutations.clockOut(doc, h, at, settings.discardZeroClocks, start = clock.start) ?: return false
        val redoc = batch.put(clock.fileName, closed)
        val switchTo = settings.clockOutState?.takeIf { it in doc.keywords.all } ?: return true
        val again = redoc.headlines.firstOrNull { it.lineIndex == h.lineIndex } ?: return true
        if (again.keyword == switchTo) return true
        when (
            val result = AutoArchive.apply(
                batch.vault, settings.copy(clockOutWhenDone = false), redoc, clock.fileName, again, switchTo, at,
            )
        ) {
            is StateChangeResult.Plain -> batch.put(clock.fileName, result.text)
            is StateChangeResult.Archived -> {
                batch.put(result.sourceFile, result.sourceText)
                if (result.destFile != result.sourceFile) {
                    batch.put(result.destFile, result.destText, before = result.destTextBefore, keywords = redoc.keywords)
                }
            }
        }
        return true
    }

    private suspend fun cancelInto(batch: Batch, clock: ClockId, lineHint: Int): Boolean {
        val (doc, h) = batch.locate(clock, lineHint) ?: return false
        batch.put(clock.fileName, OrgMutations.cancelClock(doc, h, start = clock.start) ?: return false)
        return true
    }

    private suspend fun commit(batch: Batch): List<FileWrite> {
        val writes = batch.writes().map { w ->
            val revisionBefore = batch.vault.revision(w.fileName)
            val written = batch.vault.save(w.fileName, w.after, w.doc)
            reindex(w.fileName, w.after, w.doc, written)
            val revisionAfter = written?.let(batch.vault::revisionOf) ?: batch.vault.revision(w.fileName)
            w.copy(revisionBefore = revisionBefore, revisionAfter = revisionAfter)
        }
        if (writes.isNotEmpty()) _writes.tryEmit(writes)
        return writes
    }

    // A cold start from a notification action can beat the settings read that
    // produces the vault, as the widget's actions found; wait briefly for it.
    private suspend fun awaitVault(): Vault? = vault.value ?: withTimeoutOrNull(5_000) { vault.filterNotNull().first() }

    /**
     * The working copies of the files one action touches, so several edits to
     * one file chain on each other, plus each file's text before the first one.
     */
    private class Batch(val vault: Vault, private val base: Pair<String, OrgDocument>?) {
        val docs = LinkedHashMap<String, OrgDocument>()
        private val before = HashMap<String, String>()
        // What cookies are counted against: the file itself, even when [base] carries typed edits.
        private val onDisk = HashMap<String, OrgDocument>()

        suspend fun doc(fileName: String): OrgDocument? = docs[fileName]
            ?: (base?.takeIf { it.first == fileName }?.second ?: vault.open(fileName))?.also {
                docs[fileName] = it
                before[fileName] = it.text
                onDisk[fileName] = if (base?.first == fileName) vault.open(fileName) ?: it else it
            }

        /**
         * Record [text] as [fileName]'s new content, parsed with [keywords]
         * (that file's own when it was already read), and return the parse.
         * [before] is the file's text ahead of this action, for a file it hadn't read.
         */
        fun put(
            fileName: String,
            text: String,
            before: String? = null,
            keywords: OrgKeywords = docs.getValue(fileName).keywords,
        ): OrgDocument {
            if (before != null) {
                this.before.putIfAbsent(fileName, before)
                onDisk.getOrPut(fileName) { OrgParser.parse(before, keywords) }
            }
            return OrgParser.parse(text, keywords).also { docs[fileName] = it }
        }

        /**
         * [clock]'s heading in its file now: the one at [lineHint] when an open
         * clock with its start is still there, else whichever heading holds one.
         */
        suspend fun locate(clock: ClockId, lineHint: Int = -1): Pair<OrgDocument, OrgHeadline>? {
            val doc = doc(clock.fileName) ?: return null
            fun holds(h: OrgHeadline) = doc.clocks(h).any { it.isRunning && it.start == clock.start }
            val h = doc.headlines.firstOrNull { it.lineIndex == lineHint }?.takeIf(::holds)
                ?: doc.headlines.filter(::holds).getOrNull(clock.occurrence)
                ?: return null
            return doc to h
        }

        fun writes(): List<FileWrite> = docs.mapNotNull { (name, doc) ->
            before[name]?.takeIf { it != doc.text }?.let {
                val counted = CookieRecount.recount(onDisk.getValue(name), doc)
                FileWrite(name, it, counted.text, counted)
            }
        }
    }

    companion object {
        /**
         * An open clock this old when another clock-in would close it is likely
         * dangling (forgotten, or left by a crashed Emacs), so it is resolved by
         * hand instead of logging the whole span.
         */
        val STALE_AFTER: Duration = Duration.ofHours(12)

        /** [ClockId.fileName] of a clock in a capture draft, which has no file yet. */
        const val BUFFER_FILE = ""
    }
}

/**
 * Index rows as [RunningClock]s, with [ClockId.occurrence] set for clocks of
 * one file that share a stamp (their order by line), in the rows' own order.
 */
internal fun List<RunningClockRow>.toRunningClocks(): List<RunningClock> = mapNotNull { it.toRunningClock() }.withOccurrences()

/** [this] with each [ClockId.occurrence] set: the clock's place, by line, among its file's clocks with its stamp. */
internal fun List<RunningClock>.withOccurrences(): List<RunningClock> {
    val groups = groupBy { it.fileName to it.start }
    if (groups.values.all { it.size == 1 }) return this
    val rank = HashMap<RunningClock, Int>()
    groups.values.forEach { same -> same.sortedBy { it.lineIndex }.forEachIndexed { i, c -> rank[c] = i } }
    return map { c -> rank.getValue(c).let { if (it == 0) c else c.copy(id = c.id.copy(occurrence = it)) } }
}

/**
 * Within each file, lowest heading first, so closing or cancelling one clock
 * never moves the lines (or the same-stamp ranks) of the ones still to do.
 */
private fun List<RunningClock>.bottomUp(): List<RunningClock> = sortedWith(compareBy<RunningClock> { it.fileName }.thenByDescending { it.lineIndex })

/** An index row as a [RunningClock]; null for a start the index holds but can't be read back. */
internal fun RunningClockRow.toRunningClock(): RunningClock? {
    val start = runCatching { LocalDateTime.parse(clockStart) }.getOrNull() ?: return null
    return RunningClock(ClockId(fileName, start), lineIndex, title, keyword)
}
