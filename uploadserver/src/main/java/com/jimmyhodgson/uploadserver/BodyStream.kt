/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.jimmyhodgson.uploadserver

import java.io.EOFException
import java.io.InputStream
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/** Size of the buffer used to throw away unread bytes. */
private const val DISCARD_BUFFER_BYTES = 8192

/** Most bytes read after a request has been answered. */
private const val MAX_DISCARD_BYTES = 64L * 1024 * 1024

/** Period over which the transfer rate is measured. */
private val RATE_WINDOW_NANOS = TimeUnit.SECONDS.toNanos(30)

/** Fewest bytes a client must send in each period. */
private const val MIN_BYTES_PER_WINDOW = 256L * 1024

/**
 * A request body of a known length.
 *
 * @param source connection positioned at the start of the body
 * @param length declared size of the body
 * @param nanoTime clock in nanoseconds, used to measure the transfer rate
 */
internal class BodyStream(
    private val source: InputStream,
    length: Long,
    private val nanoTime: () -> Long = System::nanoTime
) : InputStream() {
    private var remaining = length
    private var windowStart = nanoTime()
    private var windowBytes = 0L

    /**
     * Reads one byte of the body.
     *
     * @return the byte, or -1 once the whole body has been read
     * @throws EOFException if the connection ends before the body does
     */
    override fun read(): Int {
        val single = ByteArray(1)
        return if (read(single, 0, 1) == -1) {
            -1
        } else {
            single[0].toUByte().toInt()
        }
    }

    /**
     * Reads up to [length] bytes, never going past the end of the body.
     *
     * @param buffer destination of the bytes
     * @param offset position in [buffer] to start writing at
     * @param length most bytes to read
     * @return bytes read, or -1 once the whole body has been read
     * @throws EOFException if the connection ends before the body does
     */
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (remaining == 0L) return -1
        val wanted = minOf(length.toLong(), remaining).toInt()
        val count = source.read(buffer, offset, wanted)
        if (count == -1) throw EOFException("request body ended early")
        remaining -= count
        checkRate(count)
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

    private fun checkRate(count: Int) {
        windowBytes += count
        if (nanoTime() - windowStart < RATE_WINDOW_NANOS) return
        if (windowBytes < MIN_BYTES_PER_WINDOW && remaining > 0) {
            throw SocketTimeoutException("request body too slow")
        }
        windowStart = nanoTime()
        windowBytes = 0
    }
}
