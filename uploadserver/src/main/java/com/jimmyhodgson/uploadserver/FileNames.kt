/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.jimmyhodgson.uploadserver

import java.io.File
import java.net.URLDecoder

/** Longest accepted name, leaving room for a duplicate suffix. */
private const val MAX_NAME_BYTES = 200

/** Characters some storage cannot hold. */
private const val UNSUPPORTED_CHARACTERS = "\"*:<>?|"

/**
 * Turns a name from a request target into a safe file name.
 *
 * @param encoded percent-encoded name
 * @return the name, or `null` if it must be refused
 */
internal fun sanitizeFileName(encoded: String): String? {
    val decoded = try {
        URLDecoder.decode(encoded.replace("+", "%2B"), "UTF-8")
    } catch (_: IllegalArgumentException) {
        // A bad escape makes the name unusable, which null reports.
        ""
    }
    val name = decoded
        .map { if (it in UNSUPPORTED_CHARACTERS) '_' else it }
        .joinToString("")
    val safe = name.isNotEmpty() &&
        !name.startsWith('.') &&
        name.none { it == '/' || it == '\\' || it.isISOControl() } &&
        name.toByteArray().size <= MAX_NAME_BYTES
    return name.takeIf { safe }
}

/**
 * Picks a file that does not exist yet, such as `photo (1).jpg`.
 *
 * @param directory where the file will be
 * @param name preferred safe file name
 * @return a file with the preferred or a numbered name
 */
internal fun unusedFile(directory: File, name: String): File {
    val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
    val base = name.substring(0, dot)
    val extension = name.substring(dot)
    val numbered = generateSequence(1) { it + 1 }
        .map { File(directory, "$base ($it)$extension") }
    return (sequenceOf(File(directory, name)) + numbered)
        .first { !it.exists() }
}
