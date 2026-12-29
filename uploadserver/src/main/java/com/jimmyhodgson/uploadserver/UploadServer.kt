/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.jimmyhodgson.uploadserver

import android.util.Log
import java.io.IOException
import java.net.BindException
import java.net.InetAddress
import javax.net.ServerSocketFactory
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Tag for log messages. */
private const val LOG_TAG = "UploadServer"

/** Lets the system pick a free port. */
private const val ANY_PORT = 0

/** Events held for a slow collector before the oldest is dropped. */
private const val EVENT_BUFFER = 256

/** Location of the upload page. */
private const val PAGE_RESOURCE =
    "/com/jimmyhodgson/uploadserver/upload.html"

/**
 * HTTPS upload server on the local network.
 *
 * Call [start], show the returned [UploadSession] to the user, and call
 * [stop] when done. Both may be called from the main thread. A stopped server
 * can be started again and gets a new PIN.
 *
 * @param config where and what to accept
 */
public class UploadServer(private val config: UploadConfig) {
    /** Stops [start] and [stop] from overlapping. */
    private val mutex = Mutex()

    /** The running server, or `null` when stopped. */
    private var server: HttpServer? = null

    /** Source of [events]. */
    private val mutableEvents = MutableSharedFlow<UploadEvent>(
        extraBufferCapacity = EVENT_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    /** Runs the idle check. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Stops the running server once it is idle. */
    private var idleJob: Job? = null

    /**
     * Upload activity. Events are not replayed, so collect before [start].
     * A collector that falls far behind loses the oldest events.
     */
    public val events: Flow<UploadEvent> = mutableEvents.asSharedFlow()

    /**
     * Starts the server with a new PIN.
     *
     * @return where the server can be reached
     * @throws IOException if there is no network or storage
     * @throws java.security.GeneralSecurityException if TLS setup fails
     * @throws IllegalStateException if the server is already running
     */
    public suspend fun start(): UploadSession = mutex.withLock {
        withContext(Dispatchers.IO) {
            check(server == null) { "server already running" }
            config.destination.mkdirs()
            if (!config.destination.isDirectory) {
                throw IOException("cannot create upload directory")
            }
            val host = findLocalAddress()
            val identity = loadTlsIdentity(InetAddress.getByName(host))
            val auth = PinAuth()
            val tracker = ActivityTracker()
            val router = UploadRouter(config, auth, loadPage(), tracker) {
                mutableEvents.tryEmit(it)
            }
            val factory = identity.sslContext.serverSocketFactory
            val http = try {
                startHttpServer(factory, config.port, router)
            } catch (e: BindException) {
                logError(e)
                startHttpServer(factory, ANY_PORT, router)
            }
            server = http
            idleJob = config.idleTimeout?.let { timeout ->
                scope.launch { stopWhenIdle(http, tracker, timeout) }
            }
            UploadSession(
                "https://$host:${http.port}/",
                auth.pin,
                identity.fingerprint
            )
        }
    }

    /** Stops the server. Does nothing if it is not running. */
    public suspend fun stop(): Unit = mutex.withLock {
        withContext(Dispatchers.IO) {
            idleJob?.cancel()
            closeServer()
        }
    }

    /** Waits for [http] to be idle, then stops it. */
    private suspend fun stopWhenIdle(
        http: HttpServer,
        tracker: ActivityTracker,
        timeout: Duration
    ) {
        while (tracker.idleTime() < timeout) {
            delay(timeout - tracker.idleTime())
        }
        mutex.withLock {
            // It may have been stopped or restarted while we waited.
            if (server === http) {
                closeServer()
                mutableEvents.tryEmit(UploadEvent.IdleStopped)
            }
        }
    }

    /** Closes the server. The caller must hold [mutex]. */
    private fun closeServer() {
        server?.close()
        server = null
    }
}

/**
 * Creates a server for [router] and starts it.
 *
 * @param factory creates the TLS listening socket
 * @param port port to listen on, or [ANY_PORT]
 * @param router answers the requests
 * @return the running server
 * @throws IOException if the port cannot be opened
 */
private fun startHttpServer(
    factory: ServerSocketFactory,
    port: Int,
    router: UploadRouter
): HttpServer =
    HttpServer(factory, ::logError, port, router::handle).apply { start() }

/**
 * @return the upload page bundled with the library
 * @throws IllegalStateException if the page is missing
 */
private fun loadPage(): ByteArray {
    val stream = UploadServer::class.java.getResourceAsStream(PAGE_RESOURCE)
    return checkNotNull(stream) { "upload page missing" }
        .use { it.readBytes() }
}

/**
 * Logs a failed request. Only the error message is written.
 *
 * @param error what went wrong
 */
private fun logError(error: IOException) {
    Log.w(LOG_TAG, "request failed: ${error.message}")
}
