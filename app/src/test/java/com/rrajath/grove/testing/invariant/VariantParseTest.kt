package com.rrajath.grove.testing.invariant

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Byte shape must not change meaning: the vault reads every [Variant] of a
 * corpus file (CRLF, BOM, no final newline, mixed endings) as the same
 * outline it reads from the plain file. A variant that loses a heading would
 * also send every write path above to the wrong lines.
 */
class VariantParseTest {

    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `every byte variant parses to the same outline`() = runBlocking {
        val failures = mutableListOf<String>()
        val byFile = WriteSafetyCorpus.files.groupBy { it.source }
        for ((source, variants) in byFile) {
            val reference = outline(variants.first { it.variant == Variant.AS_IS })
            for (file in variants) {
                val got = outline(file)
                // A file without a final newline has one line fewer; the outline must still match.
                if (got != reference) failures += "$source [${file.variant.label}]: read $got, plain file reads $reference"
            }
        }
        assertTrue(
            "${failures.size} variant(s) read differently:\n" + failures.take(20).joinToString("\n") { "  - $it" },
            failures.isEmpty(),
        )
    }

    private suspend fun outline(file: CorpusFile): List<String> {
        val dir = File(tmp.root, "v").apply { deleteRecursively(); mkdirs() }
        val disk = DiskVault(dir)
        disk.put("f.org", file.raw)
        val doc = disk.vault.open("f.org") ?: return listOf("<unreadable>")
        return doc.preambleKeywords.map { (k, v) -> "$k=$v" } +
            doc.headlines.map { h -> "${"*".repeat(h.level)} ${h.keyword.orEmpty()} ${h.title} ${h.tags} ${h.properties}" }
    }
}
