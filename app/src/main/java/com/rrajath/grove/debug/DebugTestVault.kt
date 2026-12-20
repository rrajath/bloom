// i18n: debug-build test hooks, never translate
package com.rrajath.grove.debug

import android.content.Context
import android.content.Intent
import com.rrajath.grove.BuildConfig
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.settings.DockAction
import com.rrajath.grove.vault.TestVaultHook
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * Test-only activation of the directory-vault hook, driven by extras on
 * `MainActivity`'s launch intent so Maestro (Layer 3) and the `:macrobenchmark`
 * module (Layer 4) can start from a populated vault with no SAF picker and no
 * onboarding.
 *
 * ```
 * adb shell am start -n com.rrajath.grove.debug/com.rrajath.grove.MainActivity \
 *   --ez grove_test_direct_vault true --ez grove_test_seed true
 * ```
 *
 * Every entry point is a no-op unless [BuildConfig.TEST_HOOKS], which is on for
 * the `debug` and `benchmark` build types and off for `release` (R8 then
 * dead-strips this). The `.org` fixtures the small seed reads are only copied
 * into those two variants' assets (`copy{Debug,Benchmark}TestFixtures` in
 * `app/build.gradle.kts`).
 */
object DebugTestVault {

    const val EXTRA_DIRECT_VAULT = "grove_test_direct_vault"
    const val EXTRA_SEED = "grove_test_seed"

    /**
     * String extra naming a fixture set to seed instead of the flat `.org`
     * fixtures. `attachments` ([DebugTestAttachments]) seeds notes with their
     * attachment folders.
     */
    const val EXTRA_SEED_SET = "grove_test_seed_set"

    /** Boolean extra: wipe the test vault, so the next flow starts clean. */
    const val EXTRA_CLEANUP = "grove_test_cleanup"

    /**
     * Int extra: when > 0, seed a large *synthetic* vault instead of the bundled
     * fixtures — [size] small notebooks plus one [LARGE_OUTLINE_HEADINGS]-heading
     * outline, for the scroll benchmarks.
     */
    const val EXTRA_VAULT_SIZE = "grove_test_vault_size"

    /**
     * Boolean extra, with [EXTRA_VAULT_SIZE]: the large vault also carries
     * clock data for the clock perf gate. Every notebook gets a scheduled TODO
     * with logged time (Agenda rows), and the outline opens with a long,
     * scheduled-today heading that has an open clock (one clock running).
     */
    const val EXTRA_CLOCK = "grove_test_clock"

    /**
     * Int extra: when > 0, seed a synthetic vault of that many dated headings
     * for the calendar macrobenchmark, spread over about six months either side
     * of today (see [seedCalendar]). Takes precedence over [EXTRA_VAULT_SIZE].
     */
    const val EXTRA_CALENDAR_HEADINGS = "grove_test_calendar_headings"

    /**
     * Boolean extra: upsert [ShareTemplates] (one share template that saves in
     * one tap, one that opens the Capture Editor) for the share-sheet journey.
     */
    const val EXTRA_SEED_SHARE_TEMPLATES = "grove_test_seed_share_templates"

    /**
     * String extra: use the folder of this name under the app's external files
     * dir as the vault, exactly as it is: never seeded, wiped or marked. The
     * Roam macrobenchmark points it at a `scripts/gen-roam-perf-vault.py` vault
     * that `scripts/perf-benchmark.sh --roam-scale` pushed there. Takes
     * precedence over every seed extra.
     */
    const val EXTRA_VAULT_DIR = "grove_test_vault_dir"

    /**
     * Boolean extra: turn on Linked Notes (Org-roam over the whole vault), Backlinks and
     * Suggestions, set the dailies location to `daily` (the generated Roam vaults' layout), and
     * put Linked Notes Lookup in the Notebooks dock's left slot.
     */
    const val EXTRA_ROAM = "grove_test_roam"

    /** The dailies folder of a `gen-roam-perf-vault.py` vault. */
    private const val ROAM_DAILIES_DIR = "daily"

