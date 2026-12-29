/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.jimmyhodgson.uploadserver

import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds

/**
 * Tracks how long the server has had nothing to do.
 *
 * @param nanoTime clock in nanoseconds
 */
internal class ActivityTracker(
    private val nanoTime: () -> Long = System::nanoTime
) {
    private var active = 0
    private var last = nanoTime()

    /** Records that something just happened. */
    @Synchronized
    fun touch() {
        last = nanoTime()
    }

    /**
     * Runs work that keeps the server busy until it ends.
     *
     * @param work what to run
     * @return the result of [work]
     */
    fun <T> track(work: () -> T): T {
        begin()
        try {
            return work()
        } finally {
            end()
        }
    }

    /** @return time since the last activity, zero while work is running */
    @Synchronized
    fun idleTime(): Duration =
        if (active > 0) Duration.ZERO else (nanoTime() - last).nanoseconds

    @Synchronized
    private fun begin() {
        active++
    }

    @Synchronized
    private fun end() {
        active--
        touch()
    }
}
