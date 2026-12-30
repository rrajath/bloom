package com.rrajath.grove.testing.invariant

import com.rrajath.grove.testing.support.appModuleDir
import com.rrajath.grove.vault.Vault
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.Label
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import java.io.File
import java.util.jar.JarFile

/**
 * Guard: every production file that writes the vault is listed in
 * [WritePathRegistry], and each entry names the tests that cover it.
 *
 * Scans the compiled main classes (not the source text, so `v.save(...)` and
 * default-argument calls are found by type) for calls to the vault's write API:
 * [VAULT_WRITES] on `Vault` and [STORE_WRITES] on `FileStore` or any of its
 * implementations, [WORKING_COPY_WRITES] on a remote vault's `WorkingCopy`, and
 * [FOLDER_COPY_WRITES] on `FolderCopy`. `Vault` itself and the `FileStore` implementations are the
 * write API, not callers, so they are not counted.
 *
 * The per-file call count must match the registry exactly. A new writing file,
 * or a new write call in a listed file, fails until the entry is updated, which
 * is the point: whoever adds a write has to decide which harness path
 * ([WritePaths]) or test covers it, or say why none is needed.
 */
class WritePathRegistryTest {

    @Test
    fun `every vault write call site is registered`() {
        val actual = scan()
        val registered = WritePathRegistry.entries.associateBy { it.file }

        val problems = buildList {
            for ((file, calls) in actual.toSortedMap()) {
                val entry = registered[file]
                when {
                    entry == null -> add(
                        "NEW  $file writes the vault (${calls.size} call(s)) but is not in WritePathRegistry:\n" +
                            calls.joinToString("\n") { "       $it" } +
                            "\n     Add: WriteSite(\"$file\", calls = ${calls.size}, harness = listOf(...), tests = listOf(...))",
                    )
                    entry.calls != calls.size -> add(
                        "COUNT $file: registry says ${entry.calls} write call(s), found ${calls.size}:\n" +
                            calls.joinToString("\n") { "       $it" } +
                            "\n     Check the new or removed write is covered, then set calls = ${calls.size}.",
                    )
                }
            }
            for (file in registered.keys - actual.keys) {
                add("GONE $file no longer writes the vault; remove its WritePathRegistry entry.")
            }
        }
        if (problems.isNotEmpty()) {
            fail(
                "Vault write sites changed. Each writing file needs a WritePathRegistry entry that names " +
                    "the WritePaths harness entries and/or test classes covering it (or an `exempt` reason). " +
                    "New writes must take Vault.withWriteLock and re-read the file under it " +
                    "(see internal/testing-overhaul/write-paths.md).\n\n" + problems.joinToString("\n\n"),
            )
        }
    }

    @Test
    fun `every writer recounts statistics cookies or says why not`() {
        val actual = scanRecounts()
        val problems = buildList {
            for (e in WritePathRegistry.entries) {
                val found = actual[e.file] ?: 0
                if (found != e.recounts) add("${e.file}: registry says ${e.recounts} cookie recount(s), found $found")
                if ((e.recounts == 0) == e.noRecount.isNullOrBlank()) {
                    add("${e.file}: needs exactly one of `recounts` or a `noRecount` reason")
                }
            }
            (actual.keys - WritePathRegistry.entries.map { it.file }.toSet())
                .forEach { add("$it recounts cookies but is not in WritePathRegistry") }
        }
        assertTrue(
            "A write made for a user action recounts statistics cookies (CookieRecount.recount) before saving; " +
                "sync and undo must not.\n" + problems.joinToString("\n"),
            problems.isEmpty(),
        )
    }

