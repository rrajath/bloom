package com.rrajath.grove.docs

import java.io.File

/** One backticked token in a doc that has the shape of a path or a code symbol. */
data class DocRef(val line: Int, val token: String, val kind: Kind) {
    /** [FILE] is a bare file name such as `Vault.kt`: no directory, so it's looked up by name anywhere. */
    enum class Kind { PATH, FILE, SYMBOL }
}

/**
 * Pulls checkable references out of markdown (design D3 of the tech-docs-system change).
 *
 * Only inline code spans delimited by single backticks are looked at; fenced code blocks
 * (shell commands, org samples) and double-backtick spans are skipped. A span counts as a
 * reference only when it is path-shaped or symbol-shaped, so org syntax, shell commands
 * and values never match. A line carrying [OPT_OUT] is skipped entirely.
 */
object DocRefExtractor {
    const val OPT_OUT = "<!-- docs-ref: ignore -->"

    private val sourceExtensions = setOf("kt", "kts", "xml", "md", "sh", "py", "toml", "yml")

    /**
     * `UpperCamel`, or `UpperCamel.member`, optionally followed by `()`. The type starts with an
     * uppercase letter then a lowercase letter or digit and is at least three characters, so
     * keywords (`TODO`), acronyms (`IO`) and format codes (`Nh`, `EEEMMMd`) never match.
     */
    private val symbolShape = Regex("""^([A-Z][a-z0-9][A-Za-z0-9]+)(?:\.([A-Za-z_][A-Za-z0-9_]*))?(?:\(\))?$""")

    private val fileNameShape = Regex("""^[A-Za-z0-9_][A-Za-z0-9_.-]*\.([a-z]+)$""")

    fun extract(markdown: String): List<DocRef> {
        val out = mutableListOf<DocRef>()
        var inFence = false
        markdown.lines().forEachIndexed { index, line ->
            val trimmed = line.trimStart()
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                inFence = !inFence
                return@forEachIndexed
            }
            if (inFence || OPT_OUT in line) return@forEachIndexed
            for (span in codeSpans(line)) {
                classify(span)?.let { out += DocRef(index + 1, span, it) }
            }
        }
        return out
    }

    /** Contents of single-backtick code spans on [line]; longer backtick runs open spans that are skipped. */
    internal fun codeSpans(line: String): List<String> {
        val spans = mutableListOf<String>()
        var i = 0
        while (i < line.length) {
            if (line[i] != '`') { i++; continue }
            var run = 0
            while (i + run < line.length && line[i + run] == '`') run++
            val start = i + run
            val fence = "`".repeat(run)
            var close = line.indexOf(fence, start)
            // A closing run must be exactly as long as the opening one.
            while (close >= 0 && close + run < line.length && line[close + run] == '`') {
                var end = close
                while (end < line.length && line[end] == '`') end++
                close = line.indexOf(fence, end)
            }
            if (close < 0) break
            if (run == 1) spans += line.substring(start, close).trim()
            i = close + run
        }
        return spans
    }

    internal fun classify(token: String): DocRef.Kind? = when {
        isPathShaped(token) -> DocRef.Kind.PATH
        fileNameShape.matchEntire(token)?.groupValues?.get(1) in sourceExtensions -> DocRef.Kind.FILE
        symbolShape.matches(token) -> DocRef.Kind.SYMBOL
        else -> null
    }

    private fun isPathShaped(token: String): Boolean {
        if ('/' !in token) return false
        if (token.any { it.isWhitespace() || it in "*<>{}$?=:\"'|" }) return false
        if (token.startsWith("/") || token.startsWith("~") || token.startsWith("-")) return false
        if (token.endsWith("/")) return true
        return token.substringAfterLast('/').substringAfterLast('.', "") in sourceExtensions
    }

    /** Splits `Type.member()` into its type and optional member. */
    fun symbolParts(token: String): Pair<String, String?> {
        val m = symbolShape.matchEntire(token) ?: error("not a symbol: $token")
        return m.groupValues[1] to m.groupValues[2].ifEmpty { null }
    }
}

