/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.jimmyhodgson.uploadserver

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

/** Number of digits in a PIN. */
private const val PIN_LENGTH = 6

/** Number of possible PINs. */
private const val PIN_RANGE = 1_000_000

/** Wrong guesses allowed before the PIN stops working. */
private const val MAX_FAILURES = 5

/** Random bytes in a session token. */
private const val TOKEN_BYTES = 32

/** Outcome of a PIN guess. */
internal sealed interface PinResult {
    /** @property token proof of a correct PIN */
    class Accepted(val token: String) : PinResult

    /** The guess was wrong. */
    object Wrong : PinResult

    /** There were too many wrong guesses. */
    object Locked : PinResult
}

/**
 * Exchanges a PIN for a session token.
 *
 * @param random source of the PIN and token
 */
internal class PinAuth(random: SecureRandom = SecureRandom()) {
    /** Code to show to the user. */
    val pin: String = random.nextInt(PIN_RANGE)
        .toString()
        .padStart(PIN_LENGTH, '0')

    /** Secret given to clients that know the PIN. */
    private val token = ByteArray(TOKEN_BYTES)
        .also(random::nextBytes)
        .joinToString("") { "%02x".format(Locale.ROOT, it) }

    /** Wrong guesses so far. */
    private var failures = 0

    /**
     * Checks a guess and counts it if wrong.
     *
     * @param guess what the client sent
     * @return whether the guess was accepted
     */
    @Synchronized
    fun submit(guess: String): PinResult = when {
        failures >= MAX_FAILURES -> PinResult.Locked
        matches(guess, pin) -> PinResult.Accepted(token)
        else -> PinResult.Wrong.also { failures++ }
    }

    /**
     * @param candidate token sent by the client
     * @return whether the token is the session token
     */
    fun isValid(candidate: String?): Boolean =
        candidate != null && matches(candidate, token)

    /**
     * Compares two secrets without stopping at the first difference.
     *
     * @param first one value
     * @param second the other value
     * @return whether they are equal
     */
    private fun matches(first: String, second: String): Boolean =
        MessageDigest.isEqual(first.toByteArray(), second.toByteArray())
}
