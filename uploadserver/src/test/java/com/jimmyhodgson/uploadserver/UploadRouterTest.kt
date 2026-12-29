package com.jimmyhodgson.uploadserver

import java.io.EOFException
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
