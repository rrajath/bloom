package com.rrajath.grove.sync.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Downloads are all or nothing, and no file has to fit in memory. */
class TransferTest {

    @get:Rule
    val tmp = TemporaryFolder()

    /** Serves half of every file, then either fails or, with [silent], just ends. */
    private fun cutOff(server: FakeRemoteBackend, silent: Boolean) = object : RemoteBackend by server {
        override suspend fun <T> get(path: String, read: (InputStream) -> T): T = server.get(path) { whole ->
            val half = whole.readBytes().let { it.copyOf(it.size / 2) }.inputStream()
            read(object : InputStream() {
                override fun read(): Int = half.read().also {
                    if (it < 0 && !silent) throw IOException("connection lost")
                }
            })
        }
    }

    @Test
    fun `an interrupted download leaves the old text and is tried again`() = runTest {
        for (silent in listOf(false, true)) {
            val rig = ReconcilerRig(tmp.newFolder())
            rig.agreeOn("journal.org", "the old text")
            rig.server.put("journal.org", "the new and longer text")
            rig.server.put("new.org", "never seen here")

            val result = rig.newReconciler(cutOff(rig.server, silent)).reconcile()

            assertTrue("silent=$silent", result.error != null || result.failed.keys == setOf("journal.org", "new.org"))
            assertEquals("silent=$silent, no part of a download is left", mapOf("journal.org" to "the old text"), rig.contents())

            rig.restart()
            rig.sync()
            assertEquals("the new and longer text", rig.text("journal.org"))
            assertEquals(rig.server.contents(), rig.contents())
        }
    }

    @Test
    fun `a download left behind by a killed process is thrown away`() = runTest {
        val rig = ReconcilerRig(tmp.newFolder())
        rig.agreeOn("journal.org", "text")
        val temp = WorkingCopy(rig.tree).newTemp().apply { writeText("half a te") }
        rig.restart()
        rig.sync()
        assertTrue(!temp.exists())
        assertEquals(mapOf("journal.org" to "text"), rig.contents())
        assertEquals(mapOf("journal.org" to "text"), rig.server.contents())
    }

    @Test
    fun `a server that keeps half of a broken upload costs no text here`() = runTest {
        for (existed in listOf(false, true)) {
            val rig = ReconcilerRig(tmp.newFolder())
            if (existed) rig.agreeOn("journal.org", "the old text")
            rig.write("journal.org", "the new and longer text")
            val broken = object : RemoteBackend by rig.server {
                override suspend fun put(path: String, expected: String?, body: UploadBody): String? {
                    val half = body.open().use { it.readNBytes((body.size / 2).toInt()) }
                    rig.server.put(path, half.decodeToString())
                    throw IOException("connection lost")
                }
            }
            assertTrue(rig.newReconciler(broken).reconcile().error != null)
            assertEquals("the new and longer text", rig.text("journal.org"))

            // Nothing tells the half from another client's edit, so the user is asked.
            rig.restart()
            assertEquals(setOf("journal.org"), rig.sync().conflicts)
            assertEquals("the new and longer text", rig.text("journal.org"))
            assertTrue(rig.contents().containsValue(rig.server.text("journal.org")!!))
        }
    }

    @Test
    fun `files larger than the heap go both ways, also after breaking off halfway`() {
        val process = ProcessBuilder(
            File(System.getProperty("java.home"), "bin/java").path,
            "-Xmx${HEAP_MB}m", "-cp", System.getProperty("java.class.path"),
            LargeTransfer::class.java.name, tmp.newFolder().path,
        ).redirectErrorStream(true).redirectOutput(tmp.newFile("out.txt")).start()
        val ended = process.waitFor(2, TimeUnit.MINUTES)
        if (!ended) process.destroyForcibly()
        val output = File(tmp.root, "out.txt").readText()
        assertTrue("timed out: $output", ended)
        assertEquals(output, 0, process.exitValue())
        assertTrue(output, output.contains("both files arrived"))
    }

    private companion object {
        const val HEAP_MB = 48
    }
}

/** Run in a JVM of its own by [TransferTest], with a heap smaller than each file. */
internal object LargeTransfer {
    private const val SIZE = 128L * 1024 * 1024

    private class Pattern : InputStream() {
        private var at = 0L
        override fun read(): Int = if (at == SIZE) -1 else (at++ % 251).toInt()
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (at == SIZE) return -1
            val n = minOf(len.toLong(), SIZE - at).toInt()
            for (i in 0 until n) b[off + i] = ((at + i) % 251).toByte()
            at += n
            return n
        }
    }

    private class Server : RemoteBackend {
        private val files = ConcurrentHashMap(mapOf("down.bin" to "r1"))
        var received: String? = null
        private val brokeOff = ConcurrentHashMap.newKeySet<String>()

        /** The first transfer in each direction breaks off halfway. */
        private fun InputStream.breakOffOnce(what: String): InputStream {
            if (!brokeOff.add(what)) return this
            return object : FilterInputStream(this) {
                private var left = SIZE / 2
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (left <= 0) throw RemoteFileException("connection lost")
                    return super.read(b, off, len).also { left -= it }
                }
            }
        }

        override suspend fun listFolder(dir: String) = files.keys.map { stat(it)!! }
        override suspend fun stat(path: String) = files[path]?.let { RemoteEntry(path, false, it, SIZE) }
        override suspend fun <T> get(path: String, read: (InputStream) -> T): T = read(Pattern().breakOffOnce("down"))
        override suspend fun put(path: String, expected: String?, body: UploadBody): String {
            received = body.open().use { it.breakOffOnce("up").sha256() }
            return "r2".also { files[path] = it }
        }
        override suspend fun delete(path: String, expected: String) = error("no delete expected")
        override suspend fun move(from: String, to: String, expected: String) = error("no move expected")
    }

    @JvmStatic
    fun main(args: Array<String>) = runBlocking {
        check(Runtime.getRuntime().maxMemory() < SIZE) { "The heap is not capped" }
        val server = Server()
        val rig = ReconcilerRig(File(args[0]))
        File(rig.tree, "up.bin").outputStream().use { Pattern().copyTo(it) }

        val reconciler = rig.newReconciler(server, Dispatchers.Default)
        val broken = reconciler.reconcile()
        check(broken.failed.keys == setOf("down.bin", "up.bin")) { broken }
        check(!File(rig.tree, "down.bin").exists()) { "half a download was kept" }
        val result = reconciler.reconcile()

        check(result.error == null && result.failed.isEmpty()) { result }
        val expected = Pattern().sha256()
        check(File(rig.tree, "down.bin").inputStream().use { it.sha256() } == expected) { "download differs" }
        check(server.received == expected) { "upload differs" }
        println("both files arrived")
    }
}
