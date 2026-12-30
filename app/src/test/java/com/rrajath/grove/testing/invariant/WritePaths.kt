package com.rrajath.grove.testing.invariant

import com.rrajath.grove.attach.appendAttachmentLinksToFile
import com.rrajath.grove.attach.fileOwner
import com.rrajath.grove.attach.ownerOf
import com.rrajath.grove.capture.CaptureInserter
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.CaptureWriter
import com.rrajath.grove.capture.ShareIntake
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.clock.ClockService
import com.rrajath.grove.org.ArchiveTarget
import com.rrajath.grove.org.StatisticsCookies
import com.rrajath.grove.org.CookieRecount
import com.rrajath.grove.org.NotePlacement
import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.org.OrgHeadline
import com.rrajath.grove.org.OrgMutations
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.org.OrgTimestamp
import com.rrajath.grove.org.PlanningDates
import com.rrajath.grove.org.PlanningKind
import com.rrajath.grove.org.clocks
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.vault.AutoArchive
import com.rrajath.grove.vault.JvmFileStore
import com.rrajath.grove.vault.LineEndingFileStore
import com.rrajath.grove.vault.StateChangeResult
import com.rrajath.grove.sync.remote.FakeRemoteBackend
import com.rrajath.grove.sync.remote.FolderCopy
import com.rrajath.grove.sync.remote.Reconciler
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.vault.vaultWorkingCopy
import com.rrajath.grove.widget.composeQuickAdd
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** A vault over real files in [root], wired as the app wires it (`LineEndingFileStore` over the store). */
class DiskVault(val root: File) {
    val vault = Vault(LineEndingFileStore(JvmFileStore(root)), parseDispatcher = Dispatchers.Unconfined)

    fun put(name: String, raw: String) = File(root, name).apply { parentFile?.mkdirs() }.writeText(raw)
    fun raw(name: String): String? = File(root, name).takeIf { it.isFile }?.readText()
}

/**
 * One write path's run on one file (and, for heading paths, one heading). The
 * path does its write through [disk] the way the app does, and declares with
 * [expect] what each file it touches may look like afterwards.
 */
class PathRun(
    val disk: DiskVault,
    val doc: OrgDocument,
    /** The heading under test; null for a file-level path. */
    val h: OrgHeadline?,
    val scope: CoroutineScope,
) {
    val vault: Vault get() = disk.vault
    val expectations = linkedMapOf<String, Expect>()

    /** File names whose bytes must equal [CorpusFile.raw] exactly (a rename or move, which doesn't rewrite). */
    val movedTo = mutableListOf<String>()

    /** Set when the path doesn't apply here (no repeater, no drawer, same-file archive); not counted as run. */
    var skipped = false

    fun expect(file: String, expect: Expect) {
        expectations[file] = expect
    }

    fun skip() {
        skipped = true
    }

    val heading: OrgHeadline get() = h!!

    /**
     * Lines of real content. The parse's last "line" of a file ending in a
     * newline is the empty string after that newline: the file's terminator,
     * which no heading owns, so no range may include it. An empty file has none.
     */
    val lineCount: Int get() = when {
        doc.text.isEmpty() -> 0
        doc.text.endsWith("\n") -> doc.lines.size - 1
        else -> doc.lines.size
    }

    private fun clamp(line: Int) = line.coerceAtMost(lineCount)

    /** The heading's own lines: headline through the line before the next heading of any level. */
    fun section(h: OrgHeadline = heading): IntRange = h.lineIndex until clamp(h.contentEnd)
    fun subtree(h: OrgHeadline = heading): IntRange = h.lineIndex until clamp(doc.subtreeEndLine(h))
    fun headlineLine(h: OrgHeadline = heading): IntRange = h.lineIndex until h.lineIndex + 1

    /** Lines before the first heading (preface and intro). */
    val preamble: IntRange get() = 0 until clamp(doc.preambleEnd)

    /** The insertion point at the end of the file's content. */
    val endOfFile: IntRange get() = lineCount until lineCount

    /** The nearest heading above [h] with a lower level, or null for a top-level heading. */
    fun parentOf(h: OrgHeadline): OrgHeadline? =
        doc.headlines.lastOrNull { it.lineIndex < h.lineIndex && it.level < h.level }

    /** The lines [h] and its siblings live in: the parent's subtree, or everything below the preface. */
    fun siblingsRange(h: OrgHeadline): IntRange =
        parentOf(h)?.let { subtree(it) } ?: (preamble.last + 1 until lineCount)

    fun clockService(settings: GroveSettings = GroveSettings()): ClockService = ClockService(
        vault = MutableStateFlow(vault),
        runningRows = flowOf(emptyList()),
        settings = FakeSettingsRepository(settings),
        reindex = { _, _, _, _ -> },
        scope = scope,
        now = { NOW },
    )

    companion object {
        const val FILE = "note.org"
        const val DEST = "dest.org"
        val NOW: LocalDateTime = LocalDateTime.of(2026, 12, 1, 10, 0)
        val TODAY: LocalDate = NOW.toLocalDate()

        /** A small archive/refile destination, dressed in the same variant as the file under test. */
        const val DEST_SEED = "#+TITLE: Destination\n\n* Existing entry\n  Old body.\n"
    }
}

