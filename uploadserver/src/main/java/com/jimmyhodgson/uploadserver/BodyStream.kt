package com.jimmyhodgson.uploadserver

import java.io.EOFException
import java.io.InputStream

/** Size of the buffer used to throw away unread bytes. */
private const val DISCARD_BUFFER_BYTES = 8192

/** Most bytes read after a request has been answered. */
private const val MAX_DISCARD_BYTES = 64L * 1024 * 1024

/**
 * A request body of a known length.
 *
 * @param source connection positioned at the start of the body
 * @param length declared size of the body
 */
internal class BodyStream(private val source: InputStream, length: Long) :
    InputStream() {
    private var remaining = length

    override fun read(): Int {
        val single = ByteArray(1)
        return if (read(single, 0, 1) == -1) {
            -1
        } else {
            single[0].toUByte().toInt()
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (remaining == 0L) return -1
        val wanted = minOf(length.toLong(), remaining).toInt()
        val count = source.read(buffer, offset, wanted)
        if (count == -1) throw EOFException("request body ended early")
        remaining -= count
        return count
    }

    /**
     * Reads what is left, so closing does not reset the connection before
     * the client has the response.
     */
    fun discardRest() {
        val buffer = ByteArray(DISCARD_BUFFER_BYTES)
        var budget = MAX_DISCARD_BYTES
        while (remaining > 0 && budget > 0) {
            budget -= read(buffer)
        }
    }
}
