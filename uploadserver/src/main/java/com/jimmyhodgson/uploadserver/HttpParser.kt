/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.jimmyhodgson.uploadserver

import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException

/** Value returned by [InputStream.read] when the stream has ended. */
private const val END_OF_STREAM = -1

/** Byte that ends a line. */
private const val LINE_FEED = '\n'.code

/** Text that must come just before the [LINE_FEED]. */
private const val CARRIAGE_RETURN = "\r"

/** Separates the parts of a request line. */
private const val SPACE = ' '

/** Separates a header name from its value. */
private const val COLON = ':'

/** The only control character allowed inside a line. */
private const val TAB = '\t'

/** Character every request target must start with. */
private const val SLASH = '/'

/** Characters allowed in a line, in addition to [TAB]. */
private val PRINTABLE_ASCII = ' '..'~'

/** Characters allowed in a request target. */
private val VISIBLE_ASCII = '!'..'~'

/** Characters allowed in a `Content-Length` value. */
private val DIGITS = '0'..'9'

/** Longest accepted line, counting its CR but not its LF. */
private const val MAX_LINE_LENGTH = 8192

/** Largest accepted number of headers. */
private const val MAX_HEADERS = 50

/** Largest accepted total header length, not counting line endings. */
private const val MAX_HEADERS_LENGTH = 16 * 1024

/** Number of parts in a request line. */
private const val REQUEST_LINE_PARTS = 3

/** Protocol versions the server accepts. */
private val SUPPORTED_HTTP_VERSIONS = setOf("HTTP/1.0", "HTTP/1.1")

/** Methods that must declare the length of their body. */
private val METHODS_WITH_BODY = setOf("PUT", "POST")

/** An RFC 9110 token, used for method and header names. */
private val TOKEN_REGEX = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")

/** Lowercase name of the `Transfer-Encoding` header. */
private const val TRANSFER_ENCODING_HEADER = "transfer-encoding"

/** Lowercase name of the `Content-Length` header. */
private const val CONTENT_LENGTH_HEADER = "content-length"

/**
 * The three parts of an HTTP request line, as sent by the client.
 *
 * @property method request method, such as `GET`
 * @property target request target, such as `/`
 * @property version protocol version, such as `HTTP/1.1`
 */
internal data class RequestLine(
    val method: String,
    val target: String,
    val version: String
)

/**
 * The head of an HTTP request.
 *
 * @property requestLine the first line of the request
 * @property contentLength body length in bytes, or `null` if not declared
 * @property headers header values, keyed by lowercase name
 */
internal data class RequestHead(
    val requestLine: RequestLine,
    val contentLength: Long?,
    val headers: Map<String, String>
)

/**
 * Signals that a request is malformed or not supported.
 *
 * @param message what was wrong with the request
 */
internal class BadRequest(message: String) : IOException(message)

/**
 * Reads a request head, leaving any request body unread.
 *
 * The deadline is checked before each byte. It cannot interrupt a read that
 * is already blocked, so sockets also need a read timeout.
 *
 * @param input stream positioned at the start of a request
 * @param deadlineNanos [System.nanoTime] value by which reading must end
 * @return the parsed request head
 * @throws BadRequest if the request is malformed or not supported
 * @throws SocketTimeoutException if the request takes too long
 */
internal fun readRequestHead(
    input: InputStream,
    deadlineNanos: Long
): RequestHead {
    val requestLine = parseRequestLine(input.readCrlfLine(deadlineNanos))
    val headers = input.readHeaders(deadlineNanos)
    val contentLength = parseContentLength(headers)
    return RequestHead(requestLine, contentLength, headers)
        .also(::validateRequest)
}

/**
 * Checks that a well-formed request is one the server supports.
 *
 * @param head the parsed request head
 * @throws BadRequest if the request is not supported
 */
private fun validateRequest(head: RequestHead) {
    val (method, _, version) = head.requestLine
    val problem = when {
        version !in SUPPORTED_HTTP_VERSIONS -> "unsupported HTTP version"

        TRANSFER_ENCODING_HEADER in head.headers ->
            "transfer-encoding is not supported"

        method in METHODS_WITH_BODY && head.contentLength == null ->
            "content-length is required"

        else -> null
    }
    if (problem != null) throw BadRequest(problem)
}

