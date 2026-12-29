/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.jimmyhodgson.uploadserver

import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TimeoutTest {
    private var now = 0L
    private val clock = { now }

    private fun advance(seconds: Long) {
        now += TimeUnit.SECONDS.toNanos(seconds)
    }

    @Test
    fun dropsSlowBody() {
        val body = BodyStream("ab".byteInputStream(), 2, clock)
        advance(30)

        assertThrows(SocketTimeoutException::class.java) { body.read() }
    }

    @Test
    fun workIsNotIdle() {
        val tracker = ActivityTracker(clock)

        tracker.track {
            advance(60)
            assertEquals(Duration.ZERO, tracker.idleTime())
        }
        advance(5)

        assertEquals(5.seconds, tracker.idleTime())
    }
}
