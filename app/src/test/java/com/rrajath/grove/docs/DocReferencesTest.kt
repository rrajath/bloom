package com.rrajath.grove.docs

import com.rrajath.grove.testing.support.appModuleDir
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Fails when a technical doc names something that no longer exists, so contributors and
 * agents can trust `docs/` and `CLAUDE.md` without re-deriving them from source.
 *
 * Checked: every backticked path or code symbol (see [DocRefExtractor]) in `docs/**/*.md`
 * and `CLAUDE.md`. `docs/reference/` is generated from the code and isn't scanned.
 *
 * Also checked in `CLAUDE.md`: the "Where things live" table has a row for every top-level
 * package under `app/src/main/java/com/rrajath/grove/` and no row for a missing one, and no
 * `@docs/` import (docs load on demand through trigger lines, never at session start).
 *
 * Fixing a failure: update the doc; or, for a type from a library, add its name to
 * `app/src/test/resources/docs-external-symbols.txt`; or, for an intentional mention of
 * removed code, put `<!-- docs-ref: ignore -->` on the line.
 */
class DocReferencesTest {

    private val repoRoot: File = appModuleDir.canonicalFile.parentFile
    private val mainPkg = File(repoRoot, "app/src/main/java/com/rrajath/grove")
    private val testPkg = File(repoRoot, "app/src/test/java/com/rrajath/grove")

    /** Where a short path like `sync/SyncEngine.kt` or `res/layout/x.xml` is looked up, in order. */
    private val pathRoots = listOf(
        repoRoot,
        File(repoRoot, "app"),
        File(repoRoot, "app/src"),
        File(repoRoot, "app/src/main"),
        mainPkg,
        testPkg,
    )

    /** Gitignored or build-output trees: absent in CI, so references into them can't be checked. */
    private val uncheckedPrefixes = listOf("internal/", "internal-docs/", "openspec/", ".claude/", "graft/", "app/build/", "build/")

    /** Directories never searched for bare file names or declarations. */
    private val skippedDirs = setOf("build", ".gradle", ".git", ".jj", "node_modules", "internal", "internal-docs", "openspec", "graft", ".claude", ".idea", ".kotlin")

    /** Every tracked-tree source root (`app/src`, `macrobenchmark/src`, ...). */
    private val sourceRoots: List<File> by lazy {
        repoRoot.listFiles().orEmpty().map { File(it, "src") }.filter { it.isDirectory }.sortedBy { it.path }
    }

    private val fileNames: Set<String> by lazy {
        repoRoot.walkTopDown().onEnter { it.name !in skippedDirs }.filter { it.isFile }.map { it.name }.toSet()
    }

    private val externalSymbols: Set<String> by lazy {
        File(appModuleDir, "src/test/resources/docs-external-symbols.txt").readLines()
            .map { it.substringBefore('#').trim() }
            .filter { it.isNotEmpty() }
            .toSet()
    }

    private val index: DeclarationIndex by lazy {
        DeclarationIndex.of(sourceRoots)
    }

    private fun scannedDocs(): List<File> {
        val reference = File(repoRoot, "docs/reference")
        val docs = File(repoRoot, "docs").walkTopDown()
            .filter { it.isFile && it.extension == "md" && !it.startsWith(reference) }
            .sortedBy { it.path }
            .toList()
        return docs + File(repoRoot, "CLAUDE.md")
    }

