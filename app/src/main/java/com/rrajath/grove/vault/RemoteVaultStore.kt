package com.rrajath.grove.vault

import java.io.FileNotFoundException
import java.io.FilterOutputStream
import java.io.OutputStream

/**
 * The working copy of the remote vault [vaultId], as the app sees it. Calls [onChange] after every
 * change the app makes, whoever makes it, so that it gets uploaded. Sync itself writes the working
 * copy below this store, so what it downloads never counts as a change.
 *
 * Once [close]d it looks empty and takes no more changes: its files were given up, and a writer
 * that waited for the vault's lock meanwhile must neither bring one back nor think it was saved.
 */
class RemoteVaultStore(
    val vaultId: String,
    private val delegate: FileStore,
    private val isOwnCopy: (path: String) -> Boolean = { false },
    private val onChange: () -> Unit,
) : FileStore by delegate {

    @Volatile
    var isClosed = false
        private set

    /** Call under the write lock of the vault over this store. */
    fun close() {
        isClosed = true
    }

    override fun isOwnCopy(path: String) = isOwnCopy.invoke(path)

    override suspend fun stat(name: String) = if (isClosed) null else delegate.stat(name)

    override suspend fun exists(name: String) = !isClosed && delegate.exists(name)

    override suspend fun write(name: String, content: String) {
        if (isClosed) throw FileNotFoundException(name)
        delegate.write(name, content)
        onChange()
    }

    override suspend fun create(name: String) = change { delegate.create(name) }

    override suspend fun rename(oldName: String, newName: String) = change { delegate.rename(oldName, newName) }

    override suspend fun delete(name: String) = change { delegate.delete(name) }

    override suspend fun createBinary(name: String) = change { delegate.createBinary(name) }

    override suspend fun renameRaw(name: String, newLeaf: String) = change { delegate.renameRaw(name, newLeaf) }

    override suspend fun deleteRaw(name: String) = change { delegate.deleteRaw(name) }

    override suspend fun deleteDir(dir: String) = change { delegate.deleteDir(dir) }

    override suspend fun moveDir(src: String, dstParent: String) = change { delegate.moveDir(src, dstParent) }

    /** The change is complete only once the stream is closed. */
    override suspend fun openOutput(name: String): OutputStream {
        if (isClosed) throw FileNotFoundException(name)
        val file = delegate.openOutput(name)
        return object : FilterOutputStream(file) {
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)

            override fun close() {
                super.close()
                onChange()
            }
        }
    }

    private inline fun change(block: () -> Boolean): Boolean = !isClosed && block().also { if (it) onChange() }
}
