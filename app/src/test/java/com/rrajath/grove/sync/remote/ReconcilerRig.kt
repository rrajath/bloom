package com.rrajath.grove.sync.remote

import com.rrajath.grove.vault.JvmFileStore
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.vault.vaultSyncState
import com.rrajath.grove.vault.vaultWorkingCopy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeFalse
import java.io.File

/** One remote vault on disk with its server, driven through [Reconciler] as the app will. */
class ReconcilerRig(
    private val filesDir: File,
    val server: FakeRemoteBackend = FakeRemoteBackend(),
    private val vaultId: String = "vault-a",
) {
    val tree: File = vaultWorkingCopy(filesDir, vaultId).apply { mkdirs() }
    val stateDir: File = vaultSyncState(filesDir, vaultId)
    val vault = Vault(JvmFileStore(tree))
    var reconciler = newReconciler()
        private set

    /** A second reconciler over the same vault and saved state, for a [backend] that misbehaves. */
    fun newReconciler(
        backend: RemoteBackend = server,
        io: CoroutineDispatcher = Dispatchers.Unconfined,
        downloadsAtOnce: Int = 4,
    ) = Reconciler(vaultId, filesDir, backend, { vault }, io, downloadsAtOnce = downloadsAtOnce)

    /** The process died: everything held in memory is gone. */
    fun restart() {
        reconciler = newReconciler()
    }

    fun write(path: String, text: String) = File(tree, path).apply { parentFile?.mkdirs() }.writeText(text)
    fun delete(path: String) = check(File(tree, path).delete())
    fun text(path: String): String? = File(tree, path).takeIf { it.isFile }?.readText()
    fun contents(): Map<String, String> = tree.walkTopDown().filter { it.isFile }
        .associate { it.relativeTo(tree).invariantSeparatorsPath to it.readText() }

    /** A pass that must run to its end with no failures. */
    suspend fun sync(): ReconcileResult = reconciler.reconcile().also {
        assertNull(it.error)
        assertEquals(emptyMap<String, Any>(), it.failed)
    }

    /** Both sides hold [text] at [path] and have agreed on it. */
    suspend fun agreeOn(path: String, text: String) {
        write(path, text)
        sync()
        assertEquals(text, server.text(path))
        server.writes.clear()
        server.gets.clear()
    }
}

/** Skips a test about case where the disk ignores it, unlike the app's private storage and CI: a Mac's. */
fun assumeCaseSensitiveDisk(dir: File) {
    File(dir, "probe").createNewFile()
    assumeFalse(File(dir, "PROBE").exists())
}
