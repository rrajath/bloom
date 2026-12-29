package com.rrajath.grove.sync.remote

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class FolderCopyTest {

    private fun copy(from: MemoryStore, to: MemoryStore, only: Set<String>? = null) = FolderCopy(from, to, only = only)

    private val phone get() = MemoryStore(ignoresCase = true)

    @Test
    fun `an export keeps the folder's file and gives the vault's a free name`() = runTest {
        val vault = MemoryStore(false, "a/inbox.org" to "new", "a/inbox (1).org" to "one", "Makefile" to "new", "Makefile (1)" to "1")
        val folder = MemoryStore(true, "a/inbox.org" to "old", "a/inbox (2).org" to "two", "Makefile" to "old")
        assertEquals(4, copy(vault, folder).copy())
        assertEquals(
            mapOf(
                "a/inbox.org" to "old", "a/inbox (2).org" to "two", "Makefile" to "old",
                "a/inbox (3).org" to "new", "a/inbox (1).org" to "one", "Makefile (2)" to "new", "Makefile (1)" to "1",
            ),
            folder.contents(),
        )
    }

    @Test
    fun `a file spelled in another case is the same name to the folder`() = runTest {
        val vault = MemoryStore(false, "Projects/Acme.org" to "new", "projects/b.org" to "b")
        val folder = MemoryStore(true, "projects/acme.org" to "old")
        copy(vault, folder).copy()
        assertEquals(
            mapOf("projects/acme.org" to "old", "projects/Acme (1).org" to "new", "projects/b.org" to "b"),
            folder.contents(),
        )
    }

    @Test
    fun `both files of a case-only pair arrive under names the folder can tell apart`() = runTest {
        val vault = MemoryStore(false, "Inbox.org" to "A", "inbox.org" to "b")
        val folder = MemoryStore(true, "INBOX.org" to "theirs")
        assertEquals(2, copy(vault, folder).copy())
        assertEquals("theirs", folder.contents()["INBOX.org"])
        assertEquals(setOf("A", "b", "theirs"), folder.contents().values.toSet())
        assertEquals(3, folder.contents().keys.map { it.lowercase() }.toSet().size)
    }

    @Test
    fun `a failure leaves no half file, and the next try makes no second copy`() = runTest {
        val vault = MemoryStore(false, "Inbox.org" to "A", "inbox.org" to "b", "z.org" to "last note")
        val folder = phone
        folder.beforeWrite = { if (it == "z.org") throw IOException("full") }
        val failure = runCatching { copy(vault, folder).copy() }.exceptionOrNull()
        assertEquals("z.org", (failure as FolderCopyException).path)
        assertEquals(2, folder.contents().size)
        val afterFailure = folder.contents()

        folder.beforeWrite = {}
        assertEquals(3, copy(vault, folder).copy())
        assertEquals(afterFailure + ("z.org" to "last note"), folder.contents())
    }

    @Test
    fun `a copy the folder garbles is not taken for done`() = runTest {
        val vault = MemoryStore(false, "a.org" to "text")
        val folder = phone
        folder.beforeRead = { if (it == "a.org") folder.put("a.org", "tex") }
        val failure = runCatching { copy(vault, folder).copy() }.exceptionOrNull()
        assertTrue("$failure", failure is FolderCopyException)
    }

    @Test
    fun `AppleDouble files are not exported`() = runTest {
        val vault = MemoryStore(false, "a.org" to "text", "._a.org" to "junk", "sub/._b.org" to "junk")
        val folder = phone
        assertEquals(1, copy(vault, folder).copy())
        assertEquals(setOf("a.org"), folder.contents().keys)
    }

    @Test
    fun `only the asked files are exported, and files that are gone are left out`() = runTest {
        val vault = MemoryStore(false, "a.org" to "new", "b.org" to "b", "c.org" to "c")
        val folder = MemoryStore(true, "a.org" to "old")
        assertEquals(2, copy(vault, folder, only = setOf("a.org", "b.org", "gone.org")).copy())
        assertEquals(mapOf("a.org" to "old", "a (1).org" to "new", "b.org" to "b"), folder.contents())
    }
}
