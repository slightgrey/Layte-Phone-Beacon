package com.family.mobilebeacon.net

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.PortUnreachableException
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** A device that answered our search. */
data class FoundBeacon(
    val id: String,
    val name: String,
    val model: String,
    val battery: Int,
    val address: InetAddress,
    val lastSeenMs: Long,
    val kind: String = Message.KIND_PHONE,
    /** Plugged into a charger; null if the device doesn't report it (app before 1.6). */
    val charging: Boolean? = null,
    /** Ringing right now; null if the device doesn't report it (app before 1.6). */
    val ringing: Boolean? = null,
    /** Shows flash messages; null if the device doesn't report it (app before 1.9). */
    val messages: Boolean? = null,
    /** Reports when OK is tapped on a flash message; null if the app is older than 1.10. */
    val receipts: Boolean? = null,
) {
    /** Desktops listen for alerts but can't ring. */
    val canRing: Boolean get() = kind != Message.KIND_DESKTOP

    /** Phones from 1.9 show flash messages; older ones would silently drop them. */
    val canMessage: Boolean get() = messages == true

    /** Phones from 1.10 say when their OK is tapped, so "Seen" can be shown. */
    val sendsReceipts: Boolean get() = receipts == true

    /**
     * True if this device has reported "not ringing" in a reply that arrived well after we
     * rang it at [rangAtMs], i.e. it was stopped on the phone, by its timeout, or by another device.
     * The grace period skips replies that were already on their way when we rang.
     */
    fun stoppedRingingSince(rangAtMs: Long): Boolean = ringing == false && lastSeenMs > rangAtMs + RING_SYNC_GRACE_MS

    companion object {
        const val RING_SYNC_GRACE_MS = 2_500L
    }
}

/**
 * The searching half: while running, sends DISCOVER every [DISCOVER_INTERVAL_MS] and keeps a
 * live list of beacons that reply. Also sends RING / STOP / battery alerts with ack + retry.
 *
 * @param networks the local networks to search, re-read before every round, so adapters that
 *   come and go (or a network filter chosen by the user) take effect straight away.
 */
