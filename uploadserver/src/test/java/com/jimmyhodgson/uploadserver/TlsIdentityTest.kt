/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.jimmyhodgson.uploadserver

import java.util.Date
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TlsIdentityTest {
    private val now = Date(0)

    private fun inDays(days: Long) = Date(TimeUnit.DAYS.toMillis(days))

    @Test
    fun keepsCertificateWithTimeLeft() {
        assertFalse(needsRenewal(inDays(31), now))
    }

    @Test
    fun renewsCertificateCloseToExpiry() {
        assertTrue(needsRenewal(inDays(29), now))
    }

    @Test
    fun renewsExpiredCertificate() {
        assertTrue(needsRenewal(inDays(-1), now))
    }
}
