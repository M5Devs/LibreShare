package com.m5devs.libreshare.network

import java.net.Inet4Address
import java.net.NetworkInterface

data class LanAddress(
    val ip: String,
    val interfaceName: String,
) {
    fun url(port: Int): String = "http://$ip:$port"
}

/**
 * Finds the address a browser on the same Wi-Fi/LAN should use. Wi-Fi and
 * Ethernet win over virtual interfaces; the p2p address belongs to Wi-Fi
 * Direct and must not be advertised as a LAN address.
 */
object LanNetworkInfo {

    fun current(): LanAddress? {
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull()
            ?: return null
        var best: Pair<LanAddress, Int>? = null
        while (interfaces.hasMoreElements()) {
            val iface = interfaces.nextElement() ?: continue
            val up = runCatching { iface.isUp }.getOrDefault(false)
            if (!up || runCatching { iface.isLoopback }.getOrDefault(true)) continue
            val name = iface.name.lowercase()
            val interfaceScore = interfaceScore(name)
            if (interfaceScore <= 0) continue
            val addresses = runCatching { iface.inetAddresses }.getOrNull() ?: continue
            while (addresses.hasMoreElements()) {
                val address = addresses.nextElement()
                if (address !is Inet4Address) continue
                if (address.isLoopbackAddress || address.isLinkLocalAddress || address.isAnyLocalAddress) {
                    continue
                }
                val ip = address.hostAddress ?: continue
                val score = interfaceScore + if (isPrivateIpv4(ip)) 40 else 0
                val candidate = LanAddress(ip = ip, interfaceName = iface.name)
                if (best == null || score > best!!.second) best = candidate to score
            }
        }
        return best?.first
    }

    fun isPrivateIpv4(ip: String): Boolean {
        val parts = ip.split('.').mapNotNull { it.toIntOrNull() }
        if (parts.size != 4 || parts.any { it !in 0..255 }) return false
        return when {
            parts[0] == 10 -> true
            parts[0] == 172 && parts[1] in 16..31 -> true
            parts[0] == 192 && parts[1] == 168 -> true
            else -> false
        }
    }

    private fun interfaceScore(name: String): Int = when {
        name.startsWith("wlan") || name.startsWith("wifi") -> 100
        name.startsWith("eth") -> 90
        name.startsWith("ap") || name.startsWith("softap") -> 70
        name.startsWith("p2p") -> -100
        name.startsWith("rmnet") || name.startsWith("ccmni") -> -80
        name.startsWith("tun") || name.startsWith("ipsec") || name.startsWith("ppp") -> -60
        name.startsWith("dummy") -> -100
        else -> 10
    }
}
