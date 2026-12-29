/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.jimmyhodgson.uploadserver

import android.annotation.SuppressLint
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Target of the upload page. */
private const val PAGE_PATH = "/"

/** Target that PIN guesses are sent to. */
private const val PIN_PATH = "/pin"

/** Start of every upload target. */
private const val FILES_PATH = "/files/"

/** Header carrying the session token. */
private const val TOKEN_HEADER = "x-session-token"

/** Content type of the upload page. */
private const val HTML = "text/html; charset=utf-8"

/** Largest accepted PIN request body. */
private const val MAX_PIN_BODY = 16

/** Size of the buffer used to copy files. */
private const val BUFFER_BYTES = 64 * 1024

/** Bytes between progress events. */
private const val PROGRESS_STEP_BYTES = 256 * 1024

/** Start of the name of a file still being received. */
private const val PARTIAL_PREFIX = ".upload-"

/** End of the name of a file still being received. */
private const val PARTIAL_SUFFIX = ".part"

/** Target of the app's own styles. */
private const val CSS_PATH = "/custom.css"

/** Content type of [CSS_PATH]. */
private const val CSS = "text/css; charset=utf-8"

/**
 * Answers the requests of the upload page.
 *
 * @param config where and what to accept
 * @param auth PIN and token checks
 * @param page HTML of the upload page
 * @param tracker told when the server is busy
 * @param onEvent told about upload activity
 */
internal class UploadRouter(
    private val config: UploadConfig,
    private val auth: PinAuth,
    private val page: ByteArray,
    private val tracker: ActivityTracker = ActivityTracker(),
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
        return when (method) {
            "GET" if target == PAGE_PATH ->
                HttpResponse(HttpStatus.OK, page, HTML)

            "POST" if target == PIN_PATH -> submitPin(head, body)
            "PUT" if target.startsWith(FILES_PATH) ->
                upload(head, target.removePrefix(FILES_PATH), body)

            "GET" if target == CSS_PATH -> HttpResponse(
                HttpStatus.OK,
                config.customCss.orEmpty().toByteArray(),
                CSS
            )

            else -> HttpResponse(HttpStatus.NOT_FOUND)
        }
    }

    /**
     * Answers a PIN guess.
     *
     * @param head the request head
     * @param body the guess
     * @return the session token, or the reason for refusing
     * @throws IOException if the body cannot be read
     */
    private fun submitPin(head: RequestHead, body: InputStream): HttpResponse {
        if ((head.contentLength ?: 0L) > MAX_PIN_BODY) {
            return HttpResponse(HttpStatus.BAD_REQUEST)
        }
        return when (val result = auth.submit(String(body.readBytes()))) {
            is PinResult.Accepted -> {
                tracker.touch()
                HttpResponse(HttpStatus.OK, result.token.toByteArray())
            }

            PinResult.Wrong -> HttpResponse(HttpStatus.UNAUTHORIZED)

            PinResult.Locked -> HttpResponse(HttpStatus.TOO_MANY_REQUESTS)
        }
    }

    /**
     * Checks an upload before reading any of it, then saves it.
     *
     * @param head the request head
     * @param encodedName percent-encoded file name from the target
     * @param body contents of the file
     * @return the outcome
     * @throws IOException if receiving or saving the file fails
     */
    // Lint suggests StorageManager, which needs API 26 and a Context. This is
    // only an early refusal: a write that fails is still cleaned up.
    @SuppressLint("UsableSpace")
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
            ?: tracker.track { store(checkNotNull(name), length, body) }
    }

    /**
     * @param name safe file name
     * @return whether its extension is accepted, ignoring case
     */
    private fun isAllowed(name: String): Boolean {
        val extension = name.substringAfterLast('.', "")
        return config.allowedExtensions
            ?.any { it.equals(extension, ignoreCase = true) }
            ?: true
    }

    /**
     * Saves a body to a temporary file and renames it once complete. The
     * temporary file is removed if anything fails.
     *
     * @param name safe file name
     * @param length declared size of the file
     * @param body contents of the file
     * @return a successful response
     * @throws IOException if receiving or saving the file fails
     */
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

    /**
     * Copies a body to a file, reporting progress along the way.
     *
     * @param body contents of the file
     * @param output file being written
     * @param name safe file name, used in events
     * @param total declared size of the file
     * @throws IOException if reading or writing fails
     */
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

    /**
     * Renames a finished upload. Synchronized so that two uploads cannot pick
     * the same name.
     *
     * @param partial the complete temporary file
     * @param name preferred safe file name
     * @return the saved file
     * @throws IOException if the file cannot be renamed
     */
    @Synchronized
    private fun moveIntoPlace(partial: File, name: String): File {
        val target = unusedFile(config.destination, name)
        if (!partial.renameTo(target)) throw IOException("cannot save file")
        return target
    }
}
