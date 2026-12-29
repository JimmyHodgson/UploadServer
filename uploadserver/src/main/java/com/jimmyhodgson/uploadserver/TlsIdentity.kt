/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.jimmyhodgson.uploadserver

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.net.InetAddress
import java.net.Socket
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509ExtendedKeyManager

/** Android's provider of keys that never leave the device. */
private const val KEY_STORE = "AndroidKeyStore"

/** Name the server key is stored under. */
internal const val KEY_ALIAS = "com.jimmyhodgson.uploadserver.tls"

/** Elliptic curve of the server key. */
private const val CURVE = "secp256r1"

/** A certificate with less time left than this is replaced. */
private const val RENEWAL_MARGIN_DAYS = 30L


/**
 * What the server needs to use TLS.
 *
 * @property sslContext context that presents the server certificate
 * @property fingerprint SHA-256 of the certificate, as colon separated hex
 */
internal class TlsIdentity(val sslContext: SSLContext, val fingerprint: String)

/**
 * Loads the server identity, creating the key on first use and replacing
 * the certificate when it no longer fits.
 *
 * @param address address clients will connect to
 * @return the identity to serve with
 * @throws java.security.GeneralSecurityException if the key store fails
 * @throws java.io.IOException if the key store cannot be loaded
 */
internal fun loadTlsIdentity(address: InetAddress): TlsIdentity {
    val keyStore = KeyStore.getInstance(KEY_STORE).apply { load(null) }
    if (!keyStore.containsAlias(KEY_ALIAS)) generateKey()

    val key = keyStore.getKey(KEY_ALIAS, null) as PrivateKey
    var certificate = keyStore.getCertificate(KEY_ALIAS) as X509Certificate
    if (!isUsable(certificate, address, Date())) {
        val keys = KeyPair(certificate.publicKey, key)
        certificate = selfSignedCertificate(keys, address, Date())
        keyStore.setKeyEntry(KEY_ALIAS, key, null, arrayOf(certificate))
    }
    val context = SSLContext.getInstance("TLS")
    context.init(arrayOf(SingleKeyManager(key, certificate)), null, null)

    val fingerprint = MessageDigest.getInstance("SHA-256")
        .digest(certificate.encoded)
        .joinToString(":") { "%02X".format(Locale.ROOT, it) }
    return TlsIdentity(context, fingerprint)
}

/**
 * @param certificate the stored certificate
 * @param address address clients will connect to
 * @param now the current time
 * @return whether it names the address and is not close to expiry
 */
internal fun isUsable(
    certificate: X509Certificate,
    address: InetAddress,
    now: Date
): Boolean = !needsRenewal(certificate.notAfter, now) &&
    certificate.subjectAlternativeNames.orEmpty()
        .any { it[1] == address.hostAddress }

/** Creates the server key in the key store. */
private fun generateKey() {
    val spec =
        KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec(CURVE))
            .setDigests(
                KeyProperties.DIGEST_NONE,
                KeyProperties.DIGEST_SHA256,
                KeyProperties.DIGEST_SHA384,
                KeyProperties.DIGEST_SHA512
            )
            .build()
    KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEY_STORE)
        .apply { initialize(spec) }
        .generateKeyPair()
}

/**
 * Offers one server key, so no other key in the app can be presented.
 *
 * @property key private key of the server
 * @property certificate certificate matching [key]
 */
private class SingleKeyManager(
    private val key: PrivateKey,
    private val certificate: X509Certificate
) : X509ExtendedKeyManager() {
    /**
     * Picks the server key if the client accepts its type.
     *
     * @param keyType key algorithm the handshake asks for
     * @param issuers accepted issuers, ignored
     * @param socket connection being set up, ignored
     * @return the key alias, or `null` if [keyType] is not elliptic curve
     */
    override fun chooseServerAlias(
        keyType: String?,
        issuers: Array<out Principal>?,
        socket: Socket?
    ): String? = KEY_ALIAS.takeIf {
        keyType?.startsWith(KeyProperties.KEY_ALGORITHM_EC) == true
    }

    /**
     * @param keyType key algorithm, ignored
     * @param issuers accepted issuers, ignored
     * @return the alias of the only server key
     */
    override fun getServerAliases(
        keyType: String?,
        issuers: Array<out Principal>?
    ): Array<String> = arrayOf(KEY_ALIAS)

    /**
     * @param alias key alias, ignored
     * @return the self-signed certificate on its own
     */
    override fun getCertificateChain(alias: String?): Array<X509Certificate> =
        arrayOf(certificate)

    /**
     * @param alias key alias, ignored
     * @return the server key
     */
    override fun getPrivateKey(alias: String?): PrivateKey = key

    /**
     * @param keyType key algorithm, ignored
     * @param issuers accepted issuers, ignored
     * @return always `null`, as this is only used by a server
     */
    override fun getClientAliases(
        keyType: String?,
        issuers: Array<out Principal>?
    ): Array<String>? = null

    /**
     * @param keyType key algorithms, ignored
     * @param issuers accepted issuers, ignored
     * @param socket connection being set up, ignored
     * @return always `null`, as this is only used by a server
     */
    override fun chooseClientAlias(
        keyType: Array<out String>?,
        issuers: Array<out Principal>?,
        socket: Socket?
    ): String? = null
}

/**
 * @param notAfter when the certificate expires
 * @param now the current time
 * @return whether it is expired or about to be
 */
internal fun needsRenewal(notAfter: Date, now: Date): Boolean =
    notAfter.time - now.time < TimeUnit.DAYS.toMillis(RENEWAL_MARGIN_DAYS)
