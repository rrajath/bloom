package com.rrajath.grove.vault

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A change this store misses is never uploaded until something else triggers a pass. */
class RemoteVaultStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private var changes = 0
    private val store by lazy { RemoteVaultStore("v", JvmFileStore(tmp.root)) { changes++ } }

    private val writes: Map<String, suspend () -> Unit> = linkedMapOf(
        "create" to { store.create("a.org") },
        "write" to { store.write("a.org", "x") },
        "rename" to { store.rename("a.org", "b.org") },
        "delete" to { store.delete("b.org") },
        "createBinary" to { store.createBinary("d/p.png") },
        "openOutput" to { store.openOutput("d/p.png").use { it.write(byteArrayOf(1, 2)); assertEquals(0, changes) } },
        "renameRaw" to { store.renameRaw("d/p.png", "q.png") },
        "deleteRaw" to { store.deleteRaw("d/q.png") },
        "moveDir" to { store.createBinary("e/p.png"); changes = 0; store.moveDir("e", "f") },
        "deleteDir" to { store.deleteDir("f") },
    )

    /** Leave the vault's files as they are; an empty folder isn't synced. */
    private val reads = setOf(
        "list", "listDir", "stat", "canonicalName", "read", "exists", "isIgnored", "isOwnCopy", "pruneEmptyDirs", "absolutePath",
        "openInput", "statRaw", "dirExists", "listDirRaw", "listAllRaw", "listSubdirs", "contentUri", "dropRawSnapshots",
        "checkRoot",
    )

    @Test
    fun `every write reports one change`() = runTest {
        for ((name, write) in writes) {
            changes = 0
            write()
            assertEquals(name, 1, changes)
        }
    }

    @Test
    fun `a write that didn't happen reports none`() = runTest {
        store.delete("missing.org")
        store.rename("missing.org", "b.org")
        assertEquals(0, changes)
    }

    @Test
    fun `every method of FileStore is known here`() {
        val methods = FileStore::class.java.methods.filterNot { it.isSynthetic }.map { it.name.substringBefore('$') }.toSet()
        assertEquals("sort the new one into writes or reads", methods, writes.keys + reads)
    }
}
