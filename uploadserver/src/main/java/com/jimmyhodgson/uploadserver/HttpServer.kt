/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.jimmyhodgson.uploadserver

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ServerSocketFactory
import javax.net.ssl.SSLServerSocket
import kotlin.concurrent.thread

/** Largest number of connections served at once. */
private const val MAX_CONNECTIONS = 8

/** Longest wait for any single read from a client. */
private const val READ_TIMEOUT_MILLIS = 15_000

/** Longest time a client has to send a request head. */
private val HEADER_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(10)

/** TLS versions the server accepts. */
private val TLS_PROTOCOLS = setOf("TLSv1.2", "TLSv1.3")

/** Produces a response from a request head and its unread body. */
internal typealias RequestHandler = (RequestHead, InputStream) -> HttpResponse

/**
 * A small HTTP server that serves one request per connection.
 *
 * An instance can be started only once.
 *
 * @param socketFactory creates the listening socket, plain or TLS
 * @param onError told about every failed request or connection
 * @param requestedPort port to listen on, or 0 to pick a free one
 * @param handler answers each valid request
 */
internal class HttpServer(
    private val socketFactory: ServerSocketFactory,
    private val onError: (IOException) -> Unit,
    private val requestedPort: Int = 0,
    private val handler: RequestHandler
) : Closeable {
    /** Threads that serve connections. */
    private val workers = Executors.newFixedThreadPool(MAX_CONNECTIONS)

    /** Connections being served. */
    private val clients = ConcurrentHashMap.newKeySet<Socket>()

    /** Listening socket, set by [start]. */
    private var serverSocket: ServerSocket? = null

    /** Thread that accepts connections. */
    private var acceptThread: Thread? = null

    /** Port being listened on. Only available after [start]. */
    val port: Int
        get() = checkNotNull(serverSocket) { "server not started" }.localPort

    /**
     * Starts listening and returns without blocking.
     *
     * @throws IOException if the port cannot be opened
     */
    @Synchronized
    fun start() {
        check(serverSocket == null) { "server already started" }
        val server = socketFactory.createServerSocket(requestedPort)
        (server as? SSLServerSocket)?.restrictProtocols()
        serverSocket = server
        acceptThread = thread { acceptConnections(server) }
    }

    /** Stops listening and drops any open connections. */
    override fun close() {
        synchronized(this) {
            serverSocket?.close()
            clients.forEach { it.close() }
            workers.shutdown()
        }
        // Outside the lock, because the accept thread may be waiting for it.
        acceptThread?.join()
    }

    /**
     * Accepts connections until the listening socket is closed.
     *
     * @param server the listening socket
     */
    private fun acceptConnections(server: ServerSocket) {
        try {
            while (!server.isClosed) {
                dispatch(server, server.accept())
            }
        } catch (e: IOException) {
            // Closing the socket is how the loop is normally stopped.
            if (!server.isClosed) onError(e)
        }
    }

    /**
     * Hands a connection to a worker. It is closed at once if the server is
     * closing or already serving [MAX_CONNECTIONS].
     *
     * @param server the listening socket
     * @param client the accepted connection
     */
    @Synchronized
    private fun dispatch(server: ServerSocket, client: Socket) {
        if (server.isClosed || clients.size >= MAX_CONNECTIONS) {
            client.close()
        } else {
            clients.add(client)
            workers.execute {
                try {
                    serve(client)
                } finally {
                    clients.remove(client)
                }
            }
        }
    }

    /**
     * Serves one connection, then closes it. Failures go to [onError].
     *
     * @param client the accepted connection
     */
    private fun serve(client: Socket) {
        try {
            client.use(::exchange)
        } catch (e: IOException) {
            onError(e)
        }
    }

    /**
     * Reads one request and writes its response.
     *
     * @param client the accepted connection
     * @throws IOException if the connection or the handler fails
     */
    private fun exchange(client: Socket) {
        client.soTimeout = READ_TIMEOUT_MILLIS
        val input = client.getInputStream()
        var body: BodyStream? = null
        val response = try {
            val deadline = System.nanoTime() + HEADER_TIMEOUT_NANOS
            val head = readRequestHead(input, deadline)
            val stream = BodyStream(input, head.contentLength ?: 0L)
            body = stream
            handler(head, stream)
        } catch (e: BadRequest) {
            onError(e)
            HttpResponse(HttpStatus.BAD_REQUEST)
        } catch (e: SocketTimeoutException) {
            onError(e)
            HttpResponse(HttpStatus.REQUEST_TIMEOUT)
        }
        response.writeTo(client.getOutputStream())
        body?.discardRest()
    }
}

/** Turns off every protocol that is not in [TLS_PROTOCOLS]. */
private fun SSLServerSocket.restrictProtocols() {
    enabledProtocols = supportedProtocols
        .filter { it in TLS_PROTOCOLS }
        .toTypedArray()
}
