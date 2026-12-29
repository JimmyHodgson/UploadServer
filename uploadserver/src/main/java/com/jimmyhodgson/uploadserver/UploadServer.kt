package com.jimmyhodgson.uploadserver

import android.util.Log
import java.io.IOException
import java.net.BindException
import javax.net.ServerSocketFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val LOG_TAG = "UploadServer"
private const val ANY_PORT = 0
private const val EVENT_BUFFER = 256
private const val PAGE_RESOURCE =
    "/com/jimmyhodgson/uploadserver/upload.html"

/**
 * HTTPS upload server on the local network.
 *
 * @param config where and what to accept
 */
public class UploadServer(private val config: UploadConfig) {
    private val mutex = Mutex()
    private var server: HttpServer? = null
    private val mutableEvents = MutableSharedFlow<UploadEvent>(
        extraBufferCapacity = EVENT_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    /** Upload activity. Collect before [start] to see everything. */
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
            val identity = loadTlsIdentity()
            val host = findLocalAddress()
            val auth = PinAuth()
            val router = UploadRouter(config, auth, loadPage()) {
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
            server?.close()
            server = null
        }
    }
}

private fun startHttpServer(
    factory: ServerSocketFactory,
    port: Int,
    router: UploadRouter
): HttpServer =
    HttpServer(factory, ::logError, port, router::handle).apply { start() }

private fun loadPage(): ByteArray {
    val stream = UploadServer::class.java.getResourceAsStream(PAGE_RESOURCE)
    return checkNotNull(stream) { "upload page missing" }
        .use { it.readBytes() }
}

private fun logError(error: IOException) {
    Log.w(LOG_TAG, "request failed: ${error.message}")
}
