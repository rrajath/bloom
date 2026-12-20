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
 * Invariant: [FileStore.isIgnored] is the single answer to "does the listing hide this
 * file". For every org file in a mixed vault (nested folders, negations, an excluded
 * folder, a whitelist recipe), [FileStore.list] omits it exactly when `isIgnored` is
 * true, on every store the app builds (SAF on both provider shapes, JVM, and the
 * [LineEndingFileStore] wrapper the app puts around them).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class FileStoreIgnoredInvariantTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val context get() = ApplicationProvider.getApplicationContext<Application>()

    private val files = listOf(
        "inbox.org", "todos.org", "notes.bak", "scratch.org",
        "projects/todos.org", "projects/plan.org", "projects/scratch.org",
        "projects/old/plan.org", "archive/projects.org", "archive/resources.org",
        "daily/2026-12-19.org", "work/archive/x.org", "notes/a.org",
    )

    private val ruleSets = listOf(
        "inbox.org\n*.bak\narchive\n!projects.org",
        "/scratch.org\nprojects/**/plan.org\nnotes/",
        "*\n!*/\n!todos.org",
        "*\n!todos.org",
        "daily/*\n!daily/2026-12-19.org\nwork/archive",
        "",
    )

    private fun seed() = files.forEach { tmp.root.resolve(it).apply { parentFile!!.mkdirs() }.writeText("* x\n") }

    private suspend fun assertInvariant(label: String, store: FileStore) {
        val listed = store.list().map { it.name }.toSet()
        for (path in files) {
            assertEquals("$label: $path listed vs isIgnored", path !in listed, store.isIgnored(path))
        }
    }

    @Test
    fun `list omits a file exactly when isIgnored is true, on every store`() = runTest {
        seed()
        for (rules in ruleSets) {
            val label = rules.replace("\n", " | ")
            val ignore = IgnorePatterns(rules)
            assertInvariant("jvm [$label]", JvmFileStore(tmp.root, ignore))
            assertInvariant("jvm+lineEnding [$label]", LineEndingFileStore(JvmFileStore(tmp.root, ignore)))
            for (authority in listOf(FakeDocumentsProvider.AUTHORITY, FakeDocumentsProvider.OPAQUE_AUTHORITY)) {
                FakeDocumentsProvider.install(tmp.root, authority)
                val saf = SafFileStore(context, FakeDocumentsProvider.treeUri(authority), ignore)
                assertInvariant("saf $authority [$label]", saf)
                assertInvariant("saf+lineEnding $authority [$label]", LineEndingFileStore(saf))
            }
        }
    }

    @Test
    fun `the rule sets above actually hide and keep files`() = runTest {
        // Guards the invariant against passing vacuously (everything listed or nothing).
        seed()
        val counts = ruleSets.map { rules -> JvmFileStore(tmp.root, IgnorePatterns(rules)).list().size }
        assertTrue("some rule set hides files: $counts", counts.any { it in 1 until files.size })
        assertEquals(files.size, counts.last())
        assertTrue(File(tmp.root, "archive/projects.org").exists())
    }
}