/** A vault write path, run once per corpus file (file-level) or once per sampled heading. */
class WritePath(
    val name: String,
    val perHeading: Boolean,
    /** Seed [PathRun.DEST] next to the file under test. */
    val needsDest: Boolean = false,
    val run: suspend PathRun.() -> Unit,
) {
    override fun toString() = name
}

/**
 * Every vault write path from the M1 inventory (`internal/testing-overhaul/write-paths.md`),
 * reduced to the transform it runs and saved through a real [Vault], so the
 * bytes on disk are what gets judged. The screen around each one (lock, re-read,
 * revision checks) is M3's subject, not this one's.
 */
object WritePaths {

    private fun ts(day: Int, repeat: Boolean = false) = OrgTimestamp(
        LocalDate.of(2026, 12, day),
        time = if (day % 2 == 0) LocalTime.of(9, 30) else null,
        repeater = if (repeat) OrgTimestamp.parse("<2026-12-01 Tue +1w>")?.repeater else null,
    )

    private suspend fun PathRun.saveWithin(text: String?, range: IntRange) {
        if (text == null) return skip()
        vault.save(PathRun.FILE, text)
        expect(PathRun.FILE, Expect.Within(range))
    }

    private suspend fun PathRun.saveExpecting(text: String?, expect: Expect) {
        if (text == null) return skip()
        vault.save(PathRun.FILE, text)
        expect(PathRun.FILE, expect)
    }

    /** The keyword after [current] in the cycle `none → todo... → done... → none`. */
    private fun nextKeyword(doc: OrgDocument, current: String?): String? {
        val all = doc.keywords.all
        val i = all.indexOf(current)
        return if (i == -1) all.firstOrNull() else all.getOrNull(i + 1)
    }

    private fun archiveSettings(file: String) = GroveSettings(
        autoArchiveDoneItems = true,
        autoArchiveFile = file,
    )

    /** Run AutoArchive.apply as Search, the Ledger widget and Outline do, saving source then destination. */
    private suspend fun PathRun.stateChange(keyword: String?, settings: GroveSettings) {
        when (val r = AutoArchive.apply(vault, settings, doc, PathRun.FILE, heading, keyword, PathRun.NOW)) {
            is StateChangeResult.Plain -> saveWithin(r.text, withCounted(section()))
            is StateChangeResult.Archived -> {
                // A same-file archive moves the subtree within the file; its
                // range isn't a contiguous span, so it is left to the refile tests.
                if (r.destFile == r.sourceFile) return skip()
                vault.save(r.sourceFile, r.sourceText)
                vault.save(r.destFile, r.destText)
                expect(PathRun.FILE, Expect.Within(withCounted(subtree())))
                if (r.destFile == PathRun.DEST) expect(PathRun.DEST, Expect.Insertion())
            }
        }
    }

    /** [range] widened up to the outermost ancestor whose statistics cookie a recount may rewrite. */
    private fun PathRun.withCounted(range: IntRange): IntRange {
        val counted = generateSequence(parentOf(heading)) { parentOf(it) }
            .lastOrNull { StatisticsCookies.ranges(it.title).isNotEmpty() }
        return (counted?.lineIndex ?: range.first) until range.last + 1
    }

