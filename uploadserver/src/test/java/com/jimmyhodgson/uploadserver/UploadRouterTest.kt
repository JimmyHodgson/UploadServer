/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.jimmyhodgson.uploadserver

import java.io.EOFException
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UploadRouterTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val auth = PinAuth()
    private val router by lazy {
        val config = UploadConfig(folder.root, maxFileBytes = 10)
        UploadRouter(config, auth, ByteArray(0)) {}
    }

    private fun send(
        method: String,
        target: String,
        body: String,
        token: String = "",
        length: Long = body.length.toLong()
    ): HttpResponse {
        val line = RequestLine(method, target, "HTTP/1.1")
        val headers = mapOf("x-session-token" to token)
        return router.handle(
            RequestHead(line, length, headers),
            BodyStream(body.byteInputStream(), length)
        )
    }

    private fun token() = send("POST", "/pin", auth.pin).body.decodeToString()

    private fun files() = folder.root.list().orEmpty().sorted().toTypedArray()

    @Test
    fun locksAfterFiveWrongPins() {
        repeat(5) { send("POST", "/pin", "wrong") }

        val response = send("POST", "/pin", auth.pin)

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, response.status)
    }

    @Test
    fun requiresToken() {
        val response = send("PUT", "/files/a.txt", "hi")

        assertEquals(HttpStatus.UNAUTHORIZED, response.status)
        assertArrayEquals(emptyArray(), files())
    }

    @Test
    fun renamesDuplicates() {
        val token = token()

        repeat(2) { send("PUT", "/files/a.txt", "hi", token) }

        assertArrayEquals(arrayOf("a (1).txt", "a.txt"), files())
    }

    @Test
    fun rejectsPathTraversal() {
        val response = send("PUT", "/files/..%2Fa", "hi", token())

        assertEquals(HttpStatus.BAD_REQUEST, response.status)
    }

    @Test
    fun rejectsOversizedFile() {
        val response = send("PUT", "/files/a", "x".repeat(11), token())

        assertEquals(HttpStatus.CONTENT_TOO_LARGE, response.status)
    }

    @Test
    fun removesPartialFile() {
        val token = token()

        assertThrows(EOFException::class.java) {
            send("PUT", "/files/a", "hi", token, length = 5)
        }
        assertArrayEquals(emptyArray(), files())
    }

    @Test
    fun acceptsAllowedExtensionInAnyCase() {
        val response = putRestricted("photo.JPG")

        assertEquals(HttpStatus.OK, response.status)
        assertArrayEquals(arrayOf("photo.JPG"), files())
    }

    @Test
    fun rejectsOtherExtensions() {
        listOf("a.txt", "jpg", "a.jpg.exe").forEach {
            val response = putRestricted(it)

            assertEquals(HttpStatus.UNSUPPORTED_MEDIA_TYPE, response.status)
        }
        assertArrayEquals(emptyArray(), files())
    }

    @Test
    fun keepsBothSimultaneousUploadsOfOneName() {
        val token = token()
        // Neither upload can finish until both have started.
        val bothStarted = CyclicBarrier(2)
        val pool = Executors.newFixedThreadPool(2)

        val uploads = listOf("one", "two").map { content ->
            pool.submit<HttpResponse> {
                val body = waitingBody(content, bothStarted)
                router.handle(head("/files/a.txt", 3, token), body)
            }
        }
        val statuses = uploads.map { it.get(5, TimeUnit.SECONDS).status }
        pool.shutdown()

        assertEquals(listOf(HttpStatus.OK, HttpStatus.OK), statuses)
        assertArrayEquals(arrayOf("a (1).txt", "a.txt"), files())
        val contents = files().map { File(folder.root, it).readText() }
        assertEquals(setOf("one", "two"), contents.toSet())
    }

    private fun head(target: String, length: Long, token: String) = RequestHead(
        RequestLine("PUT", target, "HTTP/1.1"),
        length,
        mapOf("x-session-token" to token)
    )

    private fun putRestricted(name: String): HttpResponse {
        val config = UploadConfig(folder.root, allowedExtensions = setOf("jpg"))
        val restricted = UploadRouter(config, auth, ByteArray(0)) {}
        val head = head("/files/$name", 2, token())
        return restricted.handle(head, BodyStream("hi".byteInputStream(), 2))
    }

    private fun waitingBody(
        content: String,
        barrier: CyclicBarrier
    ): InputStream {
        val source = object : FilterInputStream(content.byteInputStream()) {
            private var waited = false

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (!waited) {
                    waited = true
                    barrier.await(5, TimeUnit.SECONDS)
                }
                return super.read(b, off, len)
            }
        }
        return BodyStream(source, content.length.toLong())
    }

    @Test
    fun servesCustomCss() {
        val config = UploadConfig(folder.root, customCss = "a {}")
        val styled = UploadRouter(config, auth, ByteArray(0)) {}
        val line = RequestLine("GET", "/custom.css", "HTTP/1.1")

        val response = styled.handle(
            RequestHead(line, null, emptyMap()),
            BodyStream("".byteInputStream(), 0)
        )

        assertEquals("a {}", response.body.decodeToString())
    }
}
