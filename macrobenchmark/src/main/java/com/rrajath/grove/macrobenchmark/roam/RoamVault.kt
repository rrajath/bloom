package com.rrajath.grove.macrobenchmark.roam

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.rrajath.grove.macrobenchmark.BenchmarkVault
import com.rrajath.grove.macrobenchmark.BenchmarkVault.awaitNotebooks
import org.junit.Assume.assumeTrue

/**
 * The Roam benchmarks run against a `scripts/gen-roam-perf-vault.py` vault that
 * `scripts/perf-benchmark.sh --roam-scale 2k` generated and pushed into the
 * Performance build's own files folder, next to its manifest:
 *
 * ```
 * /sdcard/Android/data/com.rrajath.grove.perf/files/BloomPerf-2000/
 * /sdcard/Android/data/com.rrajath.grove.perf/files/BloomPerf-2000.manifest.md
 * ```
 *
 * The instrumentation argument `roamVault` names that folder. Without it (any
 * plain benchmark run) every Roam benchmark is skipped, not failed.
 *
 * The probe names and queries below are fixed in the generator, so they mean
 * the same note or word at every scale; only their file names and expected
 * counts come from the manifest.
 */
object RoamVault {

    const val ARG_VAULT = "roamVault"

    /** The app's external files dir, where the hook looks for [ARG_VAULT]. */
    private const val FILES_DIR = "/sdcard/Android/data/${BenchmarkVault.TARGET_PACKAGE}/files"

    private const val MAIN_ACTIVITY = "${BenchmarkVault.TARGET_PACKAGE}/com.rrajath.grove.MainActivity"

    /**
     * Indexing a fresh 10k vault from scratch, which the first launch of a run
     * does (and any launch after another benchmark class used a different vault).
     */
    private const val INDEX_TIMEOUT_MS = 20 * 60_000L

    // Generator constants (gen-roam-perf-vault.py PROBES).
    const val PROBE_LEAF = "Probe Leaf"
    const val PROBE_HUB_SMALL = "Probe Hub Small"
    const val PROBE_HUB_MEDIUM = "Probe Hub Medium"
    const val PROBE_HUB_LARGE = "Probe Hub Large"
    const val PROBE_MENTIONS_ONLY = "Probe Mentions Only"

    /** A word no title contains: the suggestion filter scans the whole index for it. */
    const val NO_MATCH_WORD = "qqqx"

    data class Probe(val title: String, val fileName: String, val linked: Int, val unlinked: Int)

    class Manifest(val vault: String, val probes: Map<String, Probe>, val suggestionWords: List<String>) {
        fun probe(title: String): Probe = checkNotNull(probes[title]) {
            "$title is not in the $vault manifest's Backlinks probes table"
        }
    }

    private val manifest: Manifest by lazy { load() }

    /** The manifest of the vault named by [ARG_VAULT]; skips the test when no vault was given. */
    fun requireVault(): Manifest {
        val name = InstrumentationRegistry.getArguments().getString(ARG_VAULT)
        assumeTrue(
            "No Roam vault: run scripts/perf-benchmark.sh --roam-scale <500|2k|5k|10k>",
            !name.isNullOrBlank(),
        )
        return manifest
    }

    private fun load(): Manifest {
        val name = InstrumentationRegistry.getArguments().getString(ARG_VAULT).orEmpty()
        require(name.isNotBlank() && '/' !in name) { "$ARG_VAULT must be a folder name, got \"$name\"" }
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val text = device.executeShellCommand("cat $FILES_DIR/$name.manifest.md")
        check(text.startsWith("# ")) {
            "Can't read $FILES_DIR/$name.manifest.md; push the vault with scripts/perf-benchmark.sh --roam-scale"
        }
        return parseManifest(name, text)
    }

    /** Reads the manifest's markdown tables (see `write_vault` in the generator). */
    private fun parseManifest(vault: String, text: String): Manifest {
        val probes = LinkedHashMap<String, Probe>()
        val words = ArrayList<String>()
        var section = ""
        val probeRow = Regex("""^\| (Probe [^|]+?) \| `([^`]+)` \| (\d+) \| (\d+) \|$""")
        val wordRow = Regex("""^\| `([a-z]+)` \| \d+ \|$""")
        for (line in text.lineSequence()) {
            if (line.startsWith("## ")) section = line.removePrefix("## ").trim()
            when (section) {
                "Backlinks probes" -> probeRow.find(line)?.destructured?.let { (title, file, linked, unlinked) ->
                    probes[title] = Probe(title, file, linked.toInt(), unlinked.toInt())
                }
                "Suggestion strip probes" -> wordRow.find(line)?.let { words += it.groupValues[1] }
            }
        }
        check(probes.isNotEmpty()) { "No Backlinks probes in the $vault manifest" }
        check(words.isNotEmpty()) { "No suggestion strip probes in the $vault manifest" }
        return Manifest(vault, probes, words)
    }

    /**
     * A fresh process on the Notebooks screen of the Roam vault, with the Roam
     * settings on. The first launch of a run waits for the full index.
     */
    fun MacrobenchmarkScope.launchRoamVault(manifest: Manifest) {
        killProcess()
        pressHome()
        startActivityAndWait {
            it.putExtra(BenchmarkVault.EXTRA_DIRECT_VAULT, true)
            it.putExtra(BenchmarkVault.EXTRA_VAULT_DIR, manifest.vault)
            it.putExtra(BenchmarkVault.EXTRA_ROAM, true)
        }
        device.awaitNotebooks(INDEX_TIMEOUT_MS)
    }

    /**
     * Opens a `bloom://` deep link in the running app, as a widget tap would.
     * UiAutomation runs this without a shell, so [uri] must not contain spaces.
     */
    fun MacrobenchmarkScope.openDeepLink(uri: String) {
        require(' ' !in uri) { "deep link must not contain spaces: $uri" }
        device.executeShellCommand("am start -W -a android.intent.action.VIEW -d $uri -n $MAIN_ACTIVITY")
    }

    /** A probe note's Outline (test builds register this deep link), where its Backlinks bar shows. */
    fun outlineLink(probe: Probe) = "bloom://outline/${probe.fileName}"

    /**
     * [probe]'s first heading, opened straight in Edit mode (the heading editor shows the
     * suggestion strip; the intro editor doesn't). `%40` is the `@` of a note ref.
     */
    fun editFirstHeadingLink(manifest: Manifest, probe: Probe): String {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val text = device.executeShellCommand("cat $FILES_DIR/${manifest.vault}/${probe.fileName}")
        val line = text.lines().indexOfFirst { it.startsWith("* ") }
        check(line >= 0) { "${probe.title} has no heading to edit" }
        return "bloom://note/${probe.fileName}%40$line?mode=edit&isNew=false"
    }

    fun searchLink(query: String) = "bloom://search?q=$query"
}
