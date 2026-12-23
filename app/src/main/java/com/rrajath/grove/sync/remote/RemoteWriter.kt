package com.rrajath.grove.sync.remote

/**
 * The only way anything on the server is changed. Every write takes the same three steps, on
 * every server: look at the file just before, send the write with the revision we expect, look
 * again just after.
 *
 * A server that honors the expected revision refuses a stale write. One that ignores it is
 * caught by the look before. What the look after adds is never adopting a revision that might
 * be someone else's: recording their revision with our content would hide their edit for good.
 */
internal class RemoteWriter(private val backend: RemoteBackend) {

    sealed interface Outcome {
        /** The server now holds what we sent, at [revision] ("" after a delete). */
        data class Done(val revision: String, val hash: String) : Outcome

        /** Nothing was written: the file wasn't at the expected revision. [now] is what is there. */
        data class ServerMoved(val now: RemoteEntry?) : Outcome

        /**
         * We wrote, and then found something else in place ([now]). Another client wrote at the
         * same moment, so one of the two writes may have replaced the other unseen.
         */
        data class ChangedAfterWrite(val now: RemoteEntry?) : Outcome
    }

    /** Sends [body] to [path], which must be at [expected] (null: must not exist). */
    suspend fun upload(path: String, expected: String?, body: UploadBody): Outcome {
        val before = fileAt(path)
        if (before?.revision != expected) return Outcome.ServerMoved(before)
        val answered = try {
            backend.put(path, expected, body)
        } catch (_: StaleRevisionException) {
            return Outcome.ServerMoved(fileAt(path))
        }
        val sent = body.sentHash() ?: throw RemoteFileException("Upload was not read to its end: $path")
        return check(path, sent, ours = answered)
    }

    /** Deletes [path], which must be at [expected]. */
    suspend fun delete(path: String, expected: String): Outcome {
        val before = fileAt(path)
        if (before?.revision != expected) return Outcome.ServerMoved(before)
        try {
            backend.delete(path, expected)
        } catch (_: StaleRevisionException) {
            return Outcome.ServerMoved(fileAt(path))
        }
        val after = fileAt(path) ?: return Outcome.Done(revision = "", hash = "")
        if (after.revision == expected) throw RemoteFileException("The server did not delete $path")
        return Outcome.ChangedAfterWrite(after)
    }

    /**
     * Moves [from], which must be at [expected] and hold the content [hash], to the free name [to].
     * Null when the server can't or won't move it, or [to] is taken; nothing changed then.
     */
    suspend fun move(from: String, to: String, expected: String, hash: String): Outcome? {
        val before = fileAt(from)
        if (before?.revision != expected) return Outcome.ServerMoved(before)
        if (backend.stat(to) != null) return null
        val moved = try {
            backend.move(from, to, expected)
        } catch (_: StaleRevisionException) {
            return Outcome.ServerMoved(fileAt(from))
        }
        if (!moved) return null
        // Some servers keep a file's revision across a move; that proves the content without reading it.
        return check(to, hash, ours = expected)
    }

    /**
     * What a write that should have left the content [hash] at [path] really left there. [ours] is
     * the revision that proves it, when known. Otherwise the content is read back: the revision
     * alone can't tell our write from another client's that landed right after it.
     */
    private suspend fun check(path: String, hash: String, ours: String?): Outcome {
        val after = fileAt(path) ?: return Outcome.ChangedAfterWrite(null)
        val isOurs = after.revision == ours || backend.get(path) { it.sha256() } == hash
        return if (isOurs) Outcome.Done(after.revision, hash) else Outcome.ChangedAfterWrite(after)
    }

    private suspend fun fileAt(path: String): RemoteEntry? = backend.stat(path)?.also {
        if (it.isDir) throw RemoteFileException("A folder on the server has this file's name: $path")
    }
}
