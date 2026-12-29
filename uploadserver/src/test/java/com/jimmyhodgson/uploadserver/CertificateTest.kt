package com.jimmyhodgson.uploadserver

import java.net.InetAddress
import java.security.KeyPairGenerator
import java.util.Date
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CertificateTest {
    private val keys = KeyPairGenerator.getInstance("EC")
        .apply { initialize(256) }
        .generateKeyPair()
    private val address = InetAddress.getByName("192.168.1.5")
    private val certificate = selfSignedCertificate(keys, address, Date())

    @Test
    fun isSignedForServerUse() {
        certificate.verify(keys.public)

        assertEquals(
            listOf("1.3.6.1.5.5.7.3.1"),
            certificate.extendedKeyUsage
        )
    }

    @Test
    fun fitsOnlyItsOwnAddress() {
        val other = InetAddress.getByName("192.168.1.6")

        assertTrue(isUsable(certificate, address, Date()))
        assertFalse(isUsable(certificate, other, Date()))
    }
}
