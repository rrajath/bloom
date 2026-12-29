package com.rrajath.grove.testing.invariant

import com.rrajath.grove.testing.support.appModuleDir
import com.rrajath.grove.vault.Vault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import java.io.File
import java.util.jar.JarFile

/**
 * Guard: every place that opens the Dates screen has a test that drives it from
 * tap to file with all three kinds of date. Scans the compiled main classes for
 * calls to [DATES_ENTRY_POINTS] and compares them with [PlanningDatesHosts], so a
 * new host (or a second call in a known one) fails until its test exists.
 */
class PlanningDatesHostsGuardTest {

    @Test
    fun `every host of the Dates screen is listed`() {
        val listed = PlanningDatesHosts.entries.associate { it.file to it.calls }
        assertEquals(
            "Places that open the Dates screen changed. For each new one, add a test that opens it through " +
                "its UI, calls pickAllThreeDates() and asserts on the saved file, then list it in PlanningDatesHosts.",
            listed.toSortedMap().toString(),
            scan().toSortedMap().toString(),
        )
    }

    @Test
    fun `every listed test picks all three dates and checks the file`() {
        val sources = File(appModuleDir, "src/test/java").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .associateBy { it.nameWithoutExtension }
        val problems = buildList {
            for (host in PlanningDatesHosts.entries) {
                if (host.tests.distinct().size < host.calls) add("${host.file}: ${host.calls} call(s) but only ${host.tests.size} test(s)")
                for (test in host.tests) {
                    val (cls, method) = test.split('.')
                    val body = sources[cls]?.readText()
                        ?.substringAfter("@Test\n    fun $method()", "")?.substringBefore("\n    }\n").orEmpty()
                    when {
                        body.isEmpty() -> add("${host.file}: no test $test")
                        "pickAllThreeDates()" !in body -> add("$test doesn't call pickAllThreeDates()")
                        "assertSaved(" !in body && "assertAllThreeDatesSaved(" !in body -> add("$test doesn't check the saved file")
                    }
                }
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    /** Calls to [DATES_ENTRY_POINTS] per source file, relative to `com/rrajath/grove/`. */
    private fun scan(): Map<String, Int> {
        val out = mutableMapOf<String, Int>()
        for (bytes in appClasses()) {
            var name = ""
            var source = ""
            ClassReader(bytes).accept(
                object : ClassVisitor(Opcodes.ASM9) {
                    override fun visit(v: Int, a: Int, n: String, s: String?, sup: String?, ifs: Array<out String>?) {
                        name = n
                    }

                    override fun visitSource(s: String?, debug: String?) {
                        source = s.orEmpty()
                    }

                    override fun visitMethod(a: Int, m: String, d: String, s: String?, e: Array<out String>?) =
                        object : MethodVisitor(Opcodes.ASM9) {
                            override fun visitMethodInsn(op: Int, owner: String, n: String, desc: String, itf: Boolean) {
                                // Compose's restart lambda calls the function from its own file; that isn't a host.
                                if ((owner to n) in DATES_ENTRY_POINTS && name.substringBefore('$') != owner) {
                                    val file = name.substringBeforeLast('/').removePrefix(ROOT_PKG) + "/" + source
                                    out.merge(file, 1, Int::plus)
                                }
                            }
                        }
                },
                ClassReader.SKIP_FRAMES,
            )
        }
        return out
    }

    private fun appClasses(): List<ByteArray> {
        val root = File(Vault::class.java.protectionDomain!!.codeSource.location.toURI())
        val classes = if (root.isDirectory) {
            root.walkTopDown().filter { it.isFile && it.extension == "class" }.map { it.readBytes() }.toList()
        } else {
            JarFile(root).use { jar ->
                jar.entries().toList().filter { it.name.startsWith(ROOT_PKG) && it.name.endsWith(".class") }
                    .map { e -> jar.getInputStream(e).use { it.readBytes() } }
            }
        }
        return classes.also { check(it.isNotEmpty()) { "no app classes found under $root" } }
    }

    private companion object {
        const val ROOT_PKG = "com/rrajath/grove/"
        val DATES_ENTRY_POINTS = setOf(
            "${ROOT_PKG}ui/components/PlanningDatesScreenKt" to "PlanningDatesScreen",
            "${ROOT_PKG}ui/editor/MetadataSheetKt" to "MetadataSheet",
        )
    }
}
