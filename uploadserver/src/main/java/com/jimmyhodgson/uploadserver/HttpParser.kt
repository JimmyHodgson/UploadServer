package com.jimmyhodgson.uploadserver

import java.io.IOException
import java.io.InputStream

private const val END_OF_STREAM = -1
private const val LINE_FEED = '\n'.code
private const val CARRIAGE_RETURN = "\r"
private const val SPACE = ' '
private const val COLON = ':'
private const val TAB = '\t'
private const val SLASH = '/'
private val PRINTABLE_ASCII = ' '..'~'
private val VISIBLE_ASCII = '!'..'~'
private const val MAX_LINE_LENGTH = 8192
private const val MAX_HEADERS = 50
private const val REQUEST_LINE_PARTS = 3
private val SUPPORTED_HTTP_VERSIONS = setOf("HTTP/1.0", "HTTP/1.1")
private val METHODS_WITH_BODY = setOf("PUT", "POST")
private val TOKEN_REGEX = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
private const val TRANSFER_ENCODING_HEADER = "transfer-encoding"
private const val CONTENT_LENGTH_HEADER = "content-length"
private val DIGITS = '0'..'9'

private val MAX_HEADERS_LENGTH = 16 * 1024 // 16 KiB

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
 * @param input stream positioned at the start of a request
 * @param deadlineNanos [System.nanoTime] value by which reading must end
 * @return the parsed request head
 * @throws BadRequest if the request is malformed or not supported
 */
@Suppress("UnusedParameter") // Remove when the timeout test is added.
internal fun readRequestHead(
    input: InputStream,
    deadlineNanos: Long
): RequestHead {
    val requestLine = parseRequestLine(input.readCrlfLine())

    val headers = input.readHeaders()

    val contentLength = parseContentLength(headers)

    val requestHead = RequestHead(requestLine, contentLength, headers)
    validateRequest(requestHead)
    return requestHead
}

@Throws(BadRequest::class)
private fun validateRequest(head: RequestHead) {
    val (method, _, version) = head.requestLine
    val problem = when {
        version !in SUPPORTED_HTTP_VERSIONS -> "unsupported HTTP version"

        TRANSFER_ENCODING_HEADER in head.headers
        -> "transfer-encoding is not supported"

        method in METHODS_WITH_BODY && head.contentLength == null
        -> "content-length is required"

        else -> null
    }
    if (problem != null) throw BadRequest(problem)
}

private fun parseContentLength(headers: Map<String, String>): Long? {
    val value = headers[CONTENT_LENGTH_HEADER] ?: return null
    return value
        .takeIf { text -> text.all { it in DIGITS } }
        ?.toLongOrNull()
        ?: throw BadRequest("invalid content-length")
}

private fun InputStream.readHeaders(): Map<String, String> {
    val lines = generateSequence {
        readCrlfLine().takeIf { it.isNotEmpty() }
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

private fun parseHeader(line: String): Pair<String, String> {
    val name = line.substringBefore(COLON)
    if (COLON !in line || !TOKEN_REGEX.matches(name)) {
        throw BadRequest("header line is not valid")
    }
    return name.lowercase() to line.substringAfter(COLON).trim()
}

private fun InputStream.readCrlfLine(): String {
    val text =
        generateSequence {
            read().takeIf { it != END_OF_STREAM && it != LINE_FEED }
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
 * Splits a request line into its method, target and version.
 *
 * Checks that there are exactly three parts, but not whether each value is
 * valid or supported.
 *
 * @param line the request line, without the trailing CRLF
 * @return the parsed request line
 * @throws BadRequest if the line does not have exactly three parts
 */
private fun parseRequestLine(line: String): RequestLine {
    val parts = line.split(SPACE)
    if (parts.size != REQUEST_LINE_PARTS) {
        throw BadRequest("malformed request")
    }
    val (method, target, version) = parts
    val problem = when {
        !TOKEN_REGEX.matches(method) -> "unsupported HTTP method"

        !target.startsWith(SLASH) || !target.all { it in VISIBLE_ASCII }
        -> "invalid target"

        else -> null
    }

    if (problem != null) throw BadRequest(problem)

    return RequestLine(method, target, version)
}
