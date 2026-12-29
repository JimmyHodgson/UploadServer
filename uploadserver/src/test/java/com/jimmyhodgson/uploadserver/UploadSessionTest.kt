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
