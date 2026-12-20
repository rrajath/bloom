package com.rrajath.grove.vault

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The vault walks ([JvmFileStore.list], [SafFileStore.list] and [SafFileStore.listDir]) check
 * each entry's rules once, trusting that the walk already admitted its parent folders
 * ([IgnorePatterns.isIgnoredUnderAdmittedParent]). These tests pin that shortcut to git's
 * answers and pin the cost to one rule pass per entry.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class IgnoreWalkTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val context get() = ApplicationProvider.getApplicationContext<Application>()

    private data class Row(val case: String, val rules: String, val path: String, val isDir: Boolean, val expected: Boolean)

    private fun fixtureRows(): List<Row> {
        val text = javaClass.classLoader!!.getResourceAsStream("ignore-fixtures.tsv")!!
            .bufferedReader(Charsets.UTF_8).readText()
        return text.lines()
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .drop(1)
            .map { line ->
                val c = line.split('\t')
                Row(c[0], unescape(c[1]), unescape(c[2]), c[3].toBooleanStrict(), c[4].toBooleanStrict())
            }
    }

    private fun stores(root: File, ignore: IgnorePatterns): List<Pair<String, FileStore>> =
        listOf("jvm" to JvmFileStore(root, ignore)) +
            listOf(FakeDocumentsProvider.AUTHORITY, FakeDocumentsProvider.OPAQUE_AUTHORITY).map { authority ->
                FakeDocumentsProvider.install(root, authority)
                "saf $authority" to SafFileStore(context, FakeDocumentsProvider.treeUri(authority), ignore)
            }

    @Test
    fun `every golden case, built as a tree, lists exactly the files git keeps`() = runTest {
        var checkedFiles = 0
        for ((case, rows) in fixtureRows().groupBy { it.case }) {
            val root = tmp.newFolder()
            val dirPaths = rows.filter { it.isDir }.map { it.path.trim('/') }.toSet()
            // A path the case uses both as a file and as a folder can't exist as both on disk.
            val files = rows.filter { row ->
                val p = row.path.trim('/')
                !row.isDir && p !in dirPaths && rows.none { it.path.trim('/').startsWith("$p/") }
            }
            dirPaths.forEach { File(root, it).mkdirs() }
            files.forEach { File(root, it.path).apply { parentFile!!.mkdirs() }.writeText("* x\n") }
            val kept = files.filter { !it.expected }.map { it.path }.toSet()
            for ((label, store) in stores(root, IgnorePatterns(rows.first().rules))) {
                assertEquals("$label [$case]", kept, store.list().map { it.name }.toSet())
            }
            checkedFiles += files.size
        }
        assertTrue("corpus should yield files to list: $checkedFiles", checkedFiles >= 50)
    }

    @Test
    fun `a full walk runs the rules once per listed entry, not once per parent folder`() = runTest {
        // 4 nested folders and 5 files at depth 5: 9 entries. Checking every parent per entry
        // (as isIgnored does) would cost 1+2+3+4 for the folders and 5*5 for the files = 35.
        val files = (1..5).map { "a/b/c/d/f$it.org" }
        files.forEach { File(tmp.root, it).apply { parentFile!!.mkdirs() }.writeText("* x\n") }
        for ((label, store) in stores(tmp.root, IgnorePatterns(""))) assertEquals(label, 5, store.list().size)

        for (authority in listOf("jvm", FakeDocumentsProvider.AUTHORITY, FakeDocumentsProvider.OPAQUE_AUTHORITY)) {
            val ignore = IgnorePatterns("*.bak\nzzz/\n!keep.org")
            val store = stores(tmp.root, ignore).single { it.first.endsWith(authority) }.second
            val before = ignore.decideCalls
            assertEquals(files, store.list().map { it.name })
            assertEquals("$authority: rule passes for 9 entries", 9, ignore.decideCalls - before)
        }
    }

    @Test
    fun `listDir checks its folder once, then each child once`() = runTest {
        (1..5).forEach { File(tmp.root, "a/b/c/d/f$it.org").apply { parentFile!!.mkdirs() }.writeText("* x\n") }
        for (authority in listOf(FakeDocumentsProvider.AUTHORITY, FakeDocumentsProvider.OPAQUE_AUTHORITY)) {
            FakeDocumentsProvider.install(tmp.root, authority)
            val ignore = IgnorePatterns("*.bak")
            val store = SafFileStore(context, FakeDocumentsProvider.treeUri(authority), ignore)
            store.list() // warm the folder ids so listDir is one children query
            val before = ignore.decideCalls
            assertEquals(5, store.listDir("a/b/c/d").size)
            // isIgnored("a/b/c/d") = 4 passes, then 5 leaf passes; per-child ancestor walks would be 25.
            assertEquals(authority, 9, ignore.decideCalls - before)
        }
    }

    @Test
    fun `listDir of an ignored folder still lists nothing`() = runTest {
        File(tmp.root, "archive/old/x.org").apply { parentFile!!.mkdirs() }.writeText("* x\n")
        File(tmp.root, "archive/y.org").writeText("* y\n")
        for (authority in listOf(FakeDocumentsProvider.AUTHORITY, FakeDocumentsProvider.OPAQUE_AUTHORITY)) {
            FakeDocumentsProvider.install(tmp.root, authority)
            val store = SafFileStore(context, FakeDocumentsProvider.treeUri(authority), IgnorePatterns("archive/"))
            assertEquals(authority, emptyList<FileEntry>(), store.listDir("archive"))
            assertEquals(authority, emptyList<FileEntry>(), store.listDir("archive/old"))
        }
    }

    private fun unescape(s: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c != '\\') {
                sb.append(c)
                i++
                continue
            }
            when (s[i + 1]) {
                'n' -> sb.append('\n')
                'r' -> sb.append('\r')
                't' -> sb.append('\t')
                '\\' -> sb.append('\\')
                'u' -> {
                    sb.append(s.substring(i + 2, i + 6).toInt(16).toChar())
                    i += 4
                }
                else -> error("bad escape in fixture: $s")
            }
            i += 2
        }
        return sb.toString()
    }
}
