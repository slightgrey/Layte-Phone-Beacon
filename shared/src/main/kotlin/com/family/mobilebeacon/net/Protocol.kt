package com.family.mobilebeacon.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** UDP port every beacon listens on. Searchers send to it from a random port. */
const val BEACON_PORT = 45454

private const val APP_TAG = "mobilebeacon"
private const val VERSION = 1

/** Messages exchanged between devices. Everything is a small JSON object in one UDP datagram. */
sealed class Message {
    /** Searcher → broadcast: "which beacons are out there?" */
    data class Discover(val fromId: String) : Message()

    /**
     * Beacon → searcher: reply to [Discover]. [kind] is [KIND_PHONE] or [KIND_DESKTOP].
     * [charging] and [ringing] are null when the sender is too old to report them (before 1.6).
     */
    data class Here(
        val id: String,
        val name: String,
        val model: String,
        val battery: Int,
        val kind: String = KIND_PHONE,
        val charging: Boolean? = null,
        val ringing: Boolean? = null,
        /** Can show flash messages (1.9+); null from older apps, which would drop them. */
        val messages: Boolean? = null,
        /** Sends [Seen] when a flash message's OK is tapped (1.10+); null from older apps. */
        val receipts: Boolean? = null,
    ) : Message()

    /** Searcher → beacon: start ringing. [fromName] is shown on the ringing device. */
    data class Ring(val msgId: String, val fromId: String, val fromName: String) : Message()

    /** Searcher → beacon: stop ringing. */
    data class Stop(val msgId: String, val fromId: String) : Message()

    /** A beacon whose battery is low → every other beacon: "please charge me". */
    data class BatteryLow(val msgId: String, val fromId: String, val fromName: String, val level: Int) : Message()

    /** PC → phone: show [text] in a popup until someone taps OK. */
    data class Flash(val msgId: String, val fromId: String, val fromName: String, val text: String) : Message()

    /**
     * Phone → the PC's [BEACON_PORT]: OK was tapped on flash message [msgId]. Sent a few times
     * without waiting for an ack; the PC ignores repeats.
     */
    data class Seen(val msgId: String, val fromId: String) : Message()

    /** Receiver → sender: command [msgId] was received. */
    data class Ack(val msgId: String, val id: String) : Message()

    companion object {
        const val KIND_PHONE = "phone"
        /** A desktop app: listens for alerts but has no ringer, so phones don't offer to ring it. */
        const val KIND_DESKTOP = "desktop"
    }
}

/**
 * Wire format (unchanged since v1.0, so old and new apps interoperate):
 * `{"app":"mobilebeacon","v":1,"t":"<type>", ...fields}`. Unknown fields are ignored.
 */
object Protocol {
    /** Keep datagrams well under a typical MTU. */
    const val MAX_PACKET = 1024
    private const val MAX_NAME = 40
    /** Longest flash message. Even all 3-byte characters stay well under [MAX_PACKET]. */
    const val MAX_TEXT = 200

    /** Trims a flash message to what fits: no control characters but newlines, at most [MAX_TEXT] chars. */
    fun cleanText(text: String): String {
        val cut = text.replace("\r\n", "\n").filter { it == '\n' || !it.isISOControl() }.take(MAX_TEXT)
        // Don't leave half an emoji at the end.
        return (if (cut.lastOrNull()?.isHighSurrogate() == true) cut.dropLast(1) else cut).trim()
    }

    fun encode(message: Message): ByteArray {
        val json = buildJsonObject {
            put("app", APP_TAG)
            put("v", VERSION)
            when (message) {
                is Message.Discover -> {
                    put("t", "discover"); put("from", message.fromId)
                }
                is Message.Here -> {
                    put("t", "here"); put("id", message.id)
                    put("name", message.name.take(MAX_NAME)); put("model", message.model.take(MAX_NAME))
                    put("battery", message.battery); put("kind", message.kind)
                    message.charging?.let { put("charging", it) }
                    message.ringing?.let { put("ringing", it) }
                    message.messages?.let { put("msgs", it) }
                    message.receipts?.let { put("rcpt", it) }
                }
                is Message.Seen -> {
                    put("t", "seen"); put("msg", message.msgId); put("from", message.fromId)
                }
                is Message.Flash -> {
                    put("t", "flash"); put("msg", message.msgId); put("from", message.fromId)
                    put("fromName", message.fromName.take(MAX_NAME)); put("text", cleanText(message.text))
                }
                is Message.Ring -> {
                    put("t", "ring"); put("msg", message.msgId); put("from", message.fromId)
                    put("fromName", message.fromName.take(MAX_NAME))
                }
                is Message.Stop -> {
                    put("t", "stop"); put("msg", message.msgId); put("from", message.fromId)
                }
                is Message.BatteryLow -> {
                    put("t", "battery"); put("msg", message.msgId); put("from", message.fromId)
                    put("fromName", message.fromName.take(MAX_NAME)); put("level", message.level)
                }
                is Message.Ack -> {
                    put("t", "ack"); put("msg", message.msgId); put("id", message.id)
                }
            }
        }
        return json.toString().toByteArray(Charsets.UTF_8)
    }

    /** Returns null for anything that isn't a well-formed message from this app. Never throws. */
    fun decode(data: ByteArray, length: Int = data.size): Message? {
        if (length <= 0 || length > MAX_PACKET) return null
        return try {
            val json = Json.parseToJsonElement(String(data, 0, length, Charsets.UTF_8)) as? JsonObject ?: return null
            if (json.str("app") != APP_TAG) return null
            when (json.str("t")) {
                "discover" -> Message.Discover(json.req("from"))
                "here" -> Message.Here(
                    id = json.req("id"),
                    name = json.req("name").take(MAX_NAME),
                    model = json.str("model").take(MAX_NAME),
                    battery = json.int("battery") ?: -1,
                    kind = json.str("kind").ifEmpty { Message.KIND_PHONE },
                    charging = json.bool("charging"),
                    ringing = json.bool("ringing"),
                    messages = json.bool("msgs"),
                    receipts = json.bool("rcpt"),
                )
                "seen" -> Message.Seen(json.req("msg"), json.req("from"))
                "flash" -> Message.Flash(
                    msgId = json.req("msg"),
                    fromId = json.req("from"),
                    fromName = json.str("fromName").take(MAX_NAME),
                    text = cleanText(json.str("text")).also { require(it.isNotEmpty()) { "empty text" } },
                )
                "ring" -> Message.Ring(json.req("msg"), json.req("from"), json.str("fromName").take(MAX_NAME))
                "stop" -> Message.Stop(json.req("msg"), json.req("from"))
                "battery" -> Message.BatteryLow(
                    msgId = json.req("msg"),
                    fromId = json.req("from"),
                    fromName = json.str("fromName").take(MAX_NAME),
                    level = (json.int("level") ?: -1).also { require(it in 0..100) { "bad level" } },
                )
                "ack" -> Message.Ack(json.req("msg"), json.req("id"))
                else -> null
            }
        } catch (_: IllegalArgumentException) { // includes kotlinx SerializationException
            null
        }
    }

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content.orEmpty()
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

    private fun JsonObject.req(key: String): String {
        val value = str(key)
        require(value.isNotEmpty()) { "missing $key" }
        return value
    }
}