/**
 * Declarations found by scanning Kotlin source text (design D2): reflection misses
 * top-level, extension, private and test-only declarations, and would load the app.
 *
 * Indexed: names after `class`, `object`, `interface`, `fun`, `val`, `var` and
 * `typealias` (the receiver of an extension function is dropped, so `fun Foo.bar()`
 * declares `bar`), plus enum entries, so `Type.ENTRY` resolves.
 */
class DeclarationIndex private constructor(
    private val filesByName: Map<String, Set<String>>,
    private val extensions: Set<String>,
) {

    fun isDeclared(name: String): Boolean = name in filesByName

    /**
     * `Type.member` resolves when `member` is declared in a file that also declares `Type`,
     * or as an extension on `Type` anywhere (`fun Type.member`, `val Type.member`).
     */
    fun resolves(type: String, member: String?): Boolean {
        val typeFiles = filesByName[type]
        if (member == null) return typeFiles != null
        if ("$type.$member" in extensions) return true
        if (typeFiles == null) return false
        val memberFiles = filesByName[member] ?: return false
        return typeFiles.any { it in memberFiles }
    }

    companion object {
        private val keyword = Regex("""\b(?:class|object|interface|fun|val|var|typealias)\s+""")
        private val ident = Regex("""[A-Za-z_][A-Za-z0-9_]*""")
        private val enumEntry = Regex("""^\s*([A-Z][A-Za-z0-9_]*)\s*(?:\(|,|;|\{|$)""")

        fun of(roots: List<File>): DeclarationIndex =
            ofSources(
                roots.flatMap { root ->
                    root.walkTopDown().filter { it.isFile && it.extension == "kt" }.map { it.path to it.readText() }.toList()
                }.toMap(),
            )

        fun ofSources(sources: Map<String, String>): DeclarationIndex {
            val map = HashMap<String, MutableSet<String>>()
            val extensions = HashSet<String>()
            sources.forEach { (path, text) ->
                val decls = declarations(text)
                decls.forEach { (receiver, name) ->
                    map.getOrPut(name) { HashSet() } += path
                    if (receiver != null) extensions += "$receiver.$name"
                }
            }
            return DeclarationIndex(map, extensions)
        }

        internal fun declaredNames(src: String): Set<String> = declarations(src).map { it.second }.toSet()

        /** (receiver type or null, declared name) for every declaration in [src]. */
        private fun declarations(src: String): List<Pair<String?, String>> {
            val out = mutableListOf<Pair<String?, String>>()
            for (m in keyword.findAll(src)) {
                nameAfterKeyword(src, m.range.last + 1)?.let(out::add)
            }
            if ("enum class" in src) {
                src.lineSequence().forEach { line -> enumEntry.find(line)?.let { out += null to it.groupValues[1] } }
            }
            return out
        }

        /** Reads `<T> Receiver<T>.name` or `name` starting at [from]: returns (`Receiver`, `name`). */
        private fun nameAfterKeyword(src: String, from: Int): Pair<String?, String>? {
            var i = from
            if (i < src.length && src[i] == '<') i = skipAngles(src, i)
            while (i < src.length && src[i] == ' ') i++
            val chain = mutableListOf<String>()
            while (i < src.length) {
                val m = ident.matchAt(src, i) ?: break
                chain += m.value
                i = m.range.last + 1
                if (i < src.length && src[i] == '<') i = skipAngles(src, i)
                if (i < src.length && src[i] == '?') i++
                if (i < src.length && src[i] == '.') i++ else break
            }
            if (chain.isEmpty()) return null
            return chain.getOrNull(chain.size - 2) to chain.last()
        }

        private fun skipAngles(src: String, start: Int): Int {
            var depth = 0
            var i = start
            while (i < src.length) {
                when (src[i]) {
                    '<' -> depth++
                    '>' -> if (--depth == 0) return i + 1
                    '\n' -> return i
                }
                i++
            }
            return i
        }
    }
}
