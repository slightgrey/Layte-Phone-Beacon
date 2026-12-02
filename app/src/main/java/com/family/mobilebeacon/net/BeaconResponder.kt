package com.family.mobilebeacon.net

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketAddress

/** What the responder announces about this phone. Read fresh for every reply. */
data class BeaconInfo(val id: String, val name: String, val model: String, val battery: Int)

/**
 * The passive half of the beacon: listens on [BEACON_PORT] and only ever *replies*.
 * It never broadcasts on its own.
 */
class BeaconResponder(
    private val info: () -> BeaconInfo,
    private val onRing: (fromName: String) -> Unit,
    private val onStop: () -> Unit,
    private val onBatteryLow: (fromId: String, fromName: String, level: Int) -> Unit,
) {
    @Volatile private var socket: DatagramSocket? = null
    private var job: Job? = null

    /** Retries of the same command (same msgId) must not restart the ring. */
    private val recentCommands = object : LinkedHashMap<String, Unit>(32, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?) = size > 32
    }

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            while (isActive) {
                try {
                    DatagramSocket(null).use { s ->
                        s.reuseAddress = true
                        s.broadcast = true
                        s.bind(InetSocketAddress(BEACON_PORT))
                        socket = s
                        Log.i(TAG, "Listening on UDP $BEACON_PORT")
                        receiveLoop(s)
                    }
                } catch (e: IOException) {
                    if (!isActive) break
                    Log.w(TAG, "Socket problem, retrying in 3s: ${e.message}")
                } finally {
                    socket = null
                }
                delay(3_000)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        socket?.close() // unblocks receive()
        socket = null
    }

    private fun CoroutineScope.receiveLoop(s: DatagramSocket) {
        val buffer = ByteArray(Protocol.MAX_PACKET)
        while (isActive) {
            val packet = DatagramPacket(buffer, buffer.size)
            s.receive(packet)
            val message = Protocol.decode(packet.data, packet.length) ?: continue
            handle(s, message, packet.socketAddress)
        }
    }

    private fun handle(s: DatagramSocket, message: Message, from: SocketAddress) {
        val me = info()
        when (message) {
            is Message.Discover -> send(s, Message.Here(me.id, me.name, me.model, me.battery), from)
            is Message.Ring -> {
                send(s, Message.Ack(message.msgId, me.id), from)
                if (firstTime(message.msgId)) onRing(message.fromName)
            }
            is Message.Stop -> {
                send(s, Message.Ack(message.msgId, me.id), from)
                if (firstTime(message.msgId)) onStop()
            }
            is Message.BatteryLow -> {
                send(s, Message.Ack(message.msgId, me.id), from)
                if (message.fromId != me.id && firstTime(message.msgId)) {
                    onBatteryLow(message.fromId, message.fromName, message.level)
                }
            }
            is Message.Here, is Message.Ack -> Unit // meant for searchers
        }
    }

    private fun firstTime(msgId: String): Boolean = synchronized(recentCommands) {
        recentCommands.put(msgId, Unit) == null
    }

    private fun send(s: DatagramSocket, message: Message, to: SocketAddress) {
        try {
            val bytes = Protocol.encode(message)
            s.send(DatagramPacket(bytes, bytes.size, to))
        } catch (e: Exception) {
            Log.w(TAG, "Reply failed: ${e.message}")
        }
    }

    private companion object {
        const val TAG = "BeaconResponder"
    }
}
