package com.family.mobilebeacon.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import java.net.Inet4Address
import java.net.NetworkInterface

object NetUtils {
    private const val TAG = "NetUtils"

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
                    val broadcast = ia.broadcast ?: Subnets.computeBroadcast(address, prefix)
                    result += LocalNet(name, address, prefix, broadcast, kind, label = nif.displayName ?: name)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Interface scan failed: ${e.message}")
        }
        // Fallback in case interface enumeration is restricted on some device.
        if (result.none { it.kind == LocalNet.Kind.WIFI }) {
            wifi.forEach { (address, prefix) ->
                if (result.none { it.address == address }) {
                    result += LocalNet("wifi", address, prefix, Subnets.computeBroadcast(address, prefix), LocalNet.Kind.WIFI)
                }
            }
        }
        return result.sortedBy { it.kind.ordinal }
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