    private fun PathRun.captureTarget(location: TargetLocation.UnderHeading): OrgHeadline? =
        CaptureInserter.findTarget(doc, location)

    private fun PathRun.underHeading(appendLast: Boolean) =
        TargetLocation.UnderHeading(path = CaptureInserter.outlinePath(doc, heading), appendLast = appendLast)

    val all: List<WritePath> = listOf(
        // ---- Keyword and state (Outline, Read, Agenda, Search, Editor sheet, reminder Done, Ledger widget)
        WritePath("state: next keyword", perHeading = true) {
            stateChange(nextKeyword(doc, heading.keyword), GroveSettings())
        },
        WritePath("state: mark done", perHeading = true) {
            val done = doc.keywords.done.firstOrNull() ?: return@WritePath skip()
            if (heading.keyword == done) return@WritePath skip()
            saveWithin(OrgMutations.changeKeyword(doc, heading, done, doc.keywords, PathRun.NOW), section())
        },
        WritePath("state: done with auto-archive to another file", perHeading = true, needsDest = true) {
            val done = doc.keywords.done.firstOrNull() ?: return@WritePath skip()
            if (heading.keyword == done) return@WritePath skip()
            stateChange(done, archiveSettings(PathRun.DEST))
        },
        WritePath("state: bulk done on every heading", perHeading = false) {
            val done = doc.keywords.done.firstOrNull() ?: return@WritePath skip()
            val lines = doc.headlines.map { it.lineIndex }.toSet()
            val r = AutoArchive.applyToEach(vault, GroveSettings(), doc, PathRun.FILE, lines, done, PathRun.NOW)
                ?: return@WritePath skip()
            saveWithin(r.sourceText, preamble.last + 1 until lineCount)
        },
        WritePath("repeater: advance planning", perHeading = true) {
            val kind = when {
                heading.planning.scheduled?.repeater != null -> PlanningKind.SCHEDULED
                heading.planning.deadline?.repeater != null -> PlanningKind.DEADLINE
                else -> return@WritePath skip()
            }
            saveWithin(OrgMutations.advanceRepeatingPlanning(doc, heading, kind, PathRun.NOW), section())
        },
        WritePath("repeater: advance active timestamp", perHeading = true) {
            val stamp = heading.activeTimestamps.firstOrNull { it.repeater != null } ?: return@WritePath skip()
            saveWithin(OrgMutations.advanceActiveTimestamp(doc, heading, stamp.date, PathRun.NOW), section())
        },

        // ---- Statistics cookies (every user-action writer recounts before saving)
        WritePath("cookies: delete a task", perHeading = true) {
            val text = CookieRecount.recount(doc, OrgMutations.deleteSubtree(doc, heading))
            saveWithin(text, withCounted(subtree()))
        },
        WritePath("cookies: add a captured task", perHeading = true) {
            val loc = underHeading(appendLast = true)
            val target = captureTarget(loc) ?: return@WritePath skip()
            val ins = CaptureInserter.insert(doc.text, loc, "* TODO Captured", PathRun.TODAY, doc.keywords)
            val end = subtree(target).last + 1
            val top = generateSequence(target) { parentOf(it) }.last()
            saveWithin(CaptureInserter.recounted(doc, ins).newText, top.lineIndex until end)
        },

        // ---- Headline fields
        WritePath("priority: toggle", perHeading = true) {
            val p = if (heading.priority == 'A') null else 'A'
            saveWithin(OrgMutations.setPriority(doc, heading, p), headlineLine())
        },
        WritePath("tags: add", perHeading = true) {
            saveWithin(OrgMutations.setTags(doc, heading, heading.tags + "harness"), headlineLine())
        },
        WritePath("tags: remove last", perHeading = true) {
            if (heading.tags.isEmpty()) return@WritePath skip()
            saveWithin(OrgMutations.setTags(doc, heading, heading.tags.dropLast(1)), headlineLine())
        },

        // ---- Planning (Dates sheet, Reschedule, Search swipe, widget quick add)
        WritePath("planning: set scheduled, deadline and an event", perHeading = true) {
            val text = OrgMutations.setPlanningAndActiveTimestamps(doc, heading, PlanningDates(ts(3), ts(4), listOf(ts(5))))
            saveWithin(text, section())
        },
        WritePath("planning: clear", perHeading = true) {
            val text = OrgMutations.setPlanningAndActiveTimestamps(doc, heading, PlanningDates.None)
            saveWithin(text, section())
        },

        // ---- Drawers (org-id, attach, CREATED, LOGBOOK notes)
        WritePath("property: upsert ID", perHeading = true) {
            saveWithin(OrgMutations.upsertProperty(doc, heading, "ID", "harness-id"), section())
        },
        WritePath("logbook: add note", perHeading = true) {
            val at = OrgTimestamp(PathRun.TODAY, LocalTime.of(10, 0), active = false)
            saveWithin(OrgMutations.appendLogbookNote(doc, heading, "harness note", at), section())
        },
        WritePath("file property: upsert ID", perHeading = false) {
            saveWithin(OrgMutations.upsertFileProperty(doc, "ID", "harness-file-id"), preamble)
        },
        // Background attach import finishing (applyAttachDoneToFile): links at the end of the owner's body.
        WritePath("attach: links and ID into a heading", perHeading = true) {
            val owner = doc.ownerOf(heading)
            val r = appendAttachmentLinksToFile(doc.text, owner, "harness-attach-id", listOf("photo.jpg"), "ATTACH")
            saveWithin(r?.text, section())
        },
        WritePath("attach: links and ID into the file", perHeading = false) {
            val r = appendAttachmentLinksToFile(doc.text, doc.fileOwner(), "harness-attach-id", listOf("photo.jpg"), "")
            saveWithin(r?.text, preamble)
        },

        // ---- Clocking (ClockService saves through the vault itself)
        WritePath("clock: in", perHeading = true) {
            clockService().clockIn(PathRun.FILE, heading.lineIndex)
            expect(PathRun.FILE, Expect.Within(section()))
        },
        WritePath("clock: in then out", perHeading = true) {
            val service = clockService()
            service.clockIn(PathRun.FILE, heading.lineIndex)
            val running = vault.open(PathRun.FILE)?.let { d ->
                d.headlines.firstOrNull { it.lineIndex == heading.lineIndex }?.let { d.clocks(it) }
            }?.firstOrNull { it.isRunning }?.start ?: return@WritePath skip()
            service.clockOut(
                com.rrajath.grove.clock.ClockId(PathRun.FILE, running),
                at = PathRun.NOW.plusMinutes(30), lineHint = heading.lineIndex,
            )
            expect(PathRun.FILE, Expect.Within(section()))
        },
        WritePath("clock: in then cancel restores the file", perHeading = true) {
            // org-clock-cancel also drops a LOGBOOK left with only blank lines.
            val reshapes = doc.clocks(heading).any { it.isRunning } ||
                (OrgMutations.headingDrawerRange(doc, heading, ":LOGBOOK:") != null && heading.logbook.all { it.isBlank() })
            val service = clockService()
            service.clockIn(PathRun.FILE, heading.lineIndex)
            val running = vault.open(PathRun.FILE)?.let { d ->
                d.headlines.firstOrNull { it.lineIndex == heading.lineIndex }?.let { d.clocks(it) }
            }?.firstOrNull { it.isRunning }?.start ?: return@WritePath skip()
            service.cancel(com.rrajath.grove.clock.ClockId(PathRun.FILE, running), lineHint = heading.lineIndex)
            // Resuming a clock the heading already had, then cancelling it, drops that clock too.
            expect(PathRun.FILE, if (reshapes) Expect.Within(section()) else Expect.Unchanged)
        },

        // ---- Structure (Outline, Read, Editor)
        WritePath("subtree: delete", perHeading = true) {
            saveWithin(OrgMutations.deleteSubtree(doc, heading), subtree())
        },
        WritePath("subtree: move up", perHeading = true) {
            saveWithin(OrgMutations.moveSubtree(doc, heading, -1)?.first, siblingsRange(heading))
        },
        WritePath("subtree: move down", perHeading = true) {
            saveWithin(OrgMutations.moveSubtree(doc, heading, 1)?.first, siblingsRange(heading))
        },
        WritePath("subtree: promote", perHeading = true) {
            saveWithin(OrgMutations.promoteSubtree(doc, heading), subtree())
        },
        WritePath("subtree: demote", perHeading = true) {
            saveWithin(OrgMutations.demoteSubtree(doc, heading), subtree())
        },
        WritePath("refile: within the file", perHeading = true) {
            val target = doc.headlines.firstOrNull { it.level == 1 && it.lineIndex !in subtree() }
                ?: return@WritePath skip()
            val text = OrgMutations.refileWithinFile(doc, heading, target.lineIndex)?.first
            val from = minOf(heading.lineIndex, target.lineIndex)
            val to = maxOf(subtree().last + 1, subtree(target).last + 1)
            saveWithin(text, from until to)
        },
        WritePath("refile: to another file", perHeading = true, needsDest = true) {
            val w = AutoArchive.refileSubtree(vault, doc, PathRun.FILE, heading, ArchiveTarget(PathRun.DEST, emptyList()))
                ?: return@WritePath skip()
            vault.save(w.sourceFile, w.sourceText)
            vault.save(w.destFile, w.destText)
            expect(PathRun.FILE, Expect.Within(withCounted(subtree())))
            expect(PathRun.DEST, Expect.Insertion())
        },

        // ---- New notes (Outline FAB and menus, share sheet, widget quick add)
        WritePath("note: new child", perHeading = true) {
            val text = OrgMutations.newChild(doc, heading, "Harness child").first
            saveExpecting(text, Expect.Insertion(heading.lineIndex + 1 until subtree().last + 1))
        },
        WritePath("note: sibling above", perHeading = true) {
            val text = OrgMutations.insertSiblingAbove(doc, heading, "Harness above").first
            saveExpecting(text, Expect.Insertion(heading.lineIndex until heading.lineIndex))
        },
        WritePath("note: sibling below", perHeading = true) {
            val end = subtree().last + 1
            saveExpecting(OrgMutations.insertSiblingBelow(doc, heading, "Harness below").first, Expect.Insertion(end until end))
        },
        WritePath("note: new top-level", perHeading = false) {
            saveExpecting(OrgMutations.newTopLevel(doc, "Harness top").first, Expect.Insertion(endOfFile))
        },
        WritePath("share: into a heading", perHeading = true) {
            val path = CaptureInserter.outlinePath(doc, heading)
            val target = CaptureInserter.findByPath(doc, path) ?: return@WritePath skip()
            val placed = ShareIntake.place(
                doc, path, NotePlacement.BOTTOM, ShareIntake.Note("Shared", "https://example.com"),
                OrgMutations.NewNoteOptions(createdAt = PathRun.NOW),
            )
            saveExpecting(placed.text, Expect.Insertion(target.lineIndex + 1 until subtree(target).last + 1))
        },
        WritePath("share: one-tap template", perHeading = false) {
            // The share sheet's one-tap save: CaptureWriter, the Capture Editor's insert step.
            val template = CaptureTemplate(
                id = "bookmark", name = "Bookmark", targetFile = PathRun.FILE,
                location = TargetLocation.BottomOfFile, template = "* Shared",
            )
            CaptureWriter.upsert(vault, template, "* Shared", PathRun.TODAY, bodyOnly = false, previous = null, Dispatchers.Unconfined)
            expect(PathRun.FILE, Expect.Insertion(endOfFile))
        },
        WritePath("share: top of the file", perHeading = false) {
            val placed = ShareIntake.place(
                doc, emptyList(), NotePlacement.TOP, ShareIntake.Note("Shared", null), OrgMutations.NewNoteOptions(),
            )
            saveExpecting(placed.text, Expect.Insertion(preamble.last + 1 until preamble.last + 1))
        },
        WritePath("quick add: under a heading (widget)", perHeading = true) {
            val path = CaptureInserter.outlinePath(doc, heading)
            val target = CaptureInserter.findByPath(doc, path) ?: return@WritePath skip()
            val (text, _) = composeQuickAdd(
                doc.text, path, "Quick add", doc.keywords, 'B', PlanningDates(ts(7), ts(8), listOf(ts(9))), "quick-id", PathRun.NOW,
            )
            saveExpecting(text, Expect.Insertion(target.lineIndex + 1 until subtree(target).last + 1))
        },

        // ---- Capture (save and 5 s autosave)
        WritePath("capture: under a heading, first child", perHeading = true) {
            val loc = underHeading(appendLast = false)
            val target = captureTarget(loc) ?: return@WritePath skip()
            val ins = CaptureInserter.insert(doc.text, loc, "* TODO Captured\nbody", PathRun.TODAY, doc.keywords)
            saveExpecting(ins.newText, Expect.Insertion(target.lineIndex + 1 until subtree(target).last + 1))
        },
        WritePath("capture: under a heading, last child", perHeading = true) {
            val loc = underHeading(appendLast = true)
            val target = captureTarget(loc) ?: return@WritePath skip()
            val ins = CaptureInserter.insert(doc.text, loc, "* TODO Captured\nbody", PathRun.TODAY, doc.keywords)
            saveExpecting(ins.newText, Expect.Insertion(target.lineIndex + 1 until subtree(target).last + 1))
        },
        WritePath("capture: into a heading's body", perHeading = true) {
            val loc = underHeading(appendLast = true)
            val target = captureTarget(loc) ?: return@WritePath skip()
            val ins = CaptureInserter.insert(doc.text, loc, "captured body line", PathRun.TODAY, doc.keywords, bodyOnly = true)
            saveExpecting(ins.newText, Expect.Insertion(target.lineIndex + 1 until section(target).last + 1))
        },
        WritePath("capture: top of the file", perHeading = false) {
            val ins = CaptureInserter.insert(doc.text, TargetLocation.TopOfFile, "* Captured", PathRun.TODAY, doc.keywords)
            saveExpecting(ins.newText, Expect.Insertion(preamble.last + 1 until preamble.last + 1))
        },
        WritePath("capture: bottom of the file", perHeading = false) {
            val ins = CaptureInserter.insert(doc.text, TargetLocation.BottomOfFile, "* Captured", PathRun.TODAY, doc.keywords)
            saveExpecting(ins.newText, Expect.Insertion(endOfFile))
        },
        WritePath("capture: datetree", perHeading = false) {
            val ins = CaptureInserter.insert(doc.text, TargetLocation.Datetree(), "* Captured", PathRun.TODAY, doc.keywords)
            saveExpecting(ins.newText, Expect.Insertion())
        },
        WritePath("capture: draft removed from a heading", perHeading = true) {
            val loc = underHeading(appendLast = true)
            if (captureTarget(loc) == null) return@WritePath skip()
            val ins = CaptureInserter.insert(doc.text, loc, "* TODO Draft\nbody", PathRun.TODAY, doc.keywords)
            saveExpecting(CaptureInserter.removeInsertion(ins.newText, ins), Expect.Unchanged)
        },
        WritePath("capture: draft removed from the top of the file", perHeading = false) {
            val ins = CaptureInserter.insert(doc.text, TargetLocation.TopOfFile, "* Draft", PathRun.TODAY, doc.keywords)
            saveExpecting(CaptureInserter.removeInsertion(ins.newText, ins), Expect.Unchanged)
        },
        WritePath("capture: draft removed from the bottom of the file", perHeading = false) {
            val ins = CaptureInserter.insert(doc.text, TargetLocation.BottomOfFile, "* Draft", PathRun.TODAY, doc.keywords)
            saveExpecting(CaptureInserter.removeInsertion(ins.newText, ins), Expect.Unchanged)
        },
        WritePath("capture: draft removed from a datetree", perHeading = false) {
            val ins = CaptureInserter.insert(doc.text, TargetLocation.Datetree(), "* Draft", PathRun.TODAY, doc.keywords)
            saveExpecting(CaptureInserter.removeInsertion(ins.newText, ins), Expect.Unchanged)
        },
        WritePath("roam: append to an existing node", perHeading = false) {
            val ins = CaptureInserter.appendVerbatim(doc.text, "* Appended\nbody")
            saveExpecting(ins.newText, Expect.Insertion(endOfFile))
        },

        // ---- Editor saves
        // The editor's span is the parse's subtree, terminator included (EditorViewModel.writeBuffer).
        WritePath("editor: save an unchanged subtree", perHeading = true) {
            val end = doc.subtreeEndLine(heading)
            val text = OrgMutations.replaceSpan(doc, heading.lineIndex, end, OrgMutations.subtreeText(doc, heading)).first
            saveExpecting(text, Expect.Unchanged)
        },
        WritePath("editor: save an edited subtree", perHeading = true) {
            val r = subtree()
            val buffer = OrgMutations.subtreeText(doc, heading).let { t ->
                val nl = t.indexOf('\n')
                if (nl == -1) "$t edited" else t.substring(0, nl) + " edited" + t.substring(nl)
            }
            saveWithin(OrgMutations.replaceSpan(doc, heading.lineIndex, doc.subtreeEndLine(heading), buffer).first, r)
        },
        WritePath("editor: save unchanged heading drawers", perHeading = true) {
            val ranges = listOfNotNull(
                OrgMutations.headingDrawerRange(doc, heading, ":PROPERTIES:"),
                OrgMutations.headingDrawerRange(doc, heading, ":LOGBOOK:"),
            )
            if (ranges.isEmpty()) return@WritePath skip()
            var text = doc.text
            for (range in ranges) {
                val d = OrgParser.parse(text, doc.keywords)
                text = OrgMutations.replaceLines(d, range, OrgMutations.regionText(d, range))
            }
            saveExpecting(text, Expect.Unchanged)
        },
        WritePath("editor: save unchanged file regions", perHeading = false) {
            val ranges = listOfNotNull(
                OrgMutations.introRange(doc),
                OrgMutations.prefaceRange(doc),
                OrgMutations.fileDrawerRange(doc),
            )
            if (ranges.isEmpty()) return@WritePath skip()
            for (range in ranges) {
                val d = vault.open(PathRun.FILE) ?: return@WritePath skip()
                vault.save(PathRun.FILE, OrgMutations.replaceLines(d, range, OrgMutations.regionText(d, range)))
            }
            expect(PathRun.FILE, Expect.Unchanged)
        },
        WritePath("editor: save the whole file unchanged", perHeading = false) {
            saveExpecting(doc.text, Expect.Unchanged)
        },

        // ---- Notebook files (Notebooks screen)
        WritePath("notebook: rename", perHeading = false) {
            if (!vault.renameNotebook(PathRun.FILE, "renamed.org")) return@WritePath skip()
            movedTo += "renamed.org"
        },
        WritePath("notebook: move into a folder", perHeading = false) {
            val moved = vault.moveNotebook(PathRun.FILE, "folder") ?: return@WritePath skip()
            movedTo += moved
        },

        // ---- Sync with a server
        WritePath("sync: pull a file from the server", perHeading = false) {
            // The working copy sits inside this disk, so the pulled bytes are judged like any other move.
            val copy = vaultWorkingCopy(disk.root, "v").apply { mkdirs() }
            val server = FakeRemoteBackend().apply { put("pulled.org", disk.raw(PathRun.FILE)!!) }
            val result = Reconciler("v", disk.root, server, { Vault(JvmFileStore(copy)) }, Dispatchers.Unconfined).reconcile()
            check(result.changedHere == setOf("pulled.org")) { "$result" }
            movedTo += File(copy, "pulled.org").relativeTo(disk.root).invariantSeparatorsPath
        },
        WritePath("sync: keep the server's text beside a changed note", perHeading = false) {
            val copy = vaultWorkingCopy(disk.root, "v").apply { mkdirs() }
            val note = File(copy, "note.org").apply { writeText("* Written here\n") }
            val server = FakeRemoteBackend().apply { put("note.org", disk.raw(PathRun.FILE)!!) }
            val result = Reconciler("v", disk.root, server, { Vault(JvmFileStore(copy)) }, Dispatchers.Unconfined).reconcile()
            check(note.readText() == "* Written here\n") { "the note itself changed" }
            movedTo += File(copy, result.changedHere.single()).relativeTo(disk.root).invariantSeparatorsPath
        },
        WritePath("export: copy the vault into another folder", perHeading = false) {
            val folder = File(disk.root, ".moved").apply { mkdirs() }
            FolderCopy(JvmFileStore(disk.root), JvmFileStore(folder)).copy()
            movedTo += File(folder, PathRun.FILE).relativeTo(disk.root).invariantSeparatorsPath
        },
    )
}