/**
 * Reads the declared body length.
 *
 * @param headers header values, keyed by lowercase name
 * @return the length in bytes, or `null` if the header is absent
 * @throws BadRequest if the value is not a number that fits in a [Long]
 */
private fun parseContentLength(headers: Map<String, String>): Long? {
    val value = headers[CONTENT_LENGTH_HEADER] ?: return null
    return value
        .takeIf { text -> text.all { it in DIGITS } }
        ?.toLongOrNull()
        ?: throw BadRequest("invalid content-length")
}

/**
 * Reads header lines up to and including the blank line that ends them.
 *
 * @param deadlineNanos [System.nanoTime] value by which reading must end
 * @return header values, keyed by lowercase name
 * @throws BadRequest if a header is invalid, repeated or over a limit
 * @throws SocketTimeoutException if the deadline passes
 */
private fun InputStream.readHeaders(deadlineNanos: Long): Map<String, String> {
    val lines = generateSequence {
        readCrlfLine(deadlineNanos).takeIf { it.isNotEmpty() }
    }.take(MAX_HEADERS + 1).toList()

    val headers = lines.associate(::parseHeader)

    val problem = when {
        lines.size > MAX_HEADERS -> "too many headers in request"

        lines.size > headers.size -> "request contains duplicate headers"

        lines.sumOf { it.length } > MAX_HEADERS_LENGTH ->
            "request contains oversized headers"

        else -> null
    }
    if (problem != null) throw BadRequest(problem)
    return headers
}

/**
 * Splits a header line into its name and value.
 *
 * @param line the header line, without the trailing CRLF
 * @return the lowercase name and the value without surrounding whitespace
 * @throws BadRequest if there is no colon or the name is not a token
 */
private fun parseHeader(line: String): Pair<String, String> {
    val name = line.substringBefore(COLON)
    if (COLON !in line || !TOKEN_REGEX.matches(name)) {
        throw BadRequest("header line is not valid")
    }
    return name.lowercase() to line.substringAfter(COLON).trim()
}

/**
 * Reads one line that ends in CRLF.
 *
 * @param deadlineNanos [System.nanoTime] value by which reading must end
 * @return the line, without the trailing CRLF
 * @throws BadRequest if the line is too long, incorrectly ended or contains
 * invalid characters
 * @throws SocketTimeoutException if the deadline passes
 */
private fun InputStream.readCrlfLine(deadlineNanos: Long): String {
    val text = generateSequence {
        readByteBefore(deadlineNanos).takeIf { it != LINE_FEED }
    }.take(MAX_LINE_LENGTH + 1)
        .map { it.toChar() }
        .joinToString("")

    val line = text.removeSuffix(CARRIAGE_RETURN)
    val problem = when {
        text.length > MAX_LINE_LENGTH -> "line is too long"

        !text.endsWith(CARRIAGE_RETURN) -> "line does not end with CRLF"

        !line.all { it == TAB || it in PRINTABLE_ASCII } ->
            "line contains invalid characters"

        else -> null
    }
    if (problem != null) throw BadRequest(problem)
    return line
}

/**
 * Reads one byte of a request head.
 *
 * @param deadlineNanos [System.nanoTime] value by which reading must end
 * @return the byte, from 0 to 255
 * @throws BadRequest if the stream has ended
 * @throws SocketTimeoutException if the deadline has passed
 */
private fun InputStream.readByteBefore(deadlineNanos: Long): Int {
    if (System.nanoTime() - deadlineNanos >= 0) {
        throw SocketTimeoutException("request timed out")
    }
    val byte = read()
    if (byte == END_OF_STREAM) throw BadRequest("request ended early")
    return byte
}

/**
 * Splits a request line into its method, target and version.
 *
 * Checks that each part is well-formed, but not whether the server supports
 * it.
 *
 * @param line the request line, without the trailing CRLF
 * @return the parsed request line
 * @throws BadRequest if the line, method or target is malformed
 */
private fun parseRequestLine(line: String): RequestLine {
    val parts = line.split(SPACE)
    if (parts.size != REQUEST_LINE_PARTS) {
        throw BadRequest("malformed request")
    }
    val (method, target, version) = parts
    val problem = when {
        !TOKEN_REGEX.matches(method) -> "invalid method"

        !target.startsWith(SLASH) || !target.all { it in VISIBLE_ASCII } ->
            "invalid target"

        else -> null
    }
    if (problem != null) throw BadRequest(problem)
    return RequestLine(method, target, version)
}
