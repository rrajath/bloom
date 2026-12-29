package com.rrajath.grove.sync.remote

import com.rrajath.grove.sync.remote.FakeRemoteBackend.Op
import com.rrajath.grove.vault.JvmFileStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds

/**
 * Every remote-vault-sync scenario that is about files, with every [Fault] at every request.
 *
 * A fault may cost a pass, never a text: after each pass, whatever the scenario ends with is still
 * on one of the two sides, no file that should stay here is gone, and none holds half of anything.
 * Once the connection is good again, both sides end exactly where they would have without the fault.
 *
 * The scenarios about the app around the passes (offline edits, reindexing, status) meet the same
 * faults in [FaultySyncTest], and those about an open note in `PullVersusEditorTest`. A file larger
 * than the heap is in [TransferTest]. The scenario about a forbidden character never talks to a
 * server.
 */
@RunWith(Parameterized::class)
class FaultInjectionTest(
    private val scenario: Scenario,
    /** Every other pass, the first included, is the upload after a save instead of a whole one. */
    private val startsWithUpload: Boolean,
) {

    /** Where both sides end. Conflict copies are named without their time: `n.bloom-conflict.org`. */
    data class End(
        val here: Map<String, String>,
        val there: Map<String, String>,
        val pending: Set<String> = emptySet(),
        val held: Set<String> = emptySet(),
        val colliding: Set<String> = emptySet(),
    ) {
        constructor(both: Map<String, String>) : this(both, both)
    }

    class Scenario(
        private val name: String,
        val end: End,
        val server: () -> FakeRemoteBackend = { FakeRemoteBackend() },
        /** Extra files here after a fault that no client could notice. */
        val alsoHere: Map<String, String> = emptyMap(),
        /** What the user does once the first pass is over. */
        val afterFirstPass: suspend World.() -> Unit = {},
        /** What happened before the first pass. */
        val given: suspend World.() -> Unit,
    ) {
        override fun toString() = name
    }

    /** One run of a scenario: a device, a server, and the bad connection between them. */
    class World(val rig: ReconcilerRig, private val test: TestScope) {
        val server = rig.server
        private val jobs = mutableListOf<Job>()

        /** Runs [act] once, after the first request of kind [op] that the server answers in full. */
        fun onceAfter(op: Op, act: suspend CoroutineScope.() -> Unit) {
            var isDone = false
            server.after = { at, _ ->
                if (at == op && !isDone) {
                    isDone = true
                    jobs += test.launch(start = CoroutineStart.UNDISPATCHED, block = act)
                }
            }
        }

        /**
         * Runs [act] once, after the pass looked at the whole server and before it checks the one
         * file it is about to write. The upload after a save has only that second look.
         */
        fun onceBeforeTheCheck(act: () -> Unit) {
            var isDone = false
            fun run() {
                if (!isDone) act()
                isDone = true
            }
            server.after = { at, _ -> if (at == Op.LIST) run() }
            server.before = { at, _ -> if (at == Op.STAT) run() }
        }

        suspend fun agreeOn(vararg files: Pair<String, String>) {
            files.forEach { (path, text) -> rig.write(path, text) }
            rig.sync()
        }

        /** The user keeps this device's version of the one conflict there is. */
        fun keepThisDevice() = rig.delete(rig.contents().keys.single { "bloom-conflict" in it })

        suspend fun awaitDevice() = jobs.joinAll()
    }

    companion object {
        /** "é" as one character, and as two, the way a Mac client sends it. */
        private const val CAFE = "caf\u00e9.org"
        private const val CAFE_FROM_MAC = "cafe\u0301.org"

        private val twelve = (10..21).associate { "n$it.org" to "note $it" }
        private const val COPY = "inbox.bloom-conflict.org"

        private val conflict = End(
            here = mapOf("inbox.org" to "typed here", COPY to "from the desktop"),
            there = mapOf("inbox.org" to "from the desktop"),
            pending = setOf("inbox.org"),
        )

        private fun ignoring() = FakeRemoteBackend(honorsExpected = false, namesRevisionOnPut = false)

        @JvmStatic
        @Parameterized.Parameters(name = "{0}, starts with an upload: {1}")
        fun parameters() = scenarios().flatMap { listOf(arrayOf(it, false), arrayOf(it, true)) }

        private fun scenarios() = listOf(
            Scenario(
                "offline edits, then the process is killed",
                End(mapOf("inbox.org" to "edited offline", "ideas.org" to "created offline")),
            ) {
                agreeOn("inbox.org" to "inbox", "old.org" to "old")
                rig.write("inbox.org", "edited offline")
                rig.write("ideas.org", "created offline")
                rig.delete("old.org")
                rig.restart()
            },
            Scenario(
                "server changes reach the device",
                End(mapOf("inbox.org" to "* TODO from the desktop", "work/new.org" to "added there")),
            ) {
                agreeOn("inbox.org" to "inbox", "old.org" to "old")
                server.put("inbox.org", "* TODO from the desktop")
                server.put("work/new.org", "added there")
                server.remove("old.org")
            },
            Scenario("both edited", conflict) {
                agreeOn("inbox.org" to "inbox")
                rig.write("inbox.org", "typed here")
                server.put("inbox.org", "from the desktop")
            },
            Scenario("a conflict settled for this device", End(mapOf("inbox.org" to "typed here"))) {
                agreeOn("inbox.org" to "inbox")
                rig.write("inbox.org", "typed here")
                server.put("inbox.org", "from the desktop")
                rig.sync()
                keepThisDevice()
            },
            Scenario(
                "a conflict settled after another pass", End(mapOf("a.org" to "a", "inbox.org" to "typed here")),
                afterFirstPass = { keepThisDevice() },
            ) {
                agreeOn("a.org" to "a", "inbox.org" to "inbox")
                rig.write("inbox.org", "typed here")
                server.put("inbox.org", "from the desktop")
                rig.sync()
            },
            Scenario("deleted on the server, edited here", End(mapOf("plans.org" to "edited", "b.org" to "b"))) {
                agreeOn("plans.org" to "plans", "b.org" to "b")
                rig.write("plans.org", "edited")
                server.remove("plans.org")
            },
            Scenario("deleted here, edited on the server", End(mapOf("plans.org" to "edited", "b.org" to "b"))) {
                agreeOn("plans.org" to "plans", "b.org" to "b")
                rig.delete("plans.org")
                server.put("plans.org", "edited")
            },
            Scenario(
                "most of the server's folder deleted",
                End(
                    here = twelve + ("new.org" to "new"), there = mapOf("n10.org" to "note 10", "new.org" to "new"),
                    pending = emptySet(), held = twelve.keys - "n10.org",
                ),
            ) {
                agreeOn(*twelve.toList().toTypedArray())
                (twelve.keys - "n10.org").forEach(server::remove)
                rig.write("new.org", "new")
            },
            Scenario(
                "the server's folder is the wrong one for a while", End(mapOf("a.org" to "edited", "b.org" to "b", "c.org" to "c")),
                afterFirstPass = {
                    server.put("a.org", "a")
                    server.put("b.org", "b")
                    server.put("c.org", "c")
                },
            ) {
                agreeOn("a.org" to "a", "b.org" to "b", "c.org" to "c")
                rig.write("a.org", "edited")
                server.contents().keys.forEach(server::remove)
            },
            Scenario("an autosave lands while a server delete is carried out", End(mapOf("a.org" to "a", "n.org" to "typed here"))) {
                agreeOn("a.org" to "a", "n.org" to "n")
                server.remove("n.org")
                onceAfter(Op.STAT) { rig.write("n.org", "typed here") }
            },
            Scenario("a changed note comes down", End(mapOf("journal.org" to "the new and longer text"))) {
                agreeOn("journal.org" to "the old text")
                server.put("journal.org", "the new and longer text")
            },
            Scenario(
                "the device's clock is a day behind", End(mapOf("inbox.org" to "edited here")),
                server = { FakeRemoteBackend(clock = { System.currentTimeMillis() + 86_400_000 }) },
            ) {
                agreeOn("inbox.org" to "inbox")
                rig.write("inbox.org", "edited here")
            },
            Scenario("the server changes during the sync", conflict) {
                agreeOn("inbox.org" to "inbox")
                rig.write("inbox.org", "typed here")
                onceBeforeTheCheck { server.put("inbox.org", "from the desktop") }
            },
            Scenario("the same on a server that ignores conditional writes", conflict, server = ::ignoring) {
                agreeOn("inbox.org" to "inbox")
                rig.write("inbox.org", "typed here")
                onceBeforeTheCheck { server.put("inbox.org", "from the desktop") }
            },
            Scenario("an autosave lands during a download", conflict) {
                agreeOn("inbox.org" to "inbox")
                server.put("inbox.org", "from the desktop")
                onceAfter(Op.GET) { rig.write("inbox.org", "typed here") }
            },
            Scenario("a save is being written when a download is done", conflict) {
                agreeOn("inbox.org" to "inbox")
                server.put("inbox.org", "from the desktop")
                onceAfter(Op.GET) {
                    rig.vault.withWriteLock {
                        delay(1.seconds) // Virtual: until everything that doesn't wait for the lock has run.
                        rig.write("inbox.org", "typed here")
                    }
                }
            },
            Scenario(
                "first sync with notes on both sides",
                End(mapOf("a.org" to "a", "same.org" to "same", "b.org" to "b", "work/c.org" to "c", "work/d/e.org" to "e")),
            ) {
                rig.write("a.org", "a")
                rig.write("same.org", "same")
                server.put("same.org", "same")
                server.put("b.org", "b")
                server.put("work/c.org", "c")
                server.put("work/d/e.org", "e")
            },
            Scenario(
                "an attachment and an ignored note come down",
                End(mapOf("n.org" to "n", "data/3f/uuid/a.jpg" to "jpeg", "archive.org" to "hidden", ".orgzlyignore" to "archive.org")),
            ) {
                agreeOn("n.org" to "n")
                server.put(".orgzlyignore", "archive.org")
                server.put("archive.org", "hidden")
                server.put("data/3f/uuid/a.jpg", "jpeg")
            },
            Scenario(
                "a name written by a Mac client",
                End(mapOf(CAFE to "edited here"), mapOf(CAFE_FROM_MAC to "edited here")),
            ) {
                server.put(CAFE_FROM_MAC, "from the Mac")
                rig.sync()
                rig.write(CAFE, "edited here")
            },
            Scenario(
                "two names that differ only in Unicode form",
                End(
                    here = mapOf("b.org" to "b"),
                    there = mapOf(CAFE to "one", CAFE_FROM_MAC to "two", "b.org" to "b"),
                    colliding = setOf(CAFE, CAFE_FROM_MAC),
                ),
                // With one of the two left out of a listing, the other is a new note like any other.
                alsoHere = mapOf(CAFE to "one", CAFE_FROM_MAC to "two"),
            ) {
                server.put(CAFE, "one")
                server.put(CAFE_FROM_MAC, "two")
                server.put("b.org", "b")
            },
            Scenario("two names that differ only in case", End(mapOf("Inbox.org" to "one", "inbox.org" to "two"))) {
                assumeCaseSensitiveDisk(rig.tree)
                rig.delete("probe")
                server.put("Inbox.org", "one")
                server.put("inbox.org", "two")
            },
            Scenario(
                "a refile moves an attachment folder",
                End(mapOf("a.org" to "without", "b.org" to "* Trip", "b/data/3f/one.jpg" to "jpeg 1", "b/data/3f/two.jpg" to "jpeg 2")),
            ) {
                agreeOn("a.org" to "* Trip", "b.org" to "b", "a/data/3f/one.jpg" to "jpeg 1", "a/data/3f/two.jpg" to "jpeg 2")
                rig.write("a.org", "without")
                rig.write("b.org", "* Trip")
                check(JvmFileStore(rig.tree).moveDir("a/data/3f", "b/data"))
            },
            Scenario(
                "a rename on a server without moves", End(mapOf("essay.org" to "text")),
                server = { FakeRemoteBackend(refusesMoves = true) },
            ) {
                agreeOn("draft.org" to "text")
                rig.vault.renameNotebook("draft.org", "essay")
            },
            Scenario("renamed on the server", End(mapOf("essay.org" to "text"))) {
                agreeOn("draft.org" to "text")
                server.remove("draft.org")
                server.put("essay.org", "text")
            },
            Scenario("renamed here, edited on the server", End(mapOf("essay.org" to "text", "draft.org" to "edited there"))) {
                agreeOn("draft.org" to "text")
                rig.vault.renameNotebook("draft.org", "essay")
                server.put("draft.org", "edited there")
            },
        )
    }

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `ends as specified without a fault`() = runTest {
        run(restarts = false) { _, _, _ -> null }
    }

    @Test
    fun `any one fault at any request changes nothing about the end`() = runTest {
        val requests = run(restarts = false) { _, _, _ -> null }.requests
        for ((number, op) in requests.withIndex()) {
            for (fault in Fault.entries.filter { op in it.ops }) {
                for (restarts in listOf(false, true)) {
                    val connection = run(restarts) { _, n, _ -> fault.takeIf { n == number } }
                    assertTrue("$fault at request $number never happened", connection.happened.isNotEmpty())
                }
            }
        }
    }

    @Test
    fun `a connection that keeps failing changes nothing about the end`() = runTest {
        for (seed in 1..CHAOS_RUNS) {
            val random = Random(seed)
            run(restarts = seed % 2 == 0) { pass, _, op ->
                Fault.entries.filter { op in it.ops }.random(random).takeIf { pass <= BAD_PASSES && random.nextInt(5) == 0 }
            }
        }
    }

    /**
     * The scenario in as many passes as it takes to settle, over a connection with these faults by
     * pass, request number and kind. If it [restarts], the app is killed after each pass.
     */
    private suspend fun TestScope.run(
        restarts: Boolean,
        faultFor: (pass: Int, number: Int, op: Op) -> Fault?,
    ): FaultyBackend {
        val world = World(ReconcilerRig(tmp.newFolder(), scenario.server()), this)
        val rig = world.rig
        scenario.given(world)
        var pass = 0
        val connection = FaultyBackend(rig.server, faultFor = { number, op -> faultFor(pass, number, op) })
        fun newReconciler() = rig.newReconciler(connection, StandardTestDispatcher(testScheduler))

        var reconciler = newReconciler()
        val texts = scenario.end.run { here.values + there.values }.toSet()
        var quiet = 0
        do {
            pass++
            assertTrue("never settles after ${connection.happened}", pass <= BAD_PASSES + PASSES_TO_SETTLE)
            val before = rig.texts()
            val staying = rig.contents().keys intersect scenario.end.here.keys
            val faultsBefore = connection.happened.size
            val result = if (startsWithUpload && pass % 2 == 1) reconciler.uploadChanges() else reconciler.reconcile()
            world.awaitDevice()

            val what = "pass $pass, after ${connection.happened}, restarts=$restarts"
            assertEquals("$what: lost", emptySet<String>(), (before intersect texts) - rig.texts())
            assertEquals("$what: deleted here", emptySet<String>(), staying - rig.contents().keys)
            assertEquals("$what: half a file", emptySet<String>(), rig.contents().values.toSet() - before - texts)
            if (pass == 1) scenario.afterFirstPass(world)
            if (restarts) reconciler = newReconciler()

            val isQuiet = result.error == null && result.failed.isEmpty() &&
                result.changedHere.isEmpty() && result.changedOnServer.isEmpty() &&
                connection.happened.size == faultsBefore
            quiet = if (isQuiet) quiet + 1 else 0
                    // Two whole ones: one can be quiet because a save here made it leave a file for the next.
        } while (quiet < if (startsWithUpload) 4 else 2)

        val end = scenario.end
        val here = rig.contents().mapKeys { it.key.replace(COPY_TIME, "bloom-conflict") }
        val tolerated = scenario.alsoHere.takeIf { connection.happened.any { "LISTING" in it } }.orEmpty()
        val held = reconciler.heldDeletes()
        assertEquals(
            "after ${connection.happened}, restarts=$restarts",
            end,
            End(
                here = here.filterNot { it.key !in end.here && it.value in tolerated.values },
                there = rig.server.contents(),
                pending = reconciler.pendingChanges().keys - tolerated.keys,
                held = held,
                colliding = reconciler.collisions().flatMapTo(sortedSetOf()) { it.files },
            ),
        )
        return connection
    }

    /** Every text on either side. */
    private fun ReconcilerRig.texts(): Set<String> = (contents().values + server.contents().values).toSet()
}

private val COPY_TIME = Regex("bloom-conflict-\\d+-\\d+")
private const val BAD_PASSES = 6
private const val PASSES_TO_SETTLE = 16
private const val CHAOS_RUNS = 40
