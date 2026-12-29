/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.jimmyhodgson.uploadserver

import java.io.OutputStream

/** Line ending used by HTTP. */
private const val CRLF = "\r\n"

/** Content type used when none is given. */
private const val PLAIN_TEXT = "text/plain; charset=utf-8"

/**
 * Status of a response.
 *
 * @property line status code and reason phrase, as sent to the client
 */
internal enum class HttpStatus(val line: String) {
    /** The request succeeded. */
    OK("200 OK"),

    /** The request was malformed or not supported. */
    BAD_REQUEST("400 Bad Request"),

    /** The PIN or session token was wrong. */
    UNAUTHORIZED("401 Unauthorized"),

    /** No route matches the request. */
    NOT_FOUND("404 Not Found"),

    /** The client took too long to send the request. */
    REQUEST_TIMEOUT("408 Request Timeout"),

    /** The file is over the configured size limit. */
    CONTENT_TOO_LARGE("413 Content Too Large"),

    /** The file extension is not allowed. */
    UNSUPPORTED_MEDIA_TYPE("415 Unsupported Media Type"),

    /** The PIN is locked after too many guesses. */
    TOO_MANY_REQUESTS("429 Too Many Requests"),

    /** The device does not have room for the file. */
    INSUFFICIENT_STORAGE("507 Insufficient Storage")
}

/**
 * A response to send to the client.
 *
 * @property status outcome of the request
 * @property body bytes of the response body
 * @property contentType media type of [body]
 */
internal class HttpResponse(
    val status: HttpStatus,
    val body: ByteArray = ByteArray(0),
    val contentType: String = PLAIN_TEXT
) {
    /**
     * Writes this response, telling the client the connection will close.
     *
     * @param output stream to the client
     */
    fun writeTo(output: OutputStream) {
        val head = listOf(
            "HTTP/1.1 ${status.line}",
            "Content-Type: $contentType",
            "Content-Length: ${body.size}",
            "Connection: close"
        ).joinToString(separator = CRLF, postfix = CRLF + CRLF)
        output.write(head.toByteArray(Charsets.US_ASCII))
        output.write(body)
        output.flush()
    }
}
