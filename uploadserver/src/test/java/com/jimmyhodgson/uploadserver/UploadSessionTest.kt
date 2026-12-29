/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.jimmyhodgson.uploadserver

import org.junit.Assert.assertEquals
import org.junit.Test

class UploadSessionTest {
    @Test
    fun pairingUrlCarriesThePinInTheFragment() {
        val session = UploadSession("https://192.168.1.5:9443/", "012345", "")

        assertEquals(
            "https://192.168.1.5:9443/#pin=012345",
            session.pairingUrl
        )
    }
}
