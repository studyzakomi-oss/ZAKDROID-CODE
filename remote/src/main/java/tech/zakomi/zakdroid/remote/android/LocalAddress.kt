package tech.zakomi.zakdroid.remote.android

import java.net.Inet4Address
import java.net.NetworkInterface

/** This device's IPv4 address on the local network (Wi-Fi or its own hotspot), for the QR code. */
object LocalAddress {
    fun ipv4(): String? {
        val candidates = runCatching { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }.getOrDefault(emptyList())
            .filter { runCatching { it.isUp && !it.isLoopback && !it.isVirtual }.getOrDefault(false) }
            .flatMap { nif -> nif.inetAddresses.toList().filterIsInstance<Inet4Address>().map { nif.name to it } }
            .filter { (_, address) -> address.isSiteLocalAddress }
        // Prefer Wi-Fi and hotspot interfaces over mobile data or VPNs.
        val preferred = candidates.firstOrNull { (name, _) -> name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("swlan") }
        return (preferred ?: candidates.firstOrNull())?.second?.hostAddress
    }
}
