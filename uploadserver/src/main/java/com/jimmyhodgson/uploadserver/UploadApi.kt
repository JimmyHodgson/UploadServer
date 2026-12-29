/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.jimmyhodgson.uploadserver

import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * How uploads are received.
 *
 * @property destination directory that uploaded files are saved in
 * @property port preferred port, another is picked if it is taken
 * @property maxFileBytes largest accepted file, or `null` for no limit
 * @property allowedExtensions accepted extensions without dots, or `null`
 * to accept any file
 * @property idleTimeout the server stops after this long without an accepted
 * PIN or upload, or `null` to never stop
 * @property customCss styles added to the upload page after the default ones
 */
public data class UploadConfig(
    val destination: File,
    val port: Int = DEFAULT_PORT,
    val maxFileBytes: Long? = null,
    val allowedExtensions: Set<String>? = null,
    val idleTimeout: Duration? = DEFAULT_IDLE_TIMEOUT,
    val customCss: String? = null
) {
    /** Default values. */
    public companion object {
        /** Port used when none is given. */
        public const val DEFAULT_PORT: Int = 9443

        /** Idle time allowed when none is given. */
        public val DEFAULT_IDLE_TIMEOUT: Duration = 10.minutes
    }
}

/**
 * Where a running server can be reached.
 *
 * @property url address to open in a browser
 * @property pin code the user types into the page
 * @property certificateFingerprint SHA-256 to compare with the browser's
 */
public data class UploadSession(
    val url: String,
    val pin: String,
    val certificateFingerprint: String
) {
    /**
     * [url] with the PIN attached, so that opening it needs no typing. Meant
     * for a QR code. Anyone who has this link has the PIN, so do not log it.
     * The PIN is in the fragment, which browsers do not send to the server.
     */
    public val pairingUrl: String
        get() = "$url#pin=$pin"
}

/** Something that happened to an upload. */
public sealed interface UploadEvent {
    /** The server stopped itself because it was idle. */
    public data object IdleStopped : UploadEvent

    /**
     * Part of a file has arrived.
     *
     * @property fileName name the client gave the file
     * @property receivedBytes bytes received so far
     * @property totalBytes size of the file
     */
    public data class Progress(
        val fileName: String,
        val receivedBytes: Long,
        val totalBytes: Long
    ) : UploadEvent

    /**
     * A file was saved.
     *
     * @property file where the file is, possibly under a new name
     */
    public data class Completed(val file: File) : UploadEvent

    /**
     * A transfer stopped and its partial file was removed.
     *
     * @property fileName name the client gave the file
     * @property reason description for logs
     */
    public data class Failed(val fileName: String, val reason: String) :
        UploadEvent
}
