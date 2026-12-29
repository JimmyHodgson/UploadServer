/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.jimmyhodgson.uploadserver

import java.io.IOException
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ServerSocketFactory
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HttpServerTest {
    private val errors = CopyOnWriteArrayList<IOException>()
    private val server = HttpServer(
        ServerSocketFactory.getDefault(),
        errors::add
    ) { _, _ -> HttpResponse(HttpStatus.OK, "hello".toByteArray()) }

    @Before
    fun startServer() = server.start()

    @After
    fun stopServer() = server.close()

    @Test
    fun respondsWithHandlerResult() {
        val response = send("GET / HTTP/1.1\r\n\r\n")

        assertTrue(response.startsWith("HTTP/1.1 200 OK\r\n"))
        assertTrue(response.endsWith("\r\n\r\nhello"))
    }

    @Test
    fun rejectsMalformedRequest() {
        val response = send("BAD\r\n")

        assertTrue(response.startsWith("HTTP/1.1 400 Bad Request\r\n"))
        assertTrue(errors.single() is BadRequest)
    }

    @Test
    fun servesMoreThanOneConnection() {
        repeat(2) {
            assertTrue(send("GET / HTTP/1.1\r\n\r\n").endsWith("hello"))
        }
    }

    @Test
    fun refusesConnectionsAfterClose() {
        val port = server.port

        server.close()

        assertThrows(IOException::class.java) { Socket("localhost", port) }
    }

    private fun send(request: String): String =
        Socket("localhost", server.port).use { socket ->
            socket.soTimeout = 2000
            socket.getOutputStream().write(request.toByteArray())
            socket.getInputStream().bufferedReader().readText()
        }
}
