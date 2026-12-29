package com.jimmyhodgson.uploadserver

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.math.BigInteger
import java.net.Socket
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
import javax.security.auth.x500.X500Principal

/** Android's provider of keys that never leave the device. */
private const val KEY_STORE = "AndroidKeyStore"

/** Name the server key is stored under. */
private const val KEY_ALIAS = "com.jimmyhodgson.uploadserver.tls"

/** Subject shown in the certificate. */
private const val SUBJECT = "CN=Upload Server"

/** Elliptic curve of the server key. */
private const val CURVE = "secp256r1"

/** Certificate lifetime, within the limit browsers accept. */
private const val VALIDITY_DAYS = 800L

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
 * Loads the server identity, creating the key on first use.
 *
 * @return the identity to serve with
 * @throws java.security.GeneralSecurityException if the key store fails
 * @throws java.io.IOException if the key store cannot be loaded
 */
internal fun loadTlsIdentity(): TlsIdentity {
    val keyStore = KeyStore.getInstance(KEY_STORE).apply { load(null) }
    if (keyStore.needsNewKey()) generateKey()

    val key = keyStore.getKey(KEY_ALIAS, null) as PrivateKey
    val certificate = keyStore.getCertificate(KEY_ALIAS) as X509Certificate
    val context = SSLContext.getInstance("TLS")
    context.init(arrayOf(SingleKeyManager(key, certificate)), null, null)

    val fingerprint = MessageDigest.getInstance("SHA-256")
        .digest(certificate.encoded)
        .joinToString(":") { "%02X".format(Locale.ROOT, it) }
    return TlsIdentity(context, fingerprint)
}

/** Creates a self-signed certificate and its key in the key store. */
private fun generateKey() {
    val now = System.currentTimeMillis()
    val spec =
        KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec(CURVE))
            .setDigests(
                KeyProperties.DIGEST_NONE,
                KeyProperties.DIGEST_SHA256,
                KeyProperties.DIGEST_SHA384,
                KeyProperties.DIGEST_SHA512
            )
            .setCertificateSubject(X500Principal(SUBJECT))
            .setCertificateSerialNumber(BigInteger.ONE)
            .setCertificateNotBefore(Date(now))
            .setCertificateNotAfter(
                Date(now + TimeUnit.DAYS.toMillis(VALIDITY_DAYS))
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

/** @return whether the server key is missing or due for renewal */
private fun KeyStore.needsNewKey(): Boolean {
    val certificate = getCertificate(KEY_ALIAS) as X509Certificate?
    return certificate == null || needsRenewal(certificate.notAfter, Date())
}
