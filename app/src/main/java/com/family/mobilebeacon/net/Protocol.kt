package com.family.mobilebeacon.net

import org.json.JSONException
import org.json.JSONObject

/** UDP port every beacon listens on. Searchers send to it from a random port. */
const val BEACON_PORT = 45454

private const val APP_TAG = "mobilebeacon"
private const val VERSION = 1

/** Messages exchanged between phones. Everything is a small JSON object in one UDP datagram. */
sealed class Message {
    /** Searcher → broadcast: "which beacons are out there?" */
    data class Discover(val fromId: String) : Message()

    /** Beacon → searcher: reply to [Discover]. */
    data class Here(val id: String, val name: String, val model: String, val battery: Int) : Message()

    /** Searcher → beacon: start ringing. [fromName] is shown on the ringing phone. */
    data class Ring(val msgId: String, val fromId: String, val fromName: String) : Message()

    /** Searcher → beacon: stop ringing. */
    data class Stop(val msgId: String, val fromId: String) : Message()

    /** A beacon whose battery is low → every other beacon: "please charge me". */
    data class BatteryLow(val msgId: String, val fromId: String, val fromName: String, val level: Int) : Message()

    /** Receiver → sender: command [msgId] was received. */
    data class Ack(val msgId: String, val id: String) : Message()
}

object Protocol {
    /** Keep datagrams well under a typical MTU. */
    const val MAX_PACKET = 1024
    private const val MAX_NAME = 40

    fun encode(message: Message): ByteArray {
        val json = JSONObject().put("app", APP_TAG).put("v", VERSION)
        when (message) {
            is Message.Discover -> json.put("t", "discover").put("from", message.fromId)
            is Message.Here -> json.put("t", "here")
                .put("id", message.id)
                .put("name", message.name.take(MAX_NAME))
                .put("model", message.model.take(MAX_NAME))
                .put("battery", message.battery)
            is Message.Ring -> json.put("t", "ring")
                .put("msg", message.msgId)
                .put("from", message.fromId)
                .put("fromName", message.fromName.take(MAX_NAME))
            is Message.Stop -> json.put("t", "stop").put("msg", message.msgId).put("from", message.fromId)
            is Message.BatteryLow -> json.put("t", "battery")
                .put("msg", message.msgId)
                .put("from", message.fromId)
                .put("fromName", message.fromName.take(MAX_NAME))
                .put("level", message.level)
            is Message.Ack -> json.put("t", "ack").put("msg", message.msgId).put("id", message.id)
        }
        return json.toString().toByteArray(Charsets.UTF_8)
    }

    /** Returns null for anything that isn't a well-formed message from this app. Never throws. */
    fun decode(data: ByteArray, length: Int = data.size): Message? {
        if (length <= 0 || length > MAX_PACKET) return null
        return try {
            val json = JSONObject(String(data, 0, length, Charsets.UTF_8))
            if (json.optString("app") != APP_TAG) return null
            when (json.optString("t")) {
                "discover" -> Message.Discover(json.req("from"))
                "here" -> Message.Here(
                    id = json.req("id"),
                    name = json.req("name").take(MAX_NAME),
                    model = json.optString("model").take(MAX_NAME),
                    battery = json.optInt("battery", -1),
                )
                "ring" -> Message.Ring(json.req("msg"), json.req("from"), json.optString("fromName").take(MAX_NAME))
                "stop" -> Message.Stop(json.req("msg"), json.req("from"))
                "battery" -> Message.BatteryLow(
                    msgId = json.req("msg"),
                    fromId = json.req("from"),
                    fromName = json.optString("fromName").take(MAX_NAME),
                    level = json.optInt("level", -1).also { require(it in 0..100) { "bad level" } },
                )
                "ack" -> Message.Ack(json.req("msg"), json.req("id"))
                else -> null
            }
        } catch (_: JSONException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun JSONObject.req(key: String): String {
        val value = optString(key)
        require(value.isNotEmpty()) { "missing $key" }
        return value
    }
}
