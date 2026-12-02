package com.family.mobilebeacon.net

import java.net.Inet4Address
import java.net.InetAddress

/** A local network this device is on, e.g. home Wi-Fi, Ethernet, or a hotspot it hosts. */
data class LocalNet(
    /** Interface name (e.g. "wlan0", "eth3"). */
    val name: String,
    val address: Inet4Address,
    val prefixLength: Int,
    val broadcast: InetAddress?,
    val kind: Kind,
    /** Human-readable adapter name for menus, e.g. "Wi-Fi" or "Realtek USB Wireless". */
    val label: String = name,
) {
    enum class Kind { WIFI, ETHERNET, HOTSPOT, OTHER }
}

/** Address maths for the search: where to send DISCOVER on a set of local networks. */
object Subnets {
    private val GLOBAL_BROADCAST: InetAddress = InetAddress.getByName("255.255.255.255")

    /** Networks larger than this (more than 1022 hosts) are not swept address by address. */
    private const val MAX_SWEEP_PREFIX = 22

    /** The broadcast address of every network (each goes out on its own interface) plus 255.255.255.255. */
    fun broadcastAddresses(nets: List<LocalNet>): List<InetAddress> =
        (nets.mapNotNull { it.broadcast } + GLOBAL_BROADCAST).distinct()

    /**
     * Every other host address on our local networks (254 on a typical home /24).
     * Sleeping phones often drop *broadcast* packets but still receive packets sent
     * directly to them, so the searcher also sends DISCOVER to each address.
     */
    fun sweepAddresses(nets: List<LocalNet>): List<InetAddress> {
        val result = LinkedHashSet<InetAddress>()
        for (net in nets) {
            if (net.prefixLength !in MAX_SWEEP_PREFIX..30) continue
            val ip = net.address.toInt()
            val base = ip and (-1 shl (32 - net.prefixLength))
            val hosts = (1 shl (32 - net.prefixLength)) - 2
            for (h in 1..hosts) {
                val candidate = base or h
                if (candidate != ip) result += candidate.toInet4()
            }
        }
        return result.toList()
    }

    fun computeBroadcast(address: Inet4Address, prefix: Int): InetAddress? {
        if (prefix !in 1..30) return null
        return (address.toInt() or (-1 shl (32 - prefix)).inv()).toInet4()
    }

    /** True if [address] is inside [net]'s subnet. */
    fun contains(net: LocalNet, address: InetAddress): Boolean {
        val a = address as? Inet4Address ?: return false
        if (net.prefixLength !in 0..32) return false
        val mask = if (net.prefixLength == 0) 0 else -1 shl (32 - net.prefixLength)
        return (a.toInt() and mask) == (net.address.toInt() and mask)
    }

    private fun Inet4Address.toInt(): Int = address.fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xFF) }
    private fun Int.toInet4(): InetAddress =
        InetAddress.getByAddress(ByteArray(4) { i -> (this ushr (24 - 8 * i)).toByte() })
}
