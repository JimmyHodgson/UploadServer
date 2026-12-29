package com.jimmyhodgson.uploadserver

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

private const val PAGE_PATH = "/"
private const val PIN_PATH = "/pin"
private const val FILES_PATH = "/files/"
private const val TOKEN_HEADER = "x-session-token"
private const val HTML = "text/html; charset=utf-8"
private const val MAX_PIN_BODY = 16
private const val BUFFER_BYTES = 64 * 1024
private const val PROGRESS_STEP_BYTES = 256 * 1024
private const val PARTIAL_PREFIX = ".upload-"
private const val PARTIAL_SUFFIX = ".part"

/**
 * Answers the requests of the upload page.
 *
 * @param config where and what to accept
 * @param auth PIN and token checks
 * @param page HTML of the upload page
 * @param onEvent told about upload activity
 */
internal class UploadRouter(
    private val config: UploadConfig,
    private val auth: PinAuth,
    private val page: ByteArray,
    private val onEvent: (UploadEvent) -> Unit
) {
    /**
     * @param head the request head
     * @param body the unread request body
     * @return the response to send
     * @throws IOException if receiving or saving a file fails
     */
    fun handle(head: RequestHead, body: InputStream): HttpResponse {
        val method = head.requestLine.method
        val target = head.requestLine.target
        return when {
            method == "GET" && target == PAGE_PATH ->
                HttpResponse(HttpStatus.OK, page, HTML)

            method == "POST" && target == PIN_PATH -> submitPin(head, body)

            method == "PUT" && target.startsWith(FILES_PATH) ->
                upload(head, target.removePrefix(FILES_PATH), body)

            else -> HttpResponse(HttpStatus.NOT_FOUND)
        }
    }

    private fun submitPin(head: RequestHead, body: InputStream): HttpResponse {
        if ((head.contentLength ?: 0L) > MAX_PIN_BODY) {
            return HttpResponse(HttpStatus.BAD_REQUEST)
        }
        return when (val result = auth.submit(String(body.readBytes()))) {
            is PinResult.Accepted ->
                HttpResponse(HttpStatus.OK, result.token.toByteArray())

            PinResult.Wrong -> HttpResponse(HttpStatus.UNAUTHORIZED)

            PinResult.Locked -> HttpResponse(HttpStatus.TOO_MANY_REQUESTS)
        }
    }

    private fun upload(
        head: RequestHead,
        encodedName: String,
        body: InputStream
    ): HttpResponse {
        val name = sanitizeFileName(encodedName)
        val length = head.contentLength ?: 0L
        val refusal = when {
            !auth.isValid(head.headers[TOKEN_HEADER]) ->
                HttpStatus.UNAUTHORIZED

            name == null -> HttpStatus.BAD_REQUEST

            !isAllowed(name) -> HttpStatus.UNSUPPORTED_MEDIA_TYPE

            length > (config.maxFileBytes ?: Long.MAX_VALUE) ->
                HttpStatus.CONTENT_TOO_LARGE

            length > config.destination.usableSpace ->
                HttpStatus.INSUFFICIENT_STORAGE

            else -> null
        }
        return refusal?.let { HttpResponse(it) }
            ?: store(checkNotNull(name), length, body)
    }

    private fun isAllowed(name: String): Boolean {
        val extension = name.substringAfterLast('.', "")
        return config.allowedExtensions
            ?.any { it.equals(extension, ignoreCase = true) }
            ?: true
    }

    private fun store(
        name: String,
        length: Long,
        body: InputStream
    ): HttpResponse {
        val partial = File.createTempFile(
            PARTIAL_PREFIX,
            PARTIAL_SUFFIX,
            config.destination
        )
        try {
            partial.outputStream().use { copy(body, it, name, length) }
            onEvent(UploadEvent.Completed(moveIntoPlace(partial, name)))
        } catch (e: IOException) {
            onEvent(UploadEvent.Failed(name, e.message.orEmpty()))
            throw e
        } finally {
            // Does nothing once the file has been renamed.
            partial.delete()
        }
        return HttpResponse(HttpStatus.OK)
    }

    private fun copy(
        body: InputStream,
        output: OutputStream,
        name: String,
        total: Long
    ) {
        val buffer = ByteArray(BUFFER_BYTES)
        var received = 0L
        var reported = 0L
        generateSequence { body.read(buffer).takeIf { it >= 0 } }
            .forEach { count ->
                output.write(buffer, 0, count)
                received += count
                val step = received - reported >= PROGRESS_STEP_BYTES
                if (step || received == total) {
                    reported = received
                    onEvent(UploadEvent.Progress(name, received, total))
                }
            }
    }

    // Synchronized so two uploads cannot pick the same name.
    @Synchronized
    private fun moveIntoPlace(partial: File, name: String): File {
        val target = unusedFile(config.destination, name)
        if (!partial.renameTo(target)) throw IOException("cannot save file")
        return target
    }
}
