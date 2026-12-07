package com.aengix.hopper.util

import java.net.Inet4Address
import java.net.NetworkInterface

object LocalLanCidrs {
    private const val MIN_PREFIX = 8
    private const val MAX_PREFIX = 30

    fun detect(): List<IPv4Cidr> {
        val seen = LinkedHashSet<IPv4Cidr>()
        val ifaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return emptyList()
        for (iface in ifaces) {
            val usable = runCatching { iface.isUp && !iface.isLoopback }.getOrDefault(false)
            if (!usable) continue
            val name = iface.name.lowercase()
            val display = iface.displayName.lowercase()
            if (name.startsWith("tun") || name.startsWith("utun") || name.startsWith("ppp")
                || name.startsWith("ipsec") || name.startsWith("rmnet")
                || name.contains("wintun") || name.contains("hopper")
                || display.contains("wintun") || display.contains("hopper")
                || display.contains("wireguard")
            ) {
                continue
            }
            for (addr in iface.interfaceAddresses) {
                val ipv4 = addr.address as? Inet4Address ?: continue
                addIfLan(ipv4, addr.networkPrefixLength.toInt(), seen)
            }
        }
        return seen.toList()
    }

    private fun addIfLan(ipv4: Inet4Address, prefixLength: Int, out: MutableSet<IPv4Cidr>) {
        if (ipv4.isLoopbackAddress || ipv4.isAnyLocalAddress || ipv4.isMulticastAddress) return
        val host = ipv4.hostAddress ?: return
        val prefix = when {
            prefixLength in MIN_PREFIX..MAX_PREFIX -> prefixLength
            prefixLength == 32 && ipv4.isSiteLocalAddress -> 24
            else -> return
        }
        out += IPv4Cidr.parse(host, prefix)
    }
}
