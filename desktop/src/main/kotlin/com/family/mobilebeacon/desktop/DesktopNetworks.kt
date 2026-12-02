package com.family.mobilebeacon.desktop

import com.family.mobilebeacon.net.LocalNet
import com.family.mobilebeacon.net.Subnets
import java.net.Inet4Address
import java.net.NetworkInterface

/** The PC's real local networks (Ethernet, Wi-Fi), skipping virtual and VPN adapters. */
object DesktopNetworks {
    /** Adapter descriptions that are never a home network the phones are on. */
    private val VIRTUAL = listOf(
        "virtual", "hyper-v", "vethernet", "multipass", "vpn", "wintun", "tap-", "tap adapter", "vmware",
        "virtualbox", "loopback", "bluetooth", "wsl", "docker", "npcap", "zerotier", "tailscale",
        "hamachi", "wireguard", "teredo", "isatap", "pseudo", "wi-fi direct",
    )
    private val WIRELESS = listOf("wireless", "wi-fi", "wifi", "wlan", "802.11")

    @Volatile private var cache: List<LocalNet> = emptyList()
    @Volatile private var cachedAt = 0L

    /** Cached for a few seconds: enumerating adapters on Windows is slow. */
    fun list(maxAgeMs: Long = 5_000): List<LocalNet> {
        val now = System.currentTimeMillis()
        if (now - cachedAt > maxAgeMs) {
            cache = scan()
            cachedAt = now
        }
        return cache
    }

    private fun scan(): List<LocalNet> = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
            .filterNot { nif -> VIRTUAL.any { it in "${nif.displayName} ${nif.name}".lowercase() } }
            .flatMap { nif ->
                val description = nif.displayName ?: nif.name
                val wireless = WIRELESS.any { it in "$description ${nif.name}".lowercase() }
                nif.interfaceAddresses.mapNotNull { ia ->
                    val address = ia.address as? Inet4Address ?: return@mapNotNull null
                    if (!address.isSiteLocalAddress) return@mapNotNull null
                    val prefix = ia.networkPrefixLength.toInt()
                    LocalNet(
                        name = nif.name,
                        address = address,
                        prefixLength = prefix,
                        broadcast = ia.broadcast ?: Subnets.computeBroadcast(address, prefix),
                        kind = if (wireless) LocalNet.Kind.WIFI else LocalNet.Kind.ETHERNET,
                        label = "${if (wireless) "Wi-Fi" else "Ethernet"} (${address.hostAddress})",
                    )
                }
            }
            .sortedBy { it.kind.ordinal }
    } catch (e: Exception) {
        System.err.println("Network scan failed: ${e.message}")
        emptyList()
    }
}
