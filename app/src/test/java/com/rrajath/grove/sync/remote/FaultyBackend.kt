package com.rrajath.grove.sync.remote

import com.rrajath.grove.sync.remote.FakeRemoteBackend.Op
import com.rrajath.grove.sync.remote.webdav.ServerStatusException
import com.rrajath.grove.sync.remote.webdav.ServerUnreachableException
import kotlinx.coroutines.delay
import java.io.IOException
import java.io.InputStream
import kotlin.time.Duration

/** What goes wrong with one request, and the kinds of request it can happen to. */
enum class Fault(vararg val ops: Op) {
    /** The request never arrives. */
    UNREACHABLE(*Op.entries.toTypedArray()),

    /** A 503, for this request and the [BURST] - 1 after it. */
    BUSY(*Op.entries.toTypedArray()),

    /** The server does what was asked, but the connection breaks before its answer arrives. */
    ANSWER_LOST(*Op.entries.toTypedArray()),

    /** The connection breaks halfway through the file. Of an upload the server keeps nothing. */
    CUT_OFF(Op.GET, Op.PUT),

    /** The download just ends halfway, with no error. */
    ENDS_EARLY(Op.GET),

    /** The listing leaves out its last entry, with no error. */
    SHORT_LISTING(Op.LIST),

    /** The listing has nothing in it, with no error. */
    EMPTY_LISTING(Op.LIST),

    /** The server refuses this one file. */
    REFUSED(Op.GET, Op.PUT, Op.DELETE, Op.MOVE);

    companion object {
        const val BURST = 4
    }
}

/**
 * [server] behind a bad connection. [faultFor] is asked before each request, with its number
 * (counted from 0 over the life of this object), and names what goes wrong with it.
 */
class FaultyBackend(
    private val server: FakeRemoteBackend,
    var latency: Duration = Duration.ZERO,
    var faultFor: (number: Int, op: Op) -> Fault? = { _, _ -> null },
) : RemoteBackend {
    /** Every request so far, those that never arrived included. */
    val requests = mutableListOf<Op>()

    /** The faults that happened, for failure messages. */
    val happened = mutableListOf<String>()
    private var busyFor = 0

    private suspend fun <T> request(
        op: Op,
        path: String,
        send: suspend () -> T,
        broken: suspend (Fault) -> T = { error("$it can't happen to $op") },
    ): T {
        val fault = if (busyFor > 0) Fault.BUSY else faultFor(requests.size, op)?.takeIf { op in it.ops }
        if (fault != null) happened += "$fault at request ${requests.size} ($op \"$path\")"
        requests += op
        delay(latency)
        return when (fault) {
            null -> send()
            Fault.UNREACHABLE -> throw lost()
            Fault.BUSY -> {
                busyFor = (if (busyFor == 0) Fault.BURST else busyFor) - 1
                throw ServerStatusException(503)
            }
            Fault.ANSWER_LOST -> {
                send()
                throw lost()
            }
            Fault.REFUSED -> throw RemoteFileException("The server answered 500: $path")
            else -> broken(fault)
        }
    }

    override suspend fun listFolder(dir: String) = request(Op.LIST, dir, { server.listFolder(dir) }) { fault ->
        server.listFolder(dir).let { if (fault == Fault.SHORT_LISTING) it.dropLast(1) else emptyList() }
    }

    override suspend fun stat(path: String) = request(Op.STAT, path, { server.stat(path) })

    override suspend fun <T> get(path: String, read: (InputStream) -> T): T =
        request(Op.GET, path, { server.get(path, read) }) { fault ->
            server.get(path) { whole -> read(HalfOf(whole, breaks = fault == Fault.CUT_OFF)) }
        }

    override suspend fun put(path: String, expected: String?, body: UploadBody) =
        request(Op.PUT, path, { server.put(path, expected, body) }) {
            body.open().use { it.readNBytes((body.size / 2).toInt()) }
            throw lost()
        }

    override suspend fun delete(path: String, expected: String) =
        request(Op.DELETE, path, { server.delete(path, expected) })

    override suspend fun move(from: String, to: String, expected: String) =
        request(Op.MOVE, from, { server.move(from, to, expected) })

    private class HalfOf(whole: InputStream, private val breaks: Boolean) : InputStream() {
        private val half = whole.readBytes().let { it.copyOf(it.size / 2) }.inputStream()
        override fun read(): Int = half.read().also { if (it < 0 && breaks) throw lost() }
        override fun read(b: ByteArray, off: Int, len: Int): Int =
            half.read(b, off, len).also { if (it < 0 && breaks) throw lost() }
    }

    private companion object {
        fun lost() = ServerUnreachableException(IOException("connection lost"))
    }
}
