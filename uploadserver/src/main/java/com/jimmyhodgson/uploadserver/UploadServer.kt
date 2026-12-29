package com.jimmyhodgson.uploadserver

import android.util.Log
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Tag for log messages. */
private const val LOG_TAG = "UploadServer"

/**
 * Where a running server can be reached.
 *
 * @property url address to open in a browser
 * @property certificateFingerprint SHA-256 to compare with the browser's
 */
public data class UploadSession(
    val url: String,
    val certificateFingerprint: String
)

/**
 * HTTPS server on the local network.
 *
 * @param port port to listen on
 */
public class UploadServer(private val port: Int = DEFAULT_PORT) {
    private val mutex = Mutex()
    private var server: HttpServer? = null

    /**
     * Starts the server.
     *
     * @return where the server can be reached
     * @throws IOException if there is no network or the port is taken
     * @throws java.security.GeneralSecurityException if TLS setup fails
     * @throws IllegalStateException if the server is already running
     */
    public suspend fun start(): UploadSession = mutex.withLock {
        withContext(Dispatchers.IO) {
            check(server == null) { "server already running" }
            val identity = loadTlsIdentity()
            val host = findLocalAddress()
            val http = HttpServer(
                identity.sslContext.serverSocketFactory,
                ::logError,
                port
            ) { _, _ ->
                HttpResponse(HttpStatus.OK, "Hello from the TV".toByteArray())
            }
            http.start()
            server = http
            UploadSession(
                "https://$host:${http.port}/",
                identity.fingerprint
            )
        }
    }

    /** Stops the server. Does nothing if it is not running. */
    public suspend fun stop(): Unit = mutex.withLock {
        withContext(Dispatchers.IO) {
            server?.close()
            server = null
        }
    }

    /** Values shared by all servers. */
    public companion object {
        /** Port used when none is given. */
        public const val DEFAULT_PORT: Int = 9443
    }
}

private fun logError(error: IOException) {
    Log.w(LOG_TAG, "request failed: ${error.message}")
}
