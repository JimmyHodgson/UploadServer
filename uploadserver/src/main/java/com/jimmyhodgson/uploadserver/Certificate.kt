/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.jimmyhodgson.uploadserver

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.InetAddress
import java.security.KeyPair
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

// DER tags, as defined by ASN.1.
private const val SEQUENCE = 0x30
private const val SET = 0x31
private const val INTEGER = 0x02
private const val BIT_STRING = 0x03
private const val OCTET_STRING = 0x04
private const val OBJECT_ID = 0x06
private const val UTF8_STRING = 0x0C
private const val UTC_TIME = 0x17
private const val VERSION_TAG = 0xA0
private const val EXTENSIONS_TAG = 0xA3
private const val IP_ADDRESS_TAG = 0x87

/** Marks a DER length that takes more than one byte. */
private const val LONG_FORM = 0x80

private const val HEX_RADIX = 16

// Encoded object identifiers.
private val ECDSA_SHA256 = objectId("2A8648CE3D040302")
private val COMMON_NAME = objectId("550403")
private val SUBJECT_ALT_NAME = objectId("551D11")
private val EXTENDED_KEY_USAGE = objectId("551D25")
private val SERVER_AUTH = objectId("2B06010505070301")

private const val SUBJECT = "Upload Server"
private const val VERSION_3: Byte = 2
private const val SERIAL_BITS = 64

/** Allows for a client whose clock is behind. */
private const val BACKDATE_DAYS = 1L

/** Lifetime from now, within the limit Apple accepts. */
private const val VALIDITY_DAYS = 800L

/**
 * Creates a self-signed server certificate for an IP address.
 *
 * @param keys EC key pair to certify and sign with
 * @param address address clients will connect to
 * @param now the current time
 * @return the certificate
 * @throws java.security.GeneralSecurityException if signing fails
 */
internal fun selfSignedCertificate(
    keys: KeyPair,
    address: InetAddress,
    now: Date
): X509Certificate {
    val algorithm = der(SEQUENCE, ECDSA_SHA256)
    val body = certificateBody(keys, address, now, algorithm)
    val signature = Signature.getInstance("SHA256withECDSA").run {
        initSign(keys.private)
        update(body)
        sign()
    }
    val encoded = der(
        SEQUENCE,
        body,
        algorithm,
        der(BIT_STRING, byteArrayOf(0), signature)
    )
    return CertificateFactory.getInstance("X.509")
        .generateCertificate(ByteArrayInputStream(encoded)) as X509Certificate
}

/** Builds the signed part of the certificate. */
private fun certificateBody(
    keys: KeyPair,
    address: InetAddress,
    now: Date,
    algorithm: ByteArray
): ByteArray {
    val commonName = der(
        SEQUENCE,
        COMMON_NAME,
        der(UTF8_STRING, SUBJECT.toByteArray())
    )
    val name = der(SEQUENCE, der(SET, commonName))
    val serial = BigInteger(SERIAL_BITS, SecureRandom()).add(BigInteger.ONE)
    val validity = der(
        SEQUENCE,
        time(now.time - TimeUnit.DAYS.toMillis(BACKDATE_DAYS)),
        time(now.time + TimeUnit.DAYS.toMillis(VALIDITY_DAYS))
    )
    val addressName = der(IP_ADDRESS_TAG, address.address)
    val extensions = der(
        SEQUENCE,
        extension(SUBJECT_ALT_NAME, der(SEQUENCE, addressName)),
        extension(EXTENDED_KEY_USAGE, der(SEQUENCE, SERVER_AUTH))
    )
    return der(
        SEQUENCE,
        der(VERSION_TAG, der(INTEGER, byteArrayOf(VERSION_3))),
        der(INTEGER, serial.toByteArray()),
        algorithm,
        name,
        validity,
        name,
        keys.public.encoded,
        der(EXTENSIONS_TAG, extensions)
    )
}

/** Encodes one DER value: tag, length, then content. */
private fun der(tag: Int, vararg parts: ByteArray): ByteArray {
    val content = ByteArrayOutputStream()
        .apply { parts.forEach { write(it) } }
        .toByteArray()
    return byteArrayOf(tag.toByte()) + derLength(content.size) + content
}

/** Encodes a DER length. */
private fun derLength(size: Int): ByteArray {
    if (size < LONG_FORM) return byteArrayOf(size.toByte())
    val bytes = BigInteger.valueOf(size.toLong())
        .toByteArray()
        .dropWhile { it == 0.toByte() }
    return byteArrayOf((LONG_FORM or bytes.size).toByte()) + bytes
}

private fun objectId(hex: String): ByteArray = der(
    OBJECT_ID,
    hex.chunked(2).map { it.toInt(HEX_RADIX).toByte() }.toByteArray()
)

private fun extension(id: ByteArray, value: ByteArray): ByteArray =
    der(SEQUENCE, id, der(OCTET_STRING, value))

private fun time(millis: Long): ByteArray {
    val format = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US)
    format.timeZone = TimeZone.getTimeZone("UTC")
    return der(UTC_TIME, format.format(Date(millis)).toByteArray())
}
