package com.jimmyhodgson.uploadserver

import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Finds this device's IPv4 address on the local network.
 *
 * @return the address in dotted form
 * @throws IOException if the device is not on a local network
 */
internal fun findLocalAddress(): String =
    NetworkInterface.getNetworkInterfaces().asSequence()
        .filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
        .flatMap { it.inetAddresses.asSequence() }
        .filterIsInstance<Inet4Address>()
        .firstOrNull { it.isSiteLocalAddress }
        ?.hostAddress
        ?: throw IOException("no local network address")
