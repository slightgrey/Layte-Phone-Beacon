package com.family.mobilebeacon.net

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
import java.net.PortUnreachableException
import java.net.SocketAddress

/** What the responder announces about this device. Read fresh for every reply. */
data class BeaconInfo(
    val id: String,
    val name: String,
    val model: String,
    val battery: Int,
    val kind: String = Message.KIND_PHONE,
    /** Plugged into a charger (null = unknown, e.g. a desktop). */
    val charging: Boolean? = null,
    /** Ringing right now, so searchers can update their Ring/Stop button. */
    val ringing: Boolean? = null,
    /** Shows flash messages from the PC (phones from 1.9). */
    val messages: Boolean? = null,
)

/**
 * The passive half of the beacon: listens on [BEACON_PORT] and only ever *replies*.
 * It never broadcasts on its own.
 *
 * @param reuseAddress keep true on Android (fast rebind after a restart). On Windows,
 *   SO_REUSEADDR lets a second process share the port, so the desktop app passes false.
 * @param onBound called with true once listening, or false if the port couldn't be opened.
 * @param onFlash shows a flash message. Null (the desktop) means flash messages aren't
 *   acknowledged, so a sender sees them as not delivered.
 */
class BeaconResponder(
    private val info: () -> BeaconInfo,
    private val onRing: (fromName: String) -> Unit,
    private val onStop: () -> Unit,
    private val onBatteryLow: (fromId: String, fromName: String, level: Int) -> Unit,
    private val log: (String) -> Unit = {},
    private val reuseAddress: Boolean = true,
    private val onBound: (Boolean) -> Unit = {},
    private val onFlash: ((fromName: String, msgId: String, text: String) -> Unit)? = null,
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
                        s.reuseAddress = reuseAddress
                        s.broadcast = true
                        s.bind(InetSocketAddress(BEACON_PORT))
                        socket = s
                        log("Listening on UDP $BEACON_PORT")
                        onBound(true)
                        receiveLoop(s)
                    }
                } catch (e: IOException) {
                    if (!isActive) break
                    onBound(false)
                    log("Socket problem, retrying in 3s: ${e.message}")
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
            try {
                s.receive(packet)
            } catch (_: PortUnreachableException) {
                continue // Windows: a reply we sent bounced; keep listening
            }
            val message = Protocol.decode(packet.data, packet.length) ?: continue
            handle(s, message, packet.socketAddress)
        }
    }

    private fun handle(s: DatagramSocket, message: Message, from: SocketAddress) {
        val me = info()
        when (message) {
            is Message.Discover ->
                if (message.fromId != me.id) send(s, Message.Here(me.id, me.name, me.model, me.battery, me.kind, me.charging, me.ringing, me.messages), from)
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
            is Message.Flash -> {
                val show = onFlash ?: return
                send(s, Message.Ack(message.msgId, me.id), from)
                if (firstTime(message.msgId)) show(message.fromName, message.msgId, message.text)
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
            log("Reply failed: ${e.message}")
        }
    }
}
