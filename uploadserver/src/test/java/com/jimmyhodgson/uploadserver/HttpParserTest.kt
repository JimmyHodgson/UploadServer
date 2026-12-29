/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.jimmyhodgson.uploadserver

import java.io.FilterInputStream
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class HttpParserTest {
    private fun parse(request: String): RequestHead {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1)
        return readRequestHead(request.byteInputStream(), deadline)
    }

    private fun parseLength(value: String) =
        parse("PUT /a HTTP/1.1\r\nContent-Length: $value\r\n\r\n")

    private fun assertRejected(requestLine: String) {
        assertThrows(requestLine, BadRequest::class.java) {
            parse("$requestLine\r\n\r\n")
        }
    }

    @Test
    fun parsesRequestLine() {
        val head = parse("GET / HTTP/1.1\r\n\r\n")

        assertEquals("GET", head.requestLine.method)
        assertEquals("/", head.requestLine.target)
    }

    @Test
    fun storesHeaderNamesInLowercase() {
        val head = parse("GET / HTTP/1.1\r\nHost: tv\r\n\r\n")

        assertEquals("tv", head.headers["host"])
    }

    @Test
    fun rejectsBareLineFeed() {
        assertThrows(BadRequest::class.java) {
            parse("GET / HTTP/1.1\n\n")
        }
    }

    @Test
    fun rejectsCarriageReturnInsideLine() {
        assertThrows(BadRequest::class.java) {
            parse("GET / HTTP/1.1\r\nHost: a\rb\r\n\r\n")
        }
    }

    @Test
    fun rejectsNulCharacter() {
        assertThrows(BadRequest::class.java) {
            parse("GET / HTTP/1.1\r\nHost: a\u0000b\r\n\r\n")
        }
    }

    @Test
    fun rejectsOversizedLine() {
        val path = "a".repeat(10_000)

        assertThrows(BadRequest::class.java) {
            parse("GET /$path HTTP/1.1\r\n\r\n")
        }
    }

    @Test
    fun rejectsTooManyHeaders() {
        val headers = (1..51).joinToString("") { "X-$it: a\r\n" }

        assertThrows(BadRequest::class.java) {
            parse("GET / HTTP/1.1\r\n$headers\r\n")
        }
    }

    @Test
    fun rejectsDuplicateHeader() {
        assertThrows(BadRequest::class.java) {
            parse("GET / HTTP/1.1\r\nHost: a\r\nhost: b\r\n\r\n")
        }
    }

    @Test
    fun rejectsRequestLineWithoutTarget() {
        assertThrows(BadRequest::class.java) {
            parse("GET\r\n\r\n")
        }
    }

    @Test
    fun rejectsRequestLineWithoutVersion() {
        assertThrows(BadRequest::class.java) {
            parse("GET /\r\n\r\n")
        }
    }

    @Test
    fun rejectsUnsupportedVersion() {
        assertThrows(BadRequest::class.java) {
            parse("GET / HTTP/2.0\r\n\r\n")
        }
    }

    @Test
    fun rejectsHeaderWithoutColon() {
        assertThrows(BadRequest::class.java) {
            parse("GET / HTTP/1.1\r\nHost\r\n\r\n")
        }
    }

    @Test
    fun rejectsSpaceBeforeColon() {
        assertThrows(BadRequest::class.java) {
            parse("GET / HTTP/1.1\r\nHost : a\r\n\r\n")
        }
    }

    @Test
    fun rejectsTransferEncoding() {
        assertThrows(BadRequest::class.java) {
            parse(
                "PUT /files/a HTTP/1.1\r\n" +
                    "Transfer-Encoding: chunked\r\n\r\n"
            )
        }
    }

    @Test
    fun parsesContentLength() {
        val head = parse("PUT /a HTTP/1.1\r\nContent-Length: 5\r\n\r\n")

        assertEquals(5L, head.contentLength)
    }

    @Test
    fun rejectsNegativeContentLength() {
        assertThrows(BadRequest::class.java) {
            parse("PUT /a HTTP/1.1\r\nContent-Length: -1\r\n\r\n")
        }
    }

    @Test
    fun contentLengthIsNullWhenAbsent() {
        val head = parse("GET / HTTP/1.1\r\n\r\n")

        assertNull(head.contentLength)
    }

    @Test
    fun acceptsZeroContentLength() {
        assertEquals(0L, parseLength("0").contentLength)
    }

    @Test
    fun rejectsInvalidContentLength() {
        listOf("banana", "+5", "", "99999999999999999999").forEach {
            assertThrows(it, BadRequest::class.java) { parseLength(it) }
        }
    }

    @Test
    fun rejectsPutWithoutContentLength() {
        assertThrows(BadRequest::class.java) {
            parse("PUT /files/a HTTP/1.1\r\n\r\n")
        }
    }

    @Test
    fun rejectsPostWithoutContentLength() {
        assertThrows(BadRequest::class.java) {
            parse("POST /pin HTTP/1.1\r\n\r\n")
        }
    }

    @Test
    fun rejectsInvalidMethod() {
        assertRejected("G(T / HTTP/1.1")
        assertRejected(" / HTTP/1.1")
    }

    @Test
    fun rejectsInvalidTarget() {
        assertRejected("GET files HTTP/1.1")
        assertRejected("GET http://a/ HTTP/1.1")
        assertRejected("GET  HTTP/1.1")
        assertRejected("GET /a\tb HTTP/1.1")
    }

    @Test
    fun rejectsOversizedHeaderSection() {
        val value = "a".repeat(6000)
        val headers = (1..3).joinToString("") { "X-$it: $value\r\n" }

        assertThrows(BadRequest::class.java) {
            parse("GET / HTTP/1.1\r\n$headers\r\n")
        }
    }

    @Test
    fun timesOutWhenDeadlineHasPassed() {
        val input = "GET / HTTP/1.1\r\n\r\n".byteInputStream()

        assertThrows(SocketTimeoutException::class.java) {
            readRequestHead(input, System.nanoTime() - 1)
        }
    }

    @Test
    fun timesOutOnSlowClient() {
        val bytes = "GET / HTTP/1.1\r\n\r\n".byteInputStream()
        val slow = object : FilterInputStream(bytes) {
            override fun read(): Int {
                Thread.sleep(10)
                return super.read()
            }
        }
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(50)

        assertThrows(SocketTimeoutException::class.java) {
            readRequestHead(slow, deadline)
        }
    }

    @Test
    fun rejectsTruncatedRequest() {
        assertThrows(BadRequest::class.java) {
            parse("GET / HTTP/1.1\r\n\r")
        }
    }
}
