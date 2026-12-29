/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.jimmyhodgson.uploadserver

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.net.URL
import java.security.KeyStore
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UploadServerTlsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val server = UploadServer(
        UploadConfig(
            File(instrumentation.targetContext.cacheDir, "tls-test"),
            port = 0
        )
    )

    @Before
    fun allowLocalNetwork() {
        if (Build.VERSION.SDK_INT >= 37) {
            instrumentation.uiAutomation.grantRuntimePermission(
                instrumentation.targetContext.packageName,
                "android.permission.ACCESS_LOCAL_NETWORK"
            )
        }
    }

    @After
    fun stopServer() = runBlocking { server.stop() }

    @Test
    fun servesPageWithTheAdvertisedCertificate() = runBlocking {
        val session = server.start()
        val connection = connect(session.url)

        assertEquals(200, connection.responseCode)
        val certificate = connection.serverCertificates.first()
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest(certificate.encoded)
            .joinToString(":") { "%02X".format(it) }
        assertEquals(session.certificateFingerprint, fingerprint)
    }

    @Test
    fun keepsTheCertificateAcrossRestarts() = runBlocking {
        val first = server.start()
        server.stop()

        val second = server.start()

        assertEquals(
            first.certificateFingerprint,
            second.certificateFingerprint
        )
    }

    /** Trusts only the server's own certificate, and checks its address. */
    private fun connect(url: String): HttpsURLConnection {
        val stored = KeyStore.getInstance("AndroidKeyStore")
            .apply { load(null) }
            .getCertificate(KEY_ALIAS)
        val trusted = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null)
            setCertificateEntry("server", stored)
        }
        val trust = TrustManagerFactory
            .getInstance(TrustManagerFactory.getDefaultAlgorithm())
            .apply { init(trusted) }
        val context = SSLContext.getInstance("TLS")
            .apply { init(null, trust.trustManagers, null) }
        return (URL(url).openConnection() as HttpsURLConnection).apply {
            sslSocketFactory = context.socketFactory
        }
    }
}
