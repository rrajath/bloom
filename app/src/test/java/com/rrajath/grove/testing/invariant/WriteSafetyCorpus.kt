package com.rrajath.grove.testing.invariant

import java.io.File

/**
 * How a corpus file's bytes are dressed before a write runs on it. Every
 * variant is derived from the fixture's own text, so one hand-written fixture
 * covers each line-ending and boundary shape a synced vault really holds.
 */
enum class Variant(val label: String) {
    AS_IS("as-is"),
    CRLF("crlf"),
    NO_FINAL_NEWLINE("no-final-newline"),
    CRLF_NO_FINAL_NEWLINE("crlf-no-final-newline"),
    BOM("bom"),

    /**
     * First line CRLF, the rest LF. [Allowed deviation][WriteSafetyCorpus.baseline]:
     * `LineEndingFileStore` picks a file's ending from its first line and writes
     * the whole file in it, so any write converts every line.
     */
    MIXED_CRLF_FIRST("mixed-crlf-first"),

    /** First line LF, the last terminator CRLF. Normalized to LF on write, as above. */
    MIXED_LF_FIRST("mixed-lf-first"),
    ;

    /** [text] (LF line endings) dressed as this variant. */
    fun apply(text: String): String = when (this) {
        AS_IS -> text
        CRLF -> text.replace("\n", "\r\n")
        NO_FINAL_NEWLINE -> text.removeSuffix("\n")
        CRLF_NO_FINAL_NEWLINE -> text.removeSuffix("\n").replace("\n", "\r\n")
        BOM -> "﻿" + text
        MIXED_CRLF_FIRST -> text.replaceFirst("\n", "\r\n")
        MIXED_LF_FIRST -> text.lastIndexOf('\n').let { i ->
            if (i <= text.indexOf('\n')) text else text.substring(0, i) + "\r\n" + text.substring(i + 1)
        }
    }

    /** Whether this variant changes [text] at all (an empty or one-line file has no mixed form). */
    fun appliesTo(text: String): Boolean = this == AS_IS || apply(text) != text
}

/** One corpus file in one [Variant]: [raw] goes on disk; writes are judged against [baseline]. */
class CorpusFile(val source: String, val variant: Variant, val raw: String) {
    val baseline: String = WriteSafetyCorpus.baseline(raw, variant)
    override fun toString() = "$source [${variant.label}]"
}

/**
 * Every `.org` file the unit tests own, plus hostile fixtures written for the
 * harness, in every [Variant].
 *
 * Sources, read from the module directory (Gradle runs unit tests with the
 * module as the working directory):
 * - `src/test/resources/` (parser goldens, clock goldens, attach owners)
 * - `src/testFixtures/resources/fixtures/` (the shared seed fixtures)
 * - `src/test/resources/write-safety/` (hostile fixtures; part of the first)
 */
object WriteSafetyCorpus {

    private val roots = listOf("src/test/resources", "src/testFixtures/resources/fixtures")

    /** Fixture path relative to its root, to LF text. Expected-output goldens are skipped as duplicates. */
    val sources: Map<String, String> by lazy {
        val found = roots.flatMap { root ->
            val dir = File(root)
            check(dir.isDirectory) { "corpus root $root not found from ${File(".").absolutePath}" }
            dir.walkTopDown()
                .filter { it.isFile && it.name.endsWith(".org") && !it.name.endsWith(".expected.org") }
                .map { it.relativeTo(dir.parentFile ?: dir).invariantSeparatorsPath to it.readText() }
                .toList()
        }
        check(found.size >= 50) { "corpus shrank to ${found.size} files; did a resource folder move?" }
        // Fixtures are stored LF; a stray CRLF one would double up with the CRLF variant.
        found.sortedBy { it.first }.associate { (path, text) -> path to text.replace("\r\n", "\n") }
    }

    val files: List<CorpusFile> by lazy {
        sources.flatMap { (path, text) ->
            Variant.entries.filter { it.appliesTo(text) }.map { CorpusFile(path, it, it.apply(text)) }
        }
    }

    /**
     * What a write may leave outside its range: [raw] itself, except for the
     * mixed-ending variants. Allowed deviation (by design, see
     * `LineEndingFileStore`): a write re-terminates every line in the ending of
     * the file's first line, so a mixed file comes back uniform.
     */
    fun baseline(raw: String, variant: Variant): String = when (variant) {
        Variant.MIXED_CRLF_FIRST -> raw.replace("\r\n", "\n").replace("\n", "\r\n")
        Variant.MIXED_LF_FIRST -> raw.replace("\r\n", "\n")
        else -> raw
    }
}
