package com.family.mobilebeacon.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/** A local network this phone is on, e.g. home Wi-Fi or the hotspot it is hosting. */
data class LocalNet(
    val name: String,
    val address: Inet4Address,
    val prefixLength: Int,
    val broadcast: InetAddress?,
    val kind: Kind,
) {
    enum class Kind { WIFI, HOTSPOT, OTHER }
}

object NetUtils {
    private const val TAG = "NetUtils"
    private val GLOBAL_BROADCAST: InetAddress = InetAddress.getByName("255.255.255.255")

    /** Interfaces that are never a shared local network (mobile data, VPN, internal). */
    private val IGNORED_PREFIXES = listOf("rmnet", "ccmni", "dummy", "tun", "ppp", "v4-", "clat", "ifb", "ip6tnl", "sit")
    /** Interface names Android uses for a hotspot this phone is hosting. */
    private val HOTSPOT_PREFIXES = listOf("ap", "swlan", "softap", "wlan1", "wigig")

    /**
     * Every local IPv4 network the phone is on: Wi-Fi it joined **and** a hotspot it is
     * hosting (where Wi-Fi itself is usually off and the default route is mobile data).
     */
    fun localNetworks(context: Context): List<LocalNet> {
        val wifi = wifiClientAddresses(context)
        val wifiAddresses = wifi.map { it.first }.toSet()
        val result = mutableListOf<LocalNet>()
        try {
            for (nif in NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()) {
                if (!nif.isUp || nif.isLoopback || nif.isPointToPoint) continue
                val name = nif.name.orEmpty()
                if (IGNORED_PREFIXES.any { name.startsWith(it) }) continue
                for (ia in nif.interfaceAddresses) {
                    val address = ia.address as? Inet4Address ?: continue
                    if (!address.isSiteLocalAddress) continue
                    val kind = when {
                        address in wifiAddresses -> LocalNet.Kind.WIFI
                        HOTSPOT_PREFIXES.any { name.startsWith(it) } -> LocalNet.Kind.HOTSPOT
                        else -> LocalNet.Kind.OTHER
                    }
                    val prefix = ia.networkPrefixLength.toInt()
                    val broadcast = ia.broadcast ?: computeBroadcast(address, prefix)
                    result += LocalNet(name, address, prefix, broadcast, kind)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Interface scan failed: ${e.message}")
        }
        // Fallback in case interface enumeration is restricted on some device.
        if (result.none { it.kind == LocalNet.Kind.WIFI }) {
            wifi.forEach { (address, prefix) ->
                if (result.none { it.address == address }) {
                    result += LocalNet("wifi", address, prefix, computeBroadcast(address, prefix), LocalNet.Kind.WIFI)
                }
            }
        }
        return result.sortedBy { it.kind.ordinal }
    }

    /**
     * Where to send DISCOVER: the broadcast address of every local network (each goes out
     * on its own interface, including a hosted hotspot) plus 255.255.255.255.
     */
    fun broadcastAddresses(nets: List<LocalNet>): List<InetAddress> =
        (nets.mapNotNull { it.broadcast } + GLOBAL_BROADCAST).distinct()

    /**
     * Every other host address on our local networks (254 on a typical home /24).
     * Sleeping phones often drop *broadcast* packets but still receive packets sent
     * directly to them, so the searcher also sends DISCOVER to each address.
     * Networks larger than [MAX_SWEEP_PREFIX] are skipped (too many addresses).
     */
    fun sweepAddresses(nets: List<LocalNet>): List<InetAddress> {
        val result = LinkedHashSet<InetAddress>()
        for (net in nets) {
            if (net.prefixLength !in MAX_SWEEP_PREFIX..30) continue
            val ip = net.address.toInt()
            val mask = -1 shl (32 - net.prefixLength)
            val base = ip and mask
            val hosts = (1 shl (32 - net.prefixLength)) - 2
            for (h in 1..hosts) {
                val candidate = base or h
                if (candidate != ip) result += candidate.toInet4()
            }
        }
        return result.toList()
    }

    private const val MAX_SWEEP_PREFIX = 22 // up to 1022 hosts

    private fun Inet4Address.toInt(): Int = address.fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xFF) }
    private fun Int.toInet4(): InetAddress =
        InetAddress.getByAddress(ByteArray(4) { i -> (this ushr (24 - 8 * i)).toByte() })

    private fun computeBroadcast(address: Inet4Address, prefix: Int): InetAddress? {
        if (prefix !in 1..30) return null
        return (address.toInt() or (-1 shl (32 - prefix)).inv()).toInet4()
    }

    /** IPv4 addresses (with prefix length) on Wi-Fi networks this phone has joined as a client. */
    private fun wifiClientAddresses(context: Context): List<Pair<Inet4Address, Int>> {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return emptyList()
        val found = mutableListOf<Pair<Inet4Address, Int>>()
        @Suppress("DEPRECATION")
        for (network in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
            val props = cm.getLinkProperties(network) ?: continue
            for (la in props.linkAddresses) {
                val a = la.address
                if (a is Inet4Address && !a.isLoopbackAddress) found += a to la.prefixLength
            }
        }
        return found
    }
}
