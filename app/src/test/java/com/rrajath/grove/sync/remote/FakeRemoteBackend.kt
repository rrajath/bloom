package com.rrajath.grove.sync.remote

import java.io.ByteArrayInputStream
import java.io.InputStream

/**
 * A server folder in memory. Revisions count up per write, so they say nothing about content or
 * time. [honorsExpected] false is a server that ignores `If-Match`; [refusesMoves] one without
 * MOVE; [namesRevisionOnPut] false one whose upload answer has no ETag.
 *
 * [before] and [after] run around every request and are where a test plays the other client:
 * change the server through [put], or the device's files, at an exact point of a pass.
 */
class FakeRemoteBackend(
    var honorsExpected: Boolean = true,
    var refusesMoves: Boolean = false,
    var namesRevisionOnPut: Boolean = true,
    var keepsRevisionOnMove: Boolean = false,
    /** A server on a filesystem that ignores case: asking for `a.org` finds `A.org`. */
    var ignoresCase: Boolean = false,
    /** Set for a server with no ETags: revisions are then `mtime:size` by this clock. */
    var clock: (() -> Long)? = null,
    /** When every file was changed, as an HTTP date. */
    var modified: String? = null,
) : RemoteBackend {

    enum class Op { LIST, STAT, GET, PUT, DELETE, MOVE }

    private class Stored(val bytes: ByteArray, val revision: String)

    private val files = sortedMapOf<String, Stored>()
    private var counter = 0

    var before: suspend (Op, String) -> Unit = { _, _ -> }
    var after: suspend (Op, String) -> Unit = { _, _ -> }

    /** Requests that changed or tried to change something, in order. */
    val writes = mutableListOf<Pair<Op, String>>()
    val gets = mutableListOf<String>()

    // The other client's side.
    fun put(path: String, text: String) = put(path, text.toByteArray())

    fun put(path: String, bytes: ByteArray) {
        files[path] = Stored(bytes, clock?.let { "${it()}:${bytes.size}" } ?: "r${++counter}")
    }

    fun remove(path: String) {
        files.remove(path)
    }

    /** The name the file asked for as [path] is stored under. */
    private fun stored(path: String): String =
        if (ignoresCase) files.keys.firstOrNull { it.equals(path, ignoreCase = true) } ?: path else path

    /** A new revision for the same bytes, as after a server migration. */
    fun touch(path: String) = put(path, text(path)!!)

    fun text(path: String): String? = files[path]?.bytes?.decodeToString()
    fun bytes(path: String): ByteArray? = files[path]?.bytes
    fun revision(path: String): String? = files[stored(path)]?.revision
    fun contents(): Map<String, String> = files.mapValues { it.value.bytes.decodeToString() }

    // The client Bloom talks to.
    private suspend fun <T> request(op: Op, path: String, answer: suspend () -> T): T {
        before(op, path)
        return answer().also { after(op, path) }
    }

    override suspend fun listFolder(dir: String): List<RemoteEntry> = request(Op.LIST, dir) {
        val prefix = if (dir.isEmpty()) "" else "$dir/"
        files.keys.filter { it.startsWith(prefix) }
            .map { prefix + it.removePrefix(prefix).substringBefore('/') }
            .distinct()
            .map { entry(it)!! }
    }

    override suspend fun stat(path: String): RemoteEntry? = request(Op.STAT, path) { entry(path) }

    override suspend fun <T> get(path: String, read: (InputStream) -> T): T = request(Op.GET, path) {
        gets += path
        read(ByteArrayInputStream((files[stored(path)] ?: throw RemoteFileException("Not found: $path")).bytes))
    }

    override suspend fun put(path: String, expected: String?, body: UploadBody): String? = request(Op.PUT, path) {
        writes += Op.PUT to path
        check(path, expected)
        put(stored(path), body.open().use { it.readBytes() })
        revision(path).takeIf { namesRevisionOnPut }
    }

    override suspend fun delete(path: String, expected: String) = request(Op.DELETE, path) {
        writes += Op.DELETE to path
        if (stored(path) in files) check(path, expected)
        remove(stored(path))
    }

    override suspend fun move(from: String, to: String, expected: String): Boolean = request(Op.MOVE, from) {
        writes += Op.MOVE to from
        if (refusesMoves) return@request false
        check(from, expected)
        val moved = files.remove(stored(from))!!
        files[to] = Stored(moved.bytes, if (keepsRevisionOnMove) moved.revision else "r${++counter}")
        true
    }

    private fun check(path: String, expected: String?) {
        if (honorsExpected && revision(path) != expected) throw StaleRevisionException(path)
    }

    private fun entry(path: String): RemoteEntry? =
        files[stored(path)]?.let { RemoteEntry(path, isDir = false, it.revision, it.bytes.size.toLong(), modified) }
            ?: RemoteEntry(path, isDir = true, "", 0).takeIf { files.keys.any { f -> f.startsWith("$path/") } }
}
