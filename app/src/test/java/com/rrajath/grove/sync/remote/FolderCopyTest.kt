package com.rrajath.grove.sync.remote

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class FolderCopyTest {

    private fun copy(from: MemoryStore, to: MemoryStore, only: Set<String>? = null) = FolderCopy(from, to, only = only)

    private val phone get() = MemoryStore(ignoresCase = true)

    @Test
    fun `an older file is listed, nothing is written before the choice, and overwriting takes the vault's`() = runTest {
        val vault = MemoryStore(false, "inbox.org" to "new", "same.org" to "same", "data/3F/a.jpg" to "jpg")
        val folder = MemoryStore(true, "inbox.org" to "old", "same.org" to "same", "other.txt" to "mine")
        val before = folder.contents()
        val copy = copy(vault, folder)

        assertEquals(CopyQuestions(differing = listOf("inbox.org")), copy.questions())
        assertEquals(before, folder.contents())

        copy.copy(OnDifferent.OVERWRITE)
        assertEquals(vault.contents() + ("other.txt" to "mine"), folder.contents())
    }

    @Test
    fun `keeping both renames the folder's file, past names either side needs`() = runTest {
        val vault = MemoryStore(false, "a/inbox.org" to "new", "a/inbox (1).org" to "one", "Makefile" to "new", "Makefile (1)" to "1")
        val folder = MemoryStore(true, "a/inbox.org" to "old", "a/inbox (2).org" to "two", "Makefile" to "old")
        copy(vault, folder).copy(OnDifferent.KEEP_BOTH)
        assertEquals(
            vault.contents() + mapOf("a/inbox (3).org" to "old", "a/inbox (2).org" to "two", "Makefile (2)" to "old"),
            folder.contents(),
        )
    }

    @Test
    fun `a file spelled in another case is the same name to the folder`() = runTest {
        val vault = MemoryStore(false, "Projects/Acme.org" to "new", "projects/b.org" to "b")
        val folder = MemoryStore(true, "projects/acme.org" to "old")
        val copy = copy(vault, folder)
        assertEquals(listOf("Projects/Acme.org"), copy.questions().differing)

        copy.copy(OnDifferent.KEEP_BOTH)
        assertEquals(
            mapOf("projects/Acme.org" to "new", "projects/acme (1).org" to "old", "projects/b.org" to "b"),
            folder.contents(),
        )
    }

    @Test
    fun `of a case-only pair the chosen file keeps its name and both arrive`() = runTest {
        for (keeps in listOf("Inbox.org", "inbox.org")) {
            val vault = MemoryStore(false, "Inbox.org" to "Inbox.org", "inbox.org" to "inbox.org")
            val folder = phone
            val copy = copy(vault, folder)
            assertEquals(CopyQuestions(casePairs = listOf(listOf("Inbox.org", "inbox.org"))), copy.questions())
            assertEquals(emptyMap<String, String>(), folder.contents())

            copy.copy(OnDifferent.OVERWRITE, keepsName = setOf(keeps))

            assertEquals(keeps, folder.contents()[keeps])
            assertEquals(setOf("Inbox.org", "inbox.org"), folder.contents().values.toSet())
            assertEquals(2, folder.contents().keys.map { it.lowercase() }.toSet().size)
        }
    }

    @Test
    fun `a case-only pair never overwrites the folder's own file, even if others may be`() = runTest {
        val vault = MemoryStore(false, "Inbox.org" to "A", "inbox.org" to "b")
        val folder = MemoryStore(true, "INBOX.org" to "theirs")
        copy(vault, folder).copy(OnDifferent.OVERWRITE, keepsName = setOf("inbox.org"))
        assertEquals("b", folder.contents()["inbox.org"])
        assertEquals(setOf("A", "b", "theirs"), folder.contents().values.toSet())
    }

    @Test
    fun `a failure leaves no half file, and the next try asks nothing and makes no second copy`() = runTest {
        val vault = MemoryStore(false, "Inbox.org" to "A", "inbox.org" to "b", "z.org" to "last note")
        val folder = phone
        folder.beforeWrite = { if (it == "z.org") throw IOException("full") }
        val failure = assertThrows(FolderCopyException::class.java) {
            kotlinx.coroutines.runBlocking { copy(vault, folder).copy(OnDifferent.KEEP_BOTH) }
        }
        assertEquals("z.org", failure.path)
        assertEquals(2, folder.contents().size)
        val afterFailure = folder.contents()

        folder.beforeWrite = {}
        val again = copy(vault, folder)
        assertEquals(emptyList<String>(), again.questions().differing)
        again.copy(OnDifferent.KEEP_BOTH)
        assertEquals(afterFailure + ("z.org" to "last note"), folder.contents())
    }

    @Test
    fun `a copy the folder garbles is not taken for done`() = runTest {
        val vault = MemoryStore(false, "a.org" to "text")
        val folder = phone
        folder.beforeRead = { if (it == "a.org") folder.put("a.org", "tex") }
        val failure = runCatching { copy(vault, folder).copy(OnDifferent.KEEP_BOTH) }.exceptionOrNull()
        assertTrue("$failure", failure is FolderCopyException)
    }

    @Test
    fun `catching up repeats edits, new files, renames and deletes, and spares what changed there`() = runTest {
        val vault = MemoryStore(
            false, "edited.org" to "1", "deleted.org" to "1", "old.org" to "1", "both.org" to "1", "found.org" to "1",
        )
        val folder = MemoryStore(true, "found.org" to "1", "new.org" to "theirs")
        val copy = copy(vault, folder)
        copy.copy(OnDifferent.OVERWRITE)

        vault.put("edited.org", "2")
        vault.remove("deleted.org")
        vault.remove("found.org")
        vault.remove("old.org")
        vault.put("renamed.org", "1")
        vault.put("new.org", "ours")
        vault.put("both.org", "2")
        folder.put("both.org", "changed there")
        copy.catchUp()

        assertEquals(
            mapOf(
                "edited.org" to "2", "renamed.org" to "1", "new.org" to "theirs", "new (1).org" to "ours",
                "both.org" to "changed there", "both (1).org" to "2", "found.org" to "1",
            ),
            folder.contents(),
        )
    }

    @Test
    fun `an edit that leaves time and size alone is caught up with`() = runTest {
        // The store's clock is far in the past, so only a copy made "now" is unsettled.
        val vault = MemoryStore(false, "a.org" to "one")
        val folder = phone
        val frozen = object : com.rrajath.grove.vault.FileStore by vault {
            override suspend fun listAllRaw() = vault.listAllRaw().map { it.copy(lastModified = 5_000) }
        }
        val copy = FolderCopy(frozen, folder, now = { 5_500 })
        copy.copy(OnDifferent.KEEP_BOTH)
        vault.put("a.org", "two")
        copy.catchUp()
        assertEquals(mapOf("a.org" to "two"), folder.contents())
    }

    @Test
    fun `only the asked files are exported and nothing there is touched`() = runTest {
        val vault = MemoryStore(false, "a.org" to "new", "b.org" to "b", "c.org" to "c")
        val folder = MemoryStore(true, "a.org" to "old")
        copy(vault, folder, only = setOf("a.org", "b.org", "gone.org")).copy(OnDifferent.LEAVE_THERE)
        assertEquals(mapOf("a.org" to "old", "a (1).org" to "new", "b.org" to "b"), folder.contents())
    }
}
