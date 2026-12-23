package com.rrajath.grove.vault

import java.io.FilterOutputStream
import java.io.OutputStream

/**
 * The working copy of the remote vault [vaultId], as the app sees it. Calls [onChange] after every
 * change the app makes, whoever makes it, so that it gets uploaded. Sync itself writes the working
 * copy below this store, so what it downloads never counts as a change.
 */
class RemoteVaultStore(
    val vaultId: String,
    private val delegate: FileStore,
    private val onChange: () -> Unit,
) : FileStore by delegate {

    override suspend fun write(name: String, content: String) = delegate.write(name, content).also { onChange() }

    override suspend fun create(name: String) = delegate.create(name).alsoIfDone()

    override suspend fun rename(oldName: String, newName: String) = delegate.rename(oldName, newName).alsoIfDone()

    override suspend fun delete(name: String) = delegate.delete(name).alsoIfDone()

    override suspend fun createBinary(name: String) = delegate.createBinary(name).alsoIfDone()

    override suspend fun renameRaw(name: String, newLeaf: String) = delegate.renameRaw(name, newLeaf).alsoIfDone()

    override suspend fun deleteRaw(name: String) = delegate.deleteRaw(name).alsoIfDone()

    override suspend fun deleteDir(dir: String) = delegate.deleteDir(dir).alsoIfDone()

    override suspend fun moveDir(src: String, dstParent: String) = delegate.moveDir(src, dstParent).alsoIfDone()

    /** The change is complete only once the stream is closed. */
    override suspend fun openOutput(name: String): OutputStream {
        val file = delegate.openOutput(name)
        return object : FilterOutputStream(file) {
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)

            override fun close() {
                super.close()
                onChange()
            }
        }
    }

    private fun Boolean.alsoIfDone(): Boolean = also { if (it) onChange() }
}
