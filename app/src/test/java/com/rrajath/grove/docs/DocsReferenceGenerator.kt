package com.rrajath.grove.docs

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.testing.invariant.WritePathRegistry
import com.rrajath.grove.testing.support.appModuleDir
import com.rrajath.grove.ui.nav.Routes
import com.rrajath.grove.ui.screens.settings.SettingSpecs
import com.rrajath.grove.ui.screens.settings.descriptionString
import com.rrajath.grove.ui.screens.settings.labelString
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.lang.reflect.Modifier

/**
 * Writes `docs/reference/` (routes, settings, vault write paths) from the code.
 *
 * Opt-in: skipped unless `UPDATE_DOCS_REFERENCE=1`, so a stale reference file never fails
 * a normal run or CI. `/update-tech-docs` runs it on every sync. Robolectric only because
 * setting labels are string resources. Output is sorted, LF-only and has no timestamps,
 * so two runs on the same code are byte-identical.
 *
 *   UPDATE_DOCS_REFERENCE=1 ./gradlew testDebugUnitTest --tests "*DocsReferenceGenerator" --rerun
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "en-rUS")
class DocsReferenceGenerator {

    private val outDir = File(appModuleDir.canonicalFile.parentFile, "docs/reference")

    @Test
    fun `regenerate docs reference`() {
        assumeTrue("set $UPDATE_ENV=1 to regenerate docs/reference/", System.getenv(UPDATE_ENV) == "1")
        outDir.mkdirs()
        write("routes.md", routes())
        write("settings.md", settings())
        write("write-paths.md", writePaths())
    }

    private fun routes(): String {
        val consts = Routes::class.java.declaredFields
            .filter { Modifier.isStatic(it.modifiers) && Modifier.isFinal(it.modifiers) && it.type == String::class.java }
            .map { it.name to (it.get(null) as String) }
            .sortedBy { it.first }
        return buildString {
            append("# Routes\n\n")
            append("Every route pattern in `ui/nav/Routes.kt`, by name. Build routes with the `Routes` helpers, not by hand.\n\n")
            append("| Name | Pattern |\n|---|---|\n")
            consts.forEach { (name, pattern) -> append("| `$name` | `${cell(pattern)}` |\n") }
        }
    }

    private fun settings(): String {
        val res = ApplicationProvider.getApplicationContext<Context>().resources
        return buildString {
            append("# Settings\n\n")
            append("Every searchable setting (`SettingSpecs.all`), grouped by settings page, sorted by id.\n")
            SettingSpecs.all.groupBy { it.page }.toSortedMap(compareBy { it.ordinal }).forEach { (page, specs) ->
                append("\n## ${res.getString(page.title)}\n\n")
                append("| Id | Label | Kind | Description |\n|---|---|---|---|\n")
                specs.sortedBy { it.id }.forEach { spec ->
                    val kind = spec.kind.name.lowercase() +
                        (if (spec.inline) ", inline" else "") +
                        (if (spec.minSdk > 0) ", API ${spec.minSdk}+" else "")
                    append("| `${spec.id}` | ${cell(spec.labelString(res))} | $kind | ${cell(spec.descriptionString(res).orEmpty())} |\n")
                }
            }
        }
    }

    private fun writePaths(): String = buildString {
        append("# Vault write paths\n\n")
        append("Every production file that writes the vault (`WritePathRegistry.entries`), sorted by file.\n\n")
        append("| File | Write calls | Harness entries | Tests | Exempt because |\n|---|---|---|---|---|\n")
        WritePathRegistry.entries.sortedBy { it.file }.forEach { site ->
            append(
                "| `${site.file}` | ${site.calls} | ${cell(site.harness.joinToString("; "))} | " +
                    "${cell(site.tests.joinToString(", "))} | ${cell(site.exempt.orEmpty())} |\n",
            )
        }
    }

    private fun write(name: String, body: String) {
        File(outDir, name).writeText("$HEADER\n\n$body")
    }

    /** Keeps a value on one table row: no pipes or newlines. */
    private fun cell(text: String) = text.replace("\\", "\\\\").replace("|", "\\|").replace(Regex("""\s*\n\s*"""), " ").trim()

    companion object {
        const val UPDATE_ENV = "UPDATE_DOCS_REFERENCE"
        const val HEADER =
            "<!-- GENERATED. Do not edit. Regenerate with /update-tech-docs, or: " +
                "UPDATE_DOCS_REFERENCE=1 ./gradlew testDebugUnitTest --tests \"*DocsReferenceGenerator\" --rerun -->"
    }
}
