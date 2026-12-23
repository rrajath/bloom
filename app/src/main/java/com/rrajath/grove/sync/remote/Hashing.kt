package com.rrajath.grove.sync.remote

import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

private const val BUFFER_BYTES = 64 * 1024

private fun MessageDigest.hex(): String = digest().joinToString("") { "%02x".format(it) }

/** SHA-256 of everything left in this stream, copied to [out] on the way when given. */
internal fun InputStream.sha256(out: OutputStream? = null): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(BUFFER_BYTES)
    while (true) {
        val n = read(buffer)
        if (n < 0) return digest.hex()
        digest.update(buffer, 0, n)
        out?.write(buffer, 0, n)
    }
}

/**
 * The bytes of one upload. A client may [open] it more than once (to resend after a sign-in
 * challenge). Exactly [size] bytes are served, so [sentHash] describes what was sent even when
 * the file is edited meanwhile: a longer file is cut at [size], a shorter one fails the read.
 */
class UploadBody(val size: Long, private val source: () -> InputStream) {
    private var last: Sized? = null

    fun open(): InputStream = Sized(source()).also { last = it }

    /** Hash of the bytes read from the latest [open], or null if they weren't all read. */
    internal fun sentHash(): String? = last?.takeIf { it.left == 0L }?.hash

    private inner class Sized(private val inner: InputStream) : InputStream() {
        private val digest = MessageDigest.getInstance("SHA-256")
        var left = size
            private set
        val hash: String by lazy { digest.hex() }

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (left == 0L) return -1
            val n = inner.read(b, off, minOf(len.toLong(), left).toInt())
            if (n < 0) throw LocalFileException("The file got shorter while uploading")
            digest.update(b, off, n)
            left -= n
            return n
        }

        override fun close() = inner.close()
    }
}
