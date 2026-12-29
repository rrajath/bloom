package com.rrajath.grove.sync.remote

import com.rrajath.grove.sync.remote.FakeRemoteBackend.Op
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.random.Random

/** A pass downloads a few files at once, and nothing but its speed may show that. */
@OptIn(ExperimentalCoroutinesApi::class)
class ParallelDownloadTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun TestScope.reconciler(rig: ReconcilerRig, backend: RemoteBackend = rig.server, atOnce: Int = 4) =
        rig.newReconciler(backend, StandardTestDispatcher(testScheduler), atOnce)

    /** [server] with a second of waiting per download. Counts how many wait at the same time. */
    private class Counting(
        private val server: FakeRemoteBackend,
        /** The size the listing claims for each file. */
        private val listedSize: Long? = null,
    ) : RemoteBackend by server {
        private var running = 0
        var most = 0

        override suspend fun listFolder(dir: String) =
            server.listFolder(dir).map { if (listedSize == null) it else it.copy(size = listedSize) }

        override suspend fun <T> get(path: String, read: (InputStream) -> T): T {
            most = maxOf(most, ++running)
            try {
                delay(1_000)
                return server.get(path, read)
            } finally {
                running--
            }
        }
    }

    @Test
    fun `a first sync downloads four files at a time`() = runTest {
        val rig = ReconcilerRig(tmp.newFolder())
        repeat(20) { rig.server.put("n%02d.org".format(it), "note $it") }
        val server = Counting(rig.server)
        val result = reconciler(rig, server).reconcile()

        assertEquals(null, result.error)
        assertEquals(rig.server.contents(), rig.contents())
        assertEquals(4, server.most)
        assertEquals("20 files, four in each second", 5_000, currentTime)
    }

    @Test
    fun `large files are downloaded one at a time`() = runTest {
        val rig = ReconcilerRig(tmp.newFolder())
        repeat(5) { rig.server.put("v$it.mp4", "video") }
        val server = Counting(rig.server, listedSize = 200L * 1024 * 1024)
        reconciler(rig, server).reconcile()

        assertEquals(5, rig.server.gets.size)
        assertEquals(1, server.most)
    }

    @Test
    fun `ends exactly like a pass that downloads one file after the other`() = runTest {
        repeat(20) { seed ->
            suspend fun run(atOnce: Int): List<Any?> {
                val random = Random(seed)
                val rig = ReconcilerRig(tmp.newFolder())
                val names = (10..39).map { if (it % 7 == 0) "dir/f$it.org" else "f$it.org" }
                names.take(20).forEach { rig.write(it, "old $it") }
                rig.sync()
                for (name in names) when (random.nextInt(8)) {
                    0, 1, 2 -> rig.server.put(name, "server's $name")
                    3 -> rig.write(name, "typed in $name")
                    4 -> {
                        rig.server.put(name, "server's $name")
                        rig.write(name, "typed in $name")
                    }
                    5 -> if (rig.server.text(name) != null) rig.server.touch(name)
                    6 -> if (rig.text(name) != null) rig.delete(name)
                    7 -> rig.server.remove(name)
                }
                // Downloads end in any order, and the server refuses some files.
                val waits = names.associateWith { random.nextLong(1, 5_000) }
                val refused = names.filter { random.nextInt(10) == 0 }.toSet()
                rig.server.before = { op, path ->
                    if (op == Op.GET) {
                        delay(waits.getValue(path))
                        if (path in refused) throw RemoteFileException("refused: $path")
                    }
                }
                val progress = mutableListOf<ReconcileProgress>()
                val result = reconciler(rig, atOnce = atOnce).reconcile { progress += it }
                return listOf(
                    withoutTime(rig.contents().toSortedMap().toString()), rig.server.contents(), rig.server.writes.toList(),
                    File(rig.stateDir, "baselines.json").readText(), withoutTime(result.changedHere.toString()),
                    result.changedOnServer, result.conflicts, result.changedDuringWrite, result.heldDeletes,
                    result.failed.mapValues { it.value.message }, result.error, progress,
                )
            }
            assertEquals("seed $seed", run(atOnce = 1), run(atOnce = 4))
        }
    }

    private fun withoutTime(text: String) = text.replace(Regex("bloom-conflict-\\d+-\\d+"), "bloom-conflict")

    @Test
    fun `a failure that ends the pass stops the other downloads and keeps what came before it`() = runTest {
        val rig = ReconcilerRig(tmp.newFolder())
        repeat(8) { rig.server.put("n$it.org", "note $it") }
        val begun = mutableListOf<String>()
        rig.server.before = { op, path ->
            if (op == Op.GET) {
                begun += path
                when (path) {
                    "n0.org" -> delay(1_000)
                    "n1.org" -> throw IOException("connection lost") // Before n0 is even here.
                    "n2.org" -> Unit
                    else -> awaitCancellation()
                }
            }
        }
        val reconciler = reconciler(rig)
        val result = reconciler.reconcile()

        assertEquals("connection lost", result.error?.message)
        assertEquals(setOf("n0.org"), result.changedHere)
        assertEquals("no part of another download is left", mapOf("n0.org" to "note 0"), rig.contents())
        assertTrue("$begun", "n3.org" in begun && "n7.org" !in begun)

        rig.server.before = { _, _ -> }
        rig.server.gets.clear()
        assertEquals(null, reconciler.reconcile().error)
        assertEquals(rig.server.contents(), rig.contents())
        assertFalse("n0.org" in rig.server.gets)
    }

    @Test
    fun `a cancelled pass leaves no download behind`() = runTest {
        val rig = ReconcilerRig(tmp.newFolder())
        repeat(4) { rig.server.put("n$it.org", "note $it") }
        rig.server.before = { op, path -> if (op == Op.GET && path == "n0.org") awaitCancellation() }
        val pass = launch { reconciler(rig).reconcile() }
        runCurrent()
        assertEquals("the others are waiting for the first", 3, rig.server.gets.size)
        pass.cancel()
        pass.join()
        assertEquals(emptyMap<String, String>(), rig.contents())
    }

    @Test
    fun `a note saved here while its download waits its turn keeps its text`() = runTest {
        val rig = ReconcilerRig(tmp.newFolder())
        rig.write("a.org", "a")
        rig.agreeOn("b.org", "b")
        rig.server.put("a.org", "a from the desktop")
        rig.server.put("b.org", "b from the desktop")
        val gate = CompletableDeferred<Unit>()
        rig.server.before = { op, path -> if (op == Op.GET && path == "a.org") gate.await() }
        val reconciler = reconciler(rig)
        val pass = async { reconciler.reconcile() }
        runCurrent()
        assertEquals(listOf("b.org"), rig.server.gets)
        rig.write("b.org", "typed here")
        gate.complete(Unit)

        assertEquals(setOf("a.org"), pass.await().changedHere)
        assertEquals("typed here", rig.text("b.org"))
        assertEquals(setOf("b.org"), reconciler.reconcile().conflicts)
        assertEquals("typed here", rig.text("b.org"))
        assertTrue(rig.contents().containsValue("b from the desktop"))
    }
}