    /** Fixture templates for `.maestro/scripts/14-share-intake.sh`; ids are what the journey taps. */
    object ShareTemplates {
        const val ONE_TAP_ID = "maestro-share-one-tap"
        const val EDITOR_ID = "maestro-share-editor"
        const val TARGET_FILE = "reading-list.org"

        val all = listOf(
            CaptureTemplate(
                id = ONE_TAP_ID,
                name = "Read Later",
                targetFile = TARGET_FILE,
                location = TargetLocation.BottomOfFile,
                template = "* %shared_text",
            ),
            CaptureTemplate(
                id = EDITOR_ID,
                name = "Literature",
                targetFile = TARGET_FILE,
                location = TargetLocation.BottomOfFile,
                template = "* %shared_text\n%?",
            ),
        )
    }

    private const val LARGE_OUTLINE_HEADINGS = 500

    /** Headings per generated file in the calendar benchmark vault. */
    private const val CALENDAR_HEADINGS_PER_FILE = 50

    /** The calendar vault's dates fall within this many days either side of today. */
    private const val CALENDAR_SPREAD_DAYS = 183L

    /** Body lines under the clocked heading, so Read mode has something to scroll. */
    private const val CLOCKED_BODY_LINES = 150

    /** The open clock's age at seed time. */
    private const val CLOCK_AGE_MINUTES = 25L

    /** Hours per reseed bucket, well under `ClockService`'s 12 h stale threshold. */
    private const val CLOCK_RESEED_HOURS = 4

    /** Directory name under the app's external files dir used as the test vault root. */
    private const val VAULT_DIR = "testvault"

    /**
     * Non-`.org` marker file holding a signature of whatever seed last populated
     * [VAULT_DIR]. The scroll benchmarks launch COLD × 10 iterations, so
     * `applyFromLaunchIntent` runs ~10 times per test; without this guard each
     * run would `wipe` + rewrite ~560 files, bumping every mtime and forcing the
     * app to fully re-index the vault before the Notebooks list appears, which
     * blew past the launch timeout on a slow emulator. When the signature
     * already matches, seeding is a no-op and only the first iteration pays the
     * write + index cost.
     *
     * The signature covers the seed *shape* (kind + counts), not file contents,
     * so after changing the generated `.org` bodies below, delete the vault dir
     * (or bump a count) to force a reseed.
     */
    private const val SEED_MARKER = ".grove-seed"

    /**
     * Called from `MainActivity.onCreate` and `ShareReceiverActivity.onCreate` before
     * content is set (a cold share has no other way to learn the in-memory vault).
     */
    fun applyFromLaunchIntent(context: Context, intent: Intent?) {
        if (!BuildConfig.TEST_HOOKS || intent == null) return
        if (!intent.getBooleanExtra(EXTRA_DIRECT_VAULT, false)) return

        if (intent.getBooleanExtra(EXTRA_ROAM, false)) enableRoam(context)
        val existing = intent.getStringExtra(EXTRA_VAULT_DIR)
        if (existing != null) {
            // A bare folder name only: the vault must stay inside the app's own files dir.
            require(existing.isNotBlank() && '/' !in existing && existing != "." && existing != "..") {
                "$EXTRA_VAULT_DIR must be a folder name, got \"$existing\""
            }
            val dir = File(context.getExternalFilesDir(null), existing)
            check(dir.isDirectory) { "$EXTRA_VAULT_DIR: ${dir.path} doesn't exist; push the vault first" }
            TestVaultHook.useDirectory(dir)
            return
        }
        val root = File(context.getExternalFilesDir(null), VAULT_DIR).apply { mkdirs() }
        val size = intent.getIntExtra(EXTRA_VAULT_SIZE, 0)
        val calendarHeadings = intent.getIntExtra(EXTRA_CALENDAR_HEADINGS, 0)
        when {
            intent.getBooleanExtra(EXTRA_CLEANUP, false) -> DebugTestAttachments.wipe(root)
            calendarHeadings > 0 -> seedCalendar(root, calendarHeadings)
            size > 0 -> seedLarge(root, size, intent.getBooleanExtra(EXTRA_CLOCK, false))
            intent.getStringExtra(EXTRA_SEED_SET) == DebugTestAttachments.SET_NAME -> DebugTestAttachments.seedVault(root)
            intent.getBooleanExtra(EXTRA_SEED, false) -> seed(context, root)
        }
        if (intent.getBooleanExtra(EXTRA_SEED_SHARE_TEMPLATES, false)) seedShareTemplates(context)
        TestVaultHook.useDirectory(root)
    }

