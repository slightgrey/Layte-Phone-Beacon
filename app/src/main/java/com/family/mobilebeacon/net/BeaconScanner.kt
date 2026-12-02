package com.family.mobilebeacon.net

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** A phone that answered our search. */
data class FoundBeacon(
    val id: String,
    val name: String,
    val model: String,
    val battery: Int,
    val address: InetAddress,
    val lastSeenMs: Long,
)

/**
 * The searching half: while running, broadcasts DISCOVER every [DISCOVER_INTERVAL_MS]
 * and keeps a live list of beacons that reply. Also sends RING / STOP with ack + retry.
 */
class BeaconScanner(
    context: Context,
    private val selfId: suspend () -> String,
    private val selfName: suspend () -> String,
) {
    private val appContext = context.applicationContext
    private val _beacons = MutableStateFlow<List<FoundBeacon>>(emptyList())
    val beacons: StateFlow<List<FoundBeacon>> = _beacons.asStateFlow()

    private val pendingAcks = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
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
                Log.w(TAG, "Could not open search socket: ${e.message}")
                return@launch
            }
            socket = s
            val receiver = launch { receiveLoop(s) }
            try {
                val me = selfId()
                while (isActive) {
                    sendDiscover(s, me)
                    prune()
                    delay(DISCOVER_INTERVAL_MS)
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

    /** Tells [target] that this phone's battery is at [level]%. Returns true if acknowledged. */
    suspend fun sendBatteryLow(target: FoundBeacon, level: Int): Boolean {
        val me = selfId()
        val name = selfName()
        return sendWithAck(target) { msgId -> Message.BatteryLow(msgId, me, name, level) }
    }

    private suspend fun sendWithAck(target: FoundBeacon, build: (msgId: String) -> Message): Boolean = withContext(Dispatchers.IO) {
        val s = socket ?: return@withContext false
        val msgId = UUID.randomUUID().toString()
        val bytes = Protocol.encode(build(msgId))
        val ack = CompletableDeferred<Unit>()
        pendingAcks[msgId] = ack
        try {
            repeat(COMMAND_ATTEMPTS) {
                try {
                    s.send(DatagramPacket(bytes, bytes.size, target.address, BEACON_PORT))
                } catch (e: IOException) {
                    Log.w(TAG, "Command send failed: ${e.message}")
                }
                if (withTimeoutOrNull(COMMAND_RETRY_MS) { ack.await() } != null) return@withContext true
            }
            false
        } finally {
            pendingAcks.remove(msgId)
        }
    }

    private fun sendDiscover(s: DatagramSocket, me: String) {
        val bytes = Protocol.encode(Message.Discover(me))
        val nets = NetUtils.localNetworks(appContext)
        // Broadcast first (fast, reaches awake phones), then a direct sweep: sleeping
        // phones often filter broadcasts but still receive packets addressed to them.
        val targets = NetUtils.broadcastAddresses(nets) + NetUtils.sweepAddresses(nets)
        var failures = 0
        for (address in targets) {
            try {
                s.send(DatagramPacket(bytes, bytes.size, address, BEACON_PORT))
            } catch (e: IOException) {
                failures++
            }
        }
        if (failures > 0) Log.d(TAG, "Discover: $failures of ${targets.size} sends failed")
    }

    private suspend fun receiveLoop(s: DatagramSocket) {
        val me = selfId()
        val buffer = ByteArray(Protocol.MAX_PACKET)
        while (!s.isClosed) {
            val packet = DatagramPacket(buffer, buffer.size)
            try {
                s.receive(packet)
            } catch (_: IOException) {
                break // socket closed by stop()
            }
            when (val m = Protocol.decode(packet.data, packet.length)) {
                is Message.Here -> if (m.id != me) upsert(m, packet.address)
                is Message.Ack -> pendingAcks[m.msgId]?.complete(Unit)
                else -> Unit
            }
        }
    }

    private fun upsert(here: Message.Here, address: InetAddress) {
        val found = FoundBeacon(here.id, here.name, here.model, here.battery, address, System.currentTimeMillis())
        _beacons.update { list ->
            (list.filterNot { it.id == here.id } + found).sortedBy { it.name.lowercase() }
        }
    }

    private fun prune() {
        val cutoff = System.currentTimeMillis() - STALE_AFTER_MS
        _beacons.update { list -> list.filter { it.lastSeenMs >= cutoff } }
    }

    companion object {
        private const val TAG = "BeaconScanner"
        const val DISCOVER_INTERVAL_MS = 2_000L
        const val STALE_AFTER_MS = 6_500L
        private const val COMMAND_ATTEMPTS = 3
        private const val COMMAND_RETRY_MS = 500L
    }
}