    @Test
    fun `every backticked path and symbol in the docs exists`() {
        val docs = scannedDocs()
        assertTrue("no docs found under $repoRoot", docs.size > 1)
        val failures = docs.flatMap { doc ->
            assertTrue("missing ${doc.relativeTo(repoRoot)}", doc.isFile)
            DocRefExtractor.extract(doc.readText()).mapNotNull { ref ->
                val problem = when (ref.kind) {
                    DocRef.Kind.PATH -> pathProblem(doc, ref.token)
                    DocRef.Kind.FILE -> if (ref.token in fileNames) null else "is not the name of any file in the repo"
                    DocRef.Kind.SYMBOL -> symbolProblem(ref.token)
                }
                problem?.let { "${doc.relativeTo(repoRoot)}:${ref.line}: `${ref.token}` $it" }
            }
        }
        assertTrue(
            "Docs name things that don't exist. Update the doc, add a library type to " +
                "app/src/test/resources/docs-external-symbols.txt, or mark a historical mention with " +
                "${DocRefExtractor.OPT_OUT}:\n" + failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    private fun pathProblem(doc: File, token: String): String? {
        // `../x` and `./x` are relative to the doc's own directory.
        val path = if (token.startsWith("../") || token.startsWith("./")) {
            File(doc.parentFile, token).canonicalFile.relativeTo(repoRoot).invariantSeparatorsPath +
                (if (token.endsWith("/")) "/" else "")
        } else {
            token
        }
        if (uncheckedPrefixes.any { path.startsWith(it) }) return null
        val found = pathRoots.any { root -> exists(root, path) }
        return if (found) null else "is not a file or directory (looked under ${pathRoots.joinToString { it.relativeTo(repoRoot).path.ifEmpty { "." } }})"
    }

    /** `a/.../b` means `b` somewhere under `a`. */
    private fun exists(root: File, path: String): Boolean {
        if ("/.../" !in path) return File(root, path).exists()
        val head = File(root, path.substringBefore("/.../"))
        val tail = path.substringAfter("/.../").trimEnd('/')
        return head.isDirectory && head.walkTopDown().any { it.invariantSeparatorsPath.endsWith("/$tail") }
    }

    private fun symbolProblem(token: String): String? {
        val (type, member) = DocRefExtractor.symbolParts(token)
        if (token in externalSymbols || type in externalSymbols) return null
        return when {
            index.resolves(type, member) -> null
            !index.isDeclared(type) -> "is not declared in any source set (if it's a library type, list it in docs-external-symbols.txt)"
            else -> "has no member `$member` declared alongside `$type`"
        }
    }

    @Test
    fun `package table in CLAUDE md covers every top-level package`() {
        val rows = PackageTable.paths(File(repoRoot, "CLAUDE.md").readText())
        assertTrue("no \"Where things live\" table found in CLAUDE.md", rows.isNotEmpty())
        val packages = mainPkg.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }.map { "${it.name}/" }.sorted()
        val missingRows = packages.filter { pkg -> rows.none { it == pkg || it.startsWith(pkg) } }
        val staleRows = rows.filter { !File(mainPkg, it).isDirectory }
        assertTrue(
            "CLAUDE.md \"Where things live\" table is out of date.\n" +
                (if (missingRows.isEmpty()) "" else "Packages with no row: $missingRows\n") +
                (if (staleRows.isEmpty()) "" else "Rows for paths that don't exist: $staleRows\n"),
            missingRows.isEmpty() && staleRows.isEmpty(),
        )
    }

    @Test
    fun `CLAUDE md never imports a doc`() {
        val imports = File(repoRoot, "CLAUDE.md").readLines().mapIndexedNotNull { i, line ->
            "CLAUDE.md:${i + 1}: ${line.trim()}".takeIf { importOfDoc.containsMatchIn(line) }
        }
        assertTrue(
            "CLAUDE.md must not @-import docs (they'd load into every session). " +
                "Use a trigger line instead (\"Before <condition>, read docs/...\"):\n" + imports.joinToString("\n"),
            imports.isEmpty(),
        )
    }

    private val importOfDoc = Regex("""(^|\s)@\.?/?docs/""")
}

/** First-column paths of the `CLAUDE.md` "Where things live" table (design D4). */
object PackageTable {
    private val header = Regex("""^\|\s*Path\s*\|""")
    private val code = Regex("""`([^`]+)`""")

    fun paths(claudeMd: String): List<String> {
        val lines = claudeMd.lines()
        val start = lines.indexOfFirst { header.containsMatchIn(it) }
        if (start < 0) return emptyList()
        return lines.drop(start + 2)
            .takeWhile { it.trimStart().startsWith("|") }
            .flatMap { row -> code.findAll(row.trim().removePrefix("|").substringBefore("|")).map { it.groupValues[1] } }
    }
}