    /** See [EXTRA_ROAM]; blocking so the first screen already reads the Roam settings. Writes only what differs. */
    private fun enableRoam(context: Context) {
        val repo = (context.applicationContext as GroveApplication).settingsRepository
        runBlocking {
            val s = repo.settings.first()
            if (s.orgRoamFolder != "") repo.setOrgRoamFolder("")
            if (!s.linkedNotesShowBacklinks) repo.setLinkedNotesShowBacklinks(true)
            if (!s.linkedNotesShowSuggestions) repo.setLinkedNotesShowSuggestions(true)
            if (s.orgRoamDailiesDirectory != ROAM_DAILIES_DIR) repo.setOrgRoamDailiesDirectory(ROAM_DAILIES_DIR)
            // The Lookup macrobenchmark opens the sheet from the dock's start slot.
            if (s.notebooksDockLeft != DockAction.LINKED_NOTES_LOOKUP) repo.setNotebooksDockLeft(DockAction.LINKED_NOTES_LOOKUP)
            // The baseline profile's Roam journey opens Dailies from the end slot.
            if (s.notebooksDockRight != DockAction.DAILIES) repo.setNotebooksDockRight(DockAction.DAILIES)
        }
    }

    /** Upsert [ShareTemplates]; blocking so the templates exist before the journey shares. */
    private fun seedShareTemplates(context: Context) {
        val repo = (context.applicationContext as GroveApplication).templatesRepository
        runBlocking { ShareTemplates.all.forEach { repo.upsert(it) } }
    }

    /** Wipe [root] and rewrite it from the debug/benchmark APK's bundled `.org` fixtures. */
    private fun seed(context: Context, root: File) {
        val names = context.assets.list("fixtures").orEmpty().filter { it.endsWith(".org") }
        val signature = "fixtures:" + names.sorted().joinToString(",")
        if (isSeeded(root, signature)) return
        wipe(root)
        names.forEach { name ->
            context.assets.open("fixtures/$name").use { input ->
                File(root, name).outputStream().use { input.copyTo(it) }
            }
        }
        markSeeded(root, signature)
    }

    /**
     * Wipe [root] and fill it with generated content sized for the scroll
     * benchmarks: [notebooks] short files plus one long single-file outline.
     */
    private fun seedLarge(root: File, notebooks: Int, clock: Boolean = false) {
        val now = LocalDateTime.now()
        // The clocked seed dates its schedules and open clock from now, so it
        // reseeds per day and per [CLOCK_RESEED_HOURS] bucket: the clock never
        // goes stale (which would raise the resolve dialog mid-benchmark).
        val clockTag = if (clock) ":clock:${now.toLocalDate()}:${now.hour / CLOCK_RESEED_HOURS}" else ""
        val signature = "large:$notebooks:$LARGE_OUTLINE_HEADINGS$clockTag"
        if (isSeeded(root, signature)) return
        wipe(root)
        val today = now.toLocalDate()
        File(root, "big-outline.org").writeText(
            buildString {
                append("#+TITLE: Big Outline\n\n")
                if (clock) {
                    append("* TODO Clocked heading\n")
                    append("SCHEDULED: ${active(today)}\n")
                    append(":LOGBOOK:\n")
                    append("CLOCK: ${inactive(now.minusMinutes(CLOCK_AGE_MINUTES))}\n")
                    append(closedClock(now.minusDays(1), 60))
                    append(":END:\n")
                    repeat(CLOCKED_BODY_LINES) { i -> append("Body paragraph ${i + 1} of the clocked heading.\n\n") }
                }
                repeat(LARGE_OUTLINE_HEADINGS) { i ->
                    append("* Heading ${i + 1}\n")
                    append("  Body line for heading ${i + 1}.\n")
                }
            },
        )
        repeat(notebooks) { i ->
            val task = if (!clock) {
                ""
            } else {
                "* TODO Task ${i + 1}\nSCHEDULED: ${active(today.plusDays((i % 7).toLong()))}\n" +
                    ":LOGBOOK:\n" + closedClock(now.minusDays(2L + i % 5), 15 + (i % 4) * 15) + ":END:\n"
            }
            File(root, "notebook-%03d.org".format(i + 1)).writeText(
                "#+TITLE: Notebook ${i + 1}\n\n* Item A\n  Note body.\n* Item B\n$task",
            )
        }
        markSeeded(root, signature)
    }