class BeaconScanner(
    private val networks: () -> List<LocalNet>,
    private val selfId: suspend () -> String,
    private val selfName: suspend () -> String,
    private val log: (String) -> Unit = {},
    /** How long a beacon stays listed after its last reply. Longer = steadier on flaky Wi-Fi. */
    private val staleAfterMs: Long = STALE_AFTER_MS,
) {
    private val _beacons = MutableStateFlow<List<FoundBeacon>>(emptyList())
    val beacons: StateFlow<List<FoundBeacon>> = _beacons.asStateFlow()

    private val pendingAcks = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    /** Time between search rounds. Changing it takes effect immediately (the current wait is cut short). */
    private val interval = MutableStateFlow(DISCOVER_INTERVAL_MS)
    fun setInterval(ms: Long) {
        interval.value = ms.coerceAtLeast(500)
    }
    @Volatile private var socket: DatagramSocket? = null
    private var job: Job? = null

    val isRunning: Boolean get() = job?.isActive == true

    fun start(scope: CoroutineScope) {
        if (isRunning) return
        job = scope.launch(Dispatchers.IO) {
            val s = try {
                DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    bind(InetSocketAddress(0)) // any free port; replies come back here
                }
            } catch (e: IOException) {
                log("Could not open search socket: ${e.message}")
                return@launch
            }
            socket = s
            val receiver = launch { receiveLoop(s) }
            try {
                val me = selfId()
                var round = 0L // restarts at 0 after refresh(), so the first round always sweeps
                while (isActive) {
                    sendDiscover(s, me, sweep = shouldSweep(round++, interval.value))
                    prune()
                    val current = interval.value
                    // Sleep for the interval, or wake early if it's changed (e.g. the window opened).
                    withTimeoutOrNull(current) { interval.first { it != current } }
                }
            } finally {
                receiver.cancel()
                s.close()
                if (socket === s) socket = null
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        socket?.close() // unblocks receive(); the job's finally clears the field
    }

    /** Forget everyone and search again immediately. */
    fun refresh(scope: CoroutineScope) {
        _beacons.value = emptyList()
        stop()
        start(scope)
    }

    /** Sends RING (or STOP) and waits for the beacon's ACK. Returns true if it was acknowledged. */
    suspend fun sendCommand(target: FoundBeacon, ring: Boolean): Boolean {
        val me = selfId()
        val name = selfName()
        return sendWithAck(target) { msgId -> if (ring) Message.Ring(msgId, me, name) else Message.Stop(msgId, me) }
    }

    /** Tells [target] that this device's battery is at [level]%. Returns true if acknowledged. */
    suspend fun sendBatteryLow(target: FoundBeacon, level: Int): Boolean {
        val me = selfId()
        val name = selfName()
        return sendWithAck(target) { msgId -> Message.BatteryLow(msgId, me, name, level) }
    }

    /**
     * Sends a flash message to [target]. Returns true if the phone acknowledged it. Its later
     * "seen" receipt carries [msgId].
     */
    suspend fun sendFlash(target: FoundBeacon, text: String, msgId: String = UUID.randomUUID().toString()): Boolean =
        sendFlash(target.address, text, msgId)

    /**
     * Sends a flash message straight to [address], e.g. a phone that just sent us its low-battery
     * alert. Works even while not searching (then it uses a one-off socket).
     */
    suspend fun sendFlash(address: InetAddress, text: String, msgId: String = UUID.randomUUID().toString()): Boolean {
        val me = selfId()
        val name = selfName()
        return sendWithAck(address, msgId) { id -> Message.Flash(id, me, name, text) }
    }

    private suspend fun sendWithAck(
        target: FoundBeacon,
        msgId: String = UUID.randomUUID().toString(),
        build: (msgId: String) -> Message,
    ): Boolean = sendWithAck(target.address, msgId, build)

    private suspend fun sendWithAck(
        address: InetAddress,
        msgId: String,
        build: (msgId: String) -> Message,
    ): Boolean =
        withContext(Dispatchers.IO) {
            val bytes = Protocol.encode(build(msgId))
            val s = socket ?: return@withContext sendWithAckOnce(address, bytes, msgId)
            val ack = CompletableDeferred<Unit>()
            pendingAcks[msgId] = ack
            try {
                repeat(COMMAND_ATTEMPTS) {
                    try {
                        s.send(DatagramPacket(bytes, bytes.size, address, BEACON_PORT))
                    } catch (e: IOException) {
                        log("Command send failed: ${e.message}")
                    }
                    if (withTimeoutOrNull(COMMAND_RETRY_MS) { ack.await() } != null) return@withContext true
                }
                false
            } finally {
                pendingAcks.remove(msgId)
            }
        }

    /**
     * Not searching right now (e.g. the desktop in the tray with offline alerts off), so there's
     * no socket or receive loop: send from a one-off socket and listen for the ACK on it.
     */
    private fun sendWithAckOnce(address: InetAddress, bytes: ByteArray, msgId: String): Boolean = try {
        DatagramSocket().use { s ->
            val buffer = ByteArray(Protocol.MAX_PACKET)
            repeat(COMMAND_ATTEMPTS) {
                try {
                    s.send(DatagramPacket(bytes, bytes.size, address, BEACON_PORT))
                } catch (e: IOException) {
                    log("Command send failed: ${e.message}")
                }
                val deadline = System.currentTimeMillis() + COMMAND_RETRY_MS
                while (true) {
                    val left = deadline - System.currentTimeMillis()
                    if (left <= 0) break
                    s.soTimeout = left.toInt()
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        s.receive(packet)
                    } catch (_: SocketTimeoutException) {
                        break
                    } catch (_: PortUnreachableException) {
                        continue
                    }
                    val m = Protocol.decode(packet.data, packet.length)
                    if (m is Message.Ack && m.msgId == msgId) return true
                }
            }
            false
        }
    } catch (e: IOException) {
        log("Could not open a socket to send: ${e.message}")
        false
    }

    /**
     * Broadcast every round (cheap, reaches awake phones at once). The direct sweep of every
     * address, which is what reaches sleeping phones, only when [sweep] is true.
     */
    private fun sendDiscover(s: DatagramSocket, me: String, sweep: Boolean) {
        val bytes = Protocol.encode(Message.Discover(me))
        val nets = networks()
        val targets = Subnets.broadcastAddresses(nets) + if (sweep) Subnets.sweepAddresses(nets) else emptyList()
        var failures = 0
        for (address in targets) {
            try {
                s.send(DatagramPacket(bytes, bytes.size, address, BEACON_PORT))
            } catch (_: IOException) {
                failures++
            }
        }
        if (failures > 0) log("Discover: $failures of ${targets.size} sends failed")
    }

    private suspend fun receiveLoop(s: DatagramSocket) {
        val me = selfId()
        val buffer = ByteArray(Protocol.MAX_PACKET)
        while (!s.isClosed) {
            val packet = DatagramPacket(buffer, buffer.size)
            try {
                s.receive(packet)
            } catch (_: PortUnreachableException) {
                continue // Windows reports ICMP "port unreachable" from hosts that aren't beacons
            } catch (_: IOException) {
                if (s.isClosed) break else continue
            }
            when (val m = Protocol.decode(packet.data, packet.length)) {
                is Message.Here -> if (m.id != me) upsert(m, packet.address)
                is Message.Ack -> pendingAcks[m.msgId]?.complete(Unit)
                else -> Unit
            }
        }
    }

    private fun upsert(here: Message.Here, address: InetAddress) {
        val found = FoundBeacon(
            here.id, here.name, here.model, here.battery, address, System.currentTimeMillis(),
            here.kind, here.charging, here.ringing, here.messages, here.receipts,
        )
        _beacons.update { list ->
            (list.filterNot { it.id == here.id } + found).sortedBy { it.name.lowercase() }
        }
    }

    private fun prune() {
        // Never prune faster than we search, or everyone would vanish between slow rounds.
        val cutoff = System.currentTimeMillis() - maxOf(staleAfterMs, interval.value * 5 / 2)
        _beacons.update { list -> list.filter { it.lastSeenMs >= cutoff } }
    }

    companion object {
        const val DISCOVER_INTERVAL_MS = 2_000L
        /** Sleeping phones only answer the direct sweep, so it must run at least this often. */
        const val SWEEP_EVERY_MS = 6_000L
        /** Comfortably longer than [SWEEP_EVERY_MS], so a sleeping phone isn't dropped between sweeps. */
        const val STALE_AFTER_MS = 10_000L

        /**
         * Whether search round [round] (0 = first) should include the direct sweep, given the
         * time between rounds. Short intervals (the Find screen's 2 s) sweep every ~6 s; rounds
         * that are already 6 s or more apart (the desktop tray's 30 s) sweep every time.
         */
        fun shouldSweep(round: Long, intervalMs: Long): Boolean {
            // Rounded down, so the gap between sweeps never exceeds SWEEP_EVERY_MS.
            val every = maxOf(1L, SWEEP_EVERY_MS / intervalMs.coerceAtLeast(1))
            return round % every == 0L
        }
        private const val COMMAND_ATTEMPTS = 3
        private const val COMMAND_RETRY_MS = 500L
    }
}
