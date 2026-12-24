package com.rrajath.grove.sync.remote

import com.rrajath.grove.vault.FileEntry
import com.rrajath.grove.vault.FileStore
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * A folder in memory. With [ignoresCase] it treats names as Android's shared storage does, which a
 * test can't get from the disk it happens to run on: a name that differs only in case is taken.
 */
class MemoryStore(private val ignoresCase: Boolean = false, vararg files: Pair<String, String>) : FileStore {
    private class Node(val bytes: ByteArray, val modified: Long)

    private val nodes = sortedMapOf<String, Node>()
    private var clock = 1_000L

    /** Runs before a file is opened for writing, or read; throw to fail there. */
    var beforeWrite: (String) -> Unit = {}
    var beforeRead: (String) -> Unit = {}

    init {
        files.forEach { (path, text) -> put(path, text) }
    }

    fun put(path: String, text: String) = put(path, text.toByteArray())
    private fun put(path: String, bytes: ByteArray) {
        nodes[path] = Node(bytes, clock++)
    }

    fun remove(path: String) {
        checkNotNull(nodes.remove(path))
    }

    fun contents(): Map<String, String> = nodes.mapValues { it.value.bytes.decodeToString() }

    private fun key(path: String): String? =
        nodes.keys.firstOrNull { it.equals(path, ignoreCase = ignoresCase) }

    private fun entry(path: String) = nodes.getValue(path).let { FileEntry(path, it.modified, it.bytes.size.toLong()) }

    override suspend fun listAllRaw() = nodes.keys.filter { "/." !in "/${it.substringBeforeLast('/', "")}" }.map(::entry)
    override suspend fun list() = listAllRaw()
    override suspend fun statRaw(name: String) = key(name)?.let(::entry)
    override suspend fun exists(name: String) = key(name) != null
    override suspend fun openInput(name: String): InputStream {
        beforeRead(name)
        return nodes.getValue(key(name) ?: throw FileNotFoundException(name)).bytes.inputStream()
    }

    override suspend fun createBinary(name: String): Boolean {
        if (key(name) != null) return false
        put(name, "")
        return true
    }

    override suspend fun openOutput(name: String): OutputStream {
        val path = key(name) ?: throw FileNotFoundException(name)
        return object : ByteArrayOutputStream() {
            override fun write(b: ByteArray, off: Int, len: Int) {
                // What went out before the failure stays, as on a full disk.
                put(path, toByteArray() + b.copyOfRange(off, off + len / 2))
                beforeWrite(path)
                super.write(b, off, len)
            }

            override fun close() = put(path, toByteArray())
        }
    }

    override suspend fun renameRaw(name: String, newLeaf: String): Boolean {
        val path = key(name) ?: return false
        val target = path.substringBeforeLast('/', "").let { dir ->
            if (dir.isEmpty()) newLeaf else "$dir/$newLeaf"
        }
        if (key(target) != null) return false
        nodes[target] = nodes.remove(path)!!
        return true
    }

    override suspend fun deleteRaw(name: String) = key(name)?.let { nodes.remove(it) } != null

    private fun unused(): Nothing = throw IOException("Not used by a copy")
    override suspend fun read(name: String): String = contents()[key(name)] ?: throw FileNotFoundException(name)
    override suspend fun write(name: String, content: String) = put(key(name) ?: name, content)
    override suspend fun create(name: String): Boolean = createBinary(name)
    override suspend fun rename(oldName: String, newName: String): Boolean = unused()
    override suspend fun delete(name: String): Boolean = deleteRaw(name)
}