    /**
     * Wipe [root] and write [headings] dated headings, [CALENDAR_HEADINGS_PER_FILE]
     * per file, for the calendar benchmark. Dates spread deterministically over
     * today ± [CALENDAR_SPREAD_DAYS] and mix every kind the calendar projects:
     * timed and untimed SCHEDULED, DEADLINE, weekly repeaters, timed events,
     * multi-day ranges and done tasks. Reseeds daily, since repeats project from today.
     */
    private fun seedCalendar(root: File, headings: Int) {
        val today = LocalDate.now()
        val signature = "calendar:$headings:$today"
        if (isSeeded(root, signature)) return
        wipe(root)
        val files = (headings + CALENDAR_HEADINGS_PER_FILE - 1) / CALENDAR_HEADINGS_PER_FILE
        repeat(files) { f ->
            val text = buildString {
                append("#+TITLE: Calendar ${f + 1}\n\n")
                val first = f * CALENDAR_HEADINGS_PER_FILE
                for (i in first until minOf(headings, first + CALENDAR_HEADINGS_PER_FILE)) {
                    val day = today.plusDays(((i * 37L) % (2 * CALENDAR_SPREAD_DAYS + 1)) - CALENDAR_SPREAD_DAYS)
                    val hour = 8 + i % 10
                    val timed = "<${DAY.format(day)} %02d:00-%02d:30>".format(hour, hour + 1)
                    when (i % 10) {
                        0, 1 -> append("* TODO Scheduled ${i + 1}\nSCHEDULED: ${active(day)}\n")
                        2, 3 -> append("* TODO Timed ${i + 1}\nSCHEDULED: $timed\n")
                        4, 5 -> append("* TODO Deadline ${i + 1}\nDEADLINE: ${active(day)}\n")
                        6 -> append("* TODO Weekly ${i + 1}\nSCHEDULED: <${DAY.format(day)} +1w>\n")
                        7 -> append("* Event ${i + 1}\n$timed\n")
                        8 -> append("* Trip ${i + 1}\n${active(day)}--${active(day.plusDays(2))}\n")
                        else -> append("* DONE Finished ${i + 1}\nSCHEDULED: ${active(day)}\n")
                    }
                }
            }
            File(root, "calendar-%03d.org".format(f + 1)).writeText(text)
        }
        markSeeded(root, signature)
    }

    private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd EEE", Locale.ENGLISH)
    private val MINUTE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd EEE HH:mm", Locale.ENGLISH)

    private fun active(day: LocalDate): String = "<${DAY.format(day)}>"

    private fun inactive(at: LocalDateTime): String = "[${MINUTE.format(at)}]"

    /** A closed `CLOCK:` line of [minutes] starting at [start], newline-terminated. */
    private fun closedClock(start: LocalDateTime, minutes: Int): String {
        val cookie = "%d:%02d".format(minutes / 60, minutes % 60)
        return "CLOCK: ${inactive(start)}--${inactive(start.plusMinutes(minutes.toLong()))} =>  $cookie\n"
    }

    /** True when [root] was last seeded with exactly [signature] (see [SEED_MARKER]). */
    private fun isSeeded(root: File, signature: String): Boolean =
        runCatching { File(root, SEED_MARKER).takeIf { it.isFile }?.readText() }.getOrNull() == signature

    private fun markSeeded(root: File, signature: String) {
        runCatching { File(root, SEED_MARKER).writeText(signature) }
    }

    private fun wipe(root: File) {
        root.listFiles()?.forEach { it.deleteRecursively() }
    }
}
