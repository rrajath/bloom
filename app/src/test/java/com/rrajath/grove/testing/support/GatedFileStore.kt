package com.rrajath.grove.testing.support

import com.rrajath.grove.vault.FileStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Assert.assertTrue

/**
 * A [FileStore] that can pause one write mid-flight, for deterministic race
 * tests: [holdNextWrite] arms a [Gate], and the next [write] to that file
 * suspends (after its writer has read the file and built its new text, and
 * while it still holds whatever locks it took) until [Gate.release].
 * Everything else passes straight through to [inner].
 */
class GatedFileStore(private val inner: FileStore) : FileStore by inner {

    class Gate(val name: String) {
        /** Completes with the text the held write is about to save. */
        val reached = CompletableDeferred<String>()
        internal val released = CompletableDeferred<Unit>()

        fun release() {
            released.complete(Unit)
        }
    }

    private var armed: Gate? = null

    /** Pause the next write to [name] until the returned gate is released. */
    fun holdNextWrite(name: String): Gate = Gate(name).also { armed = it }

    override suspend fun write(name: String, content: String) {
        val gate = armed
        if (gate != null && gate.name == name) {
            armed = null
            gate.reached.complete(content)
            gate.released.await()
        }
        inner.write(name, content)
    }
}

/**
 * Race [first] and [second] over [file] deterministically: [first] runs until
 * its write to [file] is held mid-save, then [second] runs as far as it can,
 * then the held write lands and everything drains. A writer that takes
 * [com.rrajath.grove.vault.Vault.withWriteLock] and re-reads inside it sees
 * the other's write; one that skips the lock (or reads outside it) builds on
 * stale text, and one of the two changes is lost.
 *
 * Both blocks run on this [TestScope]'s scheduler; a view-model action that
 * launches its own coroutine just starts it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun TestScope.raceWrites(store: GatedFileStore, file: String, first: suspend () -> Unit, second: suspend () -> Unit) {
    val gate = store.holdNextWrite(file)
    launch { first() }
    advanceUntilIdle()
    assertTrue("the first writer never reached its save of $file", gate.reached.isCompleted)
    launch { second() }
    advanceUntilIdle()
    gate.release()
    advanceUntilIdle()
}
