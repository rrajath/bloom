// i18n: debug-build test hooks, never translate
package com.rrajath.grove.debug

import android.content.Context
import android.content.Intent
import com.rrajath.grove.BuildConfig
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.vault.TestVaultHook
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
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
     * Boolean extra: upsert [ShareTemplates] (one share template that saves in
     * one tap, one that opens the Capture Editor) for the share-sheet journey.
     */
    const val EXTRA_SEED_SHARE_TEMPLATES = "grove_test_seed_share_templates"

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

    /** Called from `MainActivity.onCreate` before content is set. */
    fun applyFromLaunchIntent(context: Context, intent: Intent?) {
        if (!BuildConfig.TEST_HOOKS || intent == null) return
        if (!intent.getBooleanExtra(EXTRA_DIRECT_VAULT, false)) return

        val root = File(context.getExternalFilesDir(null), VAULT_DIR).apply { mkdirs() }
        val size = intent.getIntExtra(EXTRA_VAULT_SIZE, 0)
        when {
            intent.getBooleanExtra(EXTRA_CLEANUP, false) -> DebugTestAttachments.wipe(root)
            size > 0 -> seedLarge(root, size, intent.getBooleanExtra(EXTRA_CLOCK, false))
            intent.getStringExtra(EXTRA_SEED_SET) == DebugTestAttachments.SET_NAME -> DebugTestAttachments.seedVault(root)
            intent.getBooleanExtra(EXTRA_SEED, false) -> seed(context, root)
        }
        if (intent.getBooleanExtra(EXTRA_SEED_SHARE_TEMPLATES, false)) seedShareTemplates(context)
        TestVaultHook.useDirectory(root)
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