    /** Calls to the recount by source file; its own overloads and helper don't count. */
    private fun scanRecounts(): Map<String, Int> {
        val out = HashMap<String, Int>()
        for (c in loadClasses()) {
            if (c.name.substringBefore('$') == RECOUNT) continue
            val source = c.sourceFile ?: continue
            val calls = c.calls.count {
                (it.owner == RECOUNT && it.name == "recount") ||
                    (it.owner == CAPTURE_INSERTER && it.name == "recounted")
            }
            // CaptureInserter.recounted is how writers holding an Insertion recount; it writes nothing.
            if (calls == 0 || c.name.substringBefore('$') == CAPTURE_INSERTER) continue
            val file = "${c.name.substringBeforeLast('/', "").removePrefix(ROOT_PKG)}/$source"
            out.merge(file, calls, Int::plus)
        }
        return out
    }

    @Test
    fun `every registry entry names real coverage`() {
        val harnessNames = WritePaths.all.map { it.name }.toSet()
        val testClasses = File(appModuleDir, "src/test/java").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .map { it.nameWithoutExtension }
            .toSet()
        val duplicates = WritePathRegistry.entries.groupBy { it.file }.filterValues { it.size > 1 }.keys

        val problems = buildList {
            duplicates.forEach { add("$it is listed more than once") }
            for (e in WritePathRegistry.entries) {
                if (e.harness.isEmpty() && e.tests.isEmpty() && e.exempt.isNullOrBlank()) {
                    add("${e.file}: names no harness path, no test class, and no `exempt` reason")
                }
                (e.harness - harnessNames).forEach { add("${e.file}: no WritePaths entry named \"$it\"") }
                (e.tests - testClasses).forEach { add("${e.file}: no test file $it.kt under src/test/java") }
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test
    fun `scanner finds the known write sites`() {
        // Proves the bytecode scan itself works: if the class layout or the
        // write API changes so the scan sees nothing, the registry test would
        // pass vacuously. These files are known writers.
        val found = scan().keys
        for (file in listOf("ui/capture/CaptureViewModel.kt", "attach/AttachmentCopyManager.kt", "sync/SyncManager.kt")) {
            assertTrue("scanner no longer sees the writes in $file (found: $found)", file in found)
        }
    }

    /** Write call sites by source file (relative to `com/rrajath/grove/`), each as "function:line -> Owner.method". */
    private fun scan(): Map<String, List<String>> {
        val classes = loadClasses()
        val byName = classes.associateBy { it.name }

        fun isStore(name: String?): Boolean {
            var n = name
            val seen = mutableSetOf<String>()
            val queue = ArrayDeque<String>()
            if (n != null) queue += n
            while (queue.isNotEmpty()) {
                n = queue.removeFirst()
                if (!seen.add(n)) continue
                if (n == FILE_STORE) return true
                val c = byName[n] ?: continue
                c.superName?.let { queue += it }
                queue += c.interfaces
            }
            return false
        }

        val writeApi = classes.filter { it.name == VAULT || isStore(it.name) }.map { it.name }.toSet()
        val out = sortedMapOf<String, MutableList<String>>()
        for (c in classes) {
            if (c.name.substringBefore('$') in writeApi) continue
            val source = c.sourceFile ?: continue
            for (call in c.calls) {
                val method = call.name.removeSuffix("\$default")
                val isWrite = (call.owner == VAULT && method in VAULT_WRITES) ||
                    (method in STORE_WRITES && isStore(call.owner)) ||
                    (call.owner == WORKING_COPY && method in WORKING_COPY_WRITES) ||
                    (call.owner == FOLDER_COPY && method in FOLDER_COPY_WRITES && c.name.substringBefore('$') != FOLDER_COPY)
                if (!isWrite) continue
                val file = c.name.substringBeforeLast('/').removePrefix(ROOT_PKG).let { if (it.isEmpty()) source else "$it/$source" }
                out.getOrPut(file) { mutableListOf() } +=
                    "${enclosing(c.name, call.inMethod)}:${call.line} -> ${call.owner.substringAfterLast('/')}.$method"
            }
        }
        return out
    }

    /**
     * The source function a call sits in. A coroutine or lambda body compiles to
     * `Outer$fn$1.invokeSuspend` or `fn$lambda$0`; report `fn` instead.
     */
    private fun enclosing(className: String, method: String): String {
        if (method.contains("\$lambda")) return method.substringBefore('$')
        if (method != "invokeSuspend" && method != "invoke") return method
        val fn = className.substringAfterLast('/').split('$').drop(1).firstOrNull { it.isNotEmpty() && !it[0].isDigit() }
        return fn ?: method
    }

    private class Call(val owner: String, val name: String, val inMethod: String, val line: Int)

    private class ClassInfo(
        val name: String,
        val superName: String?,
        val interfaces: List<String>,
        val sourceFile: String?,
        val calls: List<Call>,
    )

    private fun loadClasses(): List<ClassInfo> {
        val root = File(Vault::class.java.protectionDomain!!.codeSource.location.toURI())
        val bytes: Sequence<ByteArray> = if (root.isDirectory) {
            root.walkTopDown().filter { it.isFile && it.extension == "class" }.map { it.readBytes() }
        } else {
            JarFile(root).use { jar ->
                jar.entries().toList().filter { it.name.endsWith(".class") }
                    .map { e -> jar.getInputStream(e).use { it.readBytes() } }
            }.asSequence()
        }
        return bytes.map(::read).filter { it.name.startsWith(ROOT_PKG) }.toList()
            .also { check(it.isNotEmpty()) { "no app classes found under $root" } }
    }

    private fun read(bytes: ByteArray): ClassInfo {
        var name = ""
        var superName: String? = null
        var interfaces = emptyList<String>()
        var source: String? = null
        val calls = mutableListOf<Call>()
        ClassReader(bytes).accept(
            object : ClassVisitor(Opcodes.ASM9) {
                override fun visit(v: Int, a: Int, n: String, s: String?, sup: String?, ifs: Array<out String>?) {
                    name = n
                    superName = sup
                    interfaces = ifs?.toList().orEmpty()
                }

                override fun visitSource(s: String?, debug: String?) {
                    source = s
                }

                override fun visitMethod(a: Int, m: String, d: String, s: String?, e: Array<out String>?): MethodVisitor {
                    return object : MethodVisitor(Opcodes.ASM9) {
                        var line = 0

                        override fun visitLineNumber(l: Int, start: Label?) {
                            line = l
                        }

                        override fun visitMethodInsn(op: Int, owner: String, n: String, desc: String, itf: Boolean) {
                            calls += Call(owner, n, m, line)
                        }
                    }
                }
            },
            ClassReader.SKIP_FRAMES,
        )
        return ClassInfo(name, superName, interfaces, source, calls)
    }

    private companion object {
        const val ROOT_PKG = "com/rrajath/grove/"
        const val VAULT = "com/rrajath/grove/vault/Vault"
        const val RECOUNT = "com/rrajath/grove/org/CookieRecount"
        const val CAPTURE_INSERTER = "com/rrajath/grove/capture/CaptureInserter"
        const val FILE_STORE = "com/rrajath/grove/vault/FileStore"
        const val WORKING_COPY = "com/rrajath/grove/sync/remote/WorkingCopy"
        const val FOLDER_COPY = "com/rrajath/grove/sync/remote/FolderCopy"

        /** `FolderCopy` methods that write a whole vault into another folder, through streams. */
        val FOLDER_COPY_WRITES = setOf("copy", "catchUp")

        /** `Vault` methods that create, change, move or delete vault files. */
        val VAULT_WRITES = setOf(
            "save", "createNotebook", "createFile", "renameNotebook", "moveNotebook",
            "deleteNotebook", "renameFolder", "deleteFolder",
        )

        /**
         * `FileStore` methods that change `.org` files. The `*Raw`, binary and
         * stream methods serve attachments, which aren't vault notes; `deleteDir`
         * and `moveDir` are listed because a folder holds notes.
         */
        val STORE_WRITES = setOf("write", "create", "rename", "delete", "deleteDir", "moveDir")

        /** `WorkingCopy` methods sync changes notes with. */
        val WORKING_COPY_WRITES = setOf("install", "delete")
    }
}
