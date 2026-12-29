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
    OK("200 OK"),
    BAD_REQUEST("400 Bad Request"),
    UNAUTHORIZED("401 Unauthorized"),
    NOT_FOUND("404 Not Found"),
    REQUEST_TIMEOUT("408 Request Timeout"),
    CONTENT_TOO_LARGE("413 Content Too Large"),
    UNSUPPORTED_MEDIA_TYPE("415 Unsupported Media Type"),
    TOO_MANY_REQUESTS("429 Too Many Requests"),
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
