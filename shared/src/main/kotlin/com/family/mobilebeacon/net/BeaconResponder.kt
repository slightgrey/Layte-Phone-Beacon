package com.family.mobilebeacon.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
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
    /** Reports back when a flash message's OK is tapped (phones from 1.10). */
    val receipts: Boolean? = null,
)

/**
 * The passive half of the beacon: listens on [BEACON_PORT] and only ever *replies*.
 * It never broadcasts on its own.
 *
 * @param reuseAddress keep true on Android (fast rebind after a restart). On Windows,
 *   SO_REUSEADDR lets a second process share the port, so the desktop app passes false.
 * @param onBound called with true once listening, or false if the port couldn't be opened.
 * @param onFlash shows a flash message; [sender] is where to send [sendSeen] later. Null (the
 *   desktop) means flash messages aren't acknowledged, so a sender sees them as not delivered.
 * @param onSeen a phone tapped OK on a flash message we sent (desktop). Null ignores receipts.
 */
class BeaconResponder(
    private val info: () -> BeaconInfo,
    private val onRing: (fromName: String) -> Unit,
    private val onStop: () -> Unit,
    /** [sender] is the phone's address, e.g. for the desktop to pop up a "charge me" message on it. */
    private val onBatteryLow: (fromId: String, fromName: String, level: Int, sender: InetAddress) -> Unit,
    private val log: (String) -> Unit = {},
    private val reuseAddress: Boolean = true,
    private val onBound: (Boolean) -> Unit = {},
    private val onFlash: ((fromName: String, msgId: String, text: String, sender: InetAddress) -> Unit)? = null,
    private val onSeen: ((fromId: String, msgId: String) -> Unit)? = null,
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
                if (message.fromId != me.id) send(s, Message.Here(me.id, me.name, me.model, me.battery, me.kind, me.charging, me.ringing, me.messages, me.receipts), from)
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
                val sender = (from as? InetSocketAddress)?.address ?: return
                if (message.fromId != me.id && firstTime(message.msgId)) {
                    onBatteryLow(message.fromId, message.fromName, message.level, sender)
                }
            }
            is Message.Flash -> {
                val show = onFlash ?: return
                send(s, Message.Ack(message.msgId, me.id), from)
                val sender = (from as? InetSocketAddress)?.address ?: return
                if (firstTime(message.msgId)) show(message.fromName, message.msgId, message.text, sender)
            }
            is Message.Seen -> {
                val seen = onSeen ?: return
                if (message.fromId != me.id && firstTime("seen:" + message.msgId)) seen(message.fromId, message.msgId)
            }
            is Message.Here, is Message.Ack -> Unit // meant for searchers
        }
    }

    /**
     * Tells the PC at [to] that OK was tapped on its flash message [msgId]. Goes to the PC's
     * always-on listener ([BEACON_PORT]), which the firewall already allows for battery alerts.
     * UDP can drop a packet, so it's sent [SEEN_ATTEMPTS] times; the PC ignores repeats.
     */
    suspend fun sendSeen(msgId: String, to: InetAddress) = withContext(Dispatchers.IO) {
        val bytes = Protocol.encode(Message.Seen(msgId, info().id))
        repeat(SEEN_ATTEMPTS) { attempt ->
            val s = socket
            if (s == null) {
                log("Can't send seen receipt: not listening")
                return@withContext
            }
            try {
                s.send(DatagramPacket(bytes, bytes.size, to, BEACON_PORT))
            } catch (e: IOException) {
                log("Seen receipt failed: ${e.message}")
            }
            if (attempt < SEEN_ATTEMPTS - 1) delay(SEEN_GAP_MS)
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

    private companion object {
        const val SEEN_ATTEMPTS = 3
        const val SEEN_GAP_MS = 400L
    }
}
