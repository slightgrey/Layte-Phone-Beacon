package com.family.mobilebeacon.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {
    private fun roundTrip(m: Message) = Protocol.decode(Protocol.encode(m))

    @Test fun discoverRoundTrip() {
        val m = Message.Discover("abc")
        assertEquals(m, roundTrip(m))
    }

    @Test fun hereRoundTrip() {
        val m = Message.Here("id-1", "Mia's phone", "Galaxy A15", 87)
        assertEquals(m, roundTrip(m))
    }

    @Test fun ringStopAckRoundTrip() {
        listOf(
            Message.Ring("m1", "id-2", "Dad's phone"),
            Message.Stop("m2", "id-2"),
            Message.Ack("m1", "id-1"),
            Message.BatteryLow("m3", "id-3", "Mia's phone", 10),
        ).forEach { assertEquals(it, roundTrip(it)) }
    }

    @Test fun unicodeNamesSurvive() {
        val m = Message.Here("id", "Zoë’s 📱", "Pixel", 5)
        assertEquals(m, roundTrip(m))
    }

    @Test fun longNamesAreTruncated() {
        val decoded = roundTrip(Message.Here("id", "x".repeat(200), "m", 1)) as Message.Here
        assertEquals(40, decoded.name.length)
    }

    @Test fun decodeUsesLengthNotWholeBuffer() {
        val bytes = Protocol.encode(Message.Discover("abc"))
        val buffer = bytes + ByteArray(100) { 'z'.code.toByte() }
        assertEquals(Message.Discover("abc"), Protocol.decode(buffer, bytes.size))
    }

    @Test fun garbageIsIgnored() {
        listOf(
            "",
            "hello",
            "{}",
            """{"app":"other","t":"discover","from":"x"}""",
            """{"app":"mobilebeacon","t":"unknown"}""",
            """{"app":"mobilebeacon","t":"ring"}""",
            """{"app":"mobilebeacon","t":"here","id":"x"}""",
            "[1,2,3]",
            """{"app":"mobilebeacon","t":"battery","msg":"m","from":"x","level":250}""",
        ).forEach { assertNull(it, Protocol.decode(it.toByteArray())) }
    }

    @Test fun oversizedPacketIsIgnored() {
        assertNull(Protocol.decode(ByteArray(Protocol.MAX_PACKET + 1)))
    }

    // ---- Compatibility with phones already running v1.0-1.3 (org.json wire format) -------

    @Test fun readsHereFromOlderPhonesWithoutKind() {
        val old = """{"app":"mobilebeacon","v":1,"t":"here","id":"p1","name":"Mia's phone","model":"Pixel","battery":42}"""
        assertEquals(Message.Here("p1", "Mia's phone", "Pixel", 42, Message.KIND_PHONE), Protocol.decode(old.toByteArray()))
    }

    @Test fun readsBatteryAlertFromOlderPhones() {
        val old = """{"app":"mobilebeacon","v":1,"t":"battery","msg":"m9","from":"p1","fromName":"Mia's phone","level":10}"""
        assertEquals(Message.BatteryLow("m9", "p1", "Mia's phone", 10), Protocol.decode(old.toByteArray()))
    }

    @Test fun writesTheSameKeysOlderPhonesRead() {
        val json = String(Protocol.encode(Message.Ring("m1", "pc", "Dad's PC")))
        listOf("\"app\":\"mobilebeacon\"", "\"v\":1", "\"t\":\"ring\"", "\"msg\":\"m1\"", "\"from\":\"pc\"", "\"fromName\":\"Dad's PC\"")
            .forEach { assertTrue("missing $it in $json", it in json) }
    }

    @Test fun chargingAndRingingRoundTrip() {
        val m = Message.Here("p1", "Mia's phone", "Pixel", 55, Message.KIND_PHONE, charging = true, ringing = false)
        assertEquals(m, roundTrip(m))
    }

    @Test fun olderPhonesReportUnknownChargingAndRinging() {
        val old = """{"app":"mobilebeacon","v":1,"t":"here","id":"p1","name":"n","battery":5}"""
        val here = Protocol.decode(old.toByteArray()) as Message.Here
        assertNull(here.charging)
        assertNull(here.ringing)
    }

    @Test fun unknownFieldsAreLeftOutForOlderReceivers() {
        val json = String(Protocol.encode(Message.Here("p1", "n", "m", 5)))
        assertTrue("charging" !in json && "ringing" !in json)
    }

    @Test fun desktopKindRoundTrips() {
        val m = Message.Here("pc1", "Dad's PC", "Windows", -1, Message.KIND_DESKTOP)
        assertEquals(m, roundTrip(m))
    }

    // ---- Flash messages (1.9) ---------------------------------------------------------------

    @Test fun flashRoundTrip() {
        val m = Message.Flash("m1", "pc", "Dad's PC", "Dinner is ready!\nCome down 🍝")
        assertEquals(m, roundTrip(m))
    }

    @Test fun flashTextIsTruncated() {
        val decoded = roundTrip(Message.Flash("m1", "pc", "PC", "x".repeat(500))) as Message.Flash
        assertEquals(Protocol.MAX_TEXT, decoded.text.length)
    }

    @Test fun longestFlashFitsInOnePacket() {
        // Worst realistic case: 3-byte characters and quotes that JSON must escape.
        val text = "家\"".repeat(Protocol.MAX_TEXT)
        val bytes = Protocol.encode(Message.Flash("x".repeat(36), "y".repeat(36), "z".repeat(60), text))
        assertTrue("${bytes.size} bytes", bytes.size <= Protocol.MAX_PACKET)
        assertTrue(Protocol.decode(bytes) is Message.Flash)
    }

    @Test fun flashDropsControlCharactersAndHalfEmoji() {
        assertEquals("ab\nc", Protocol.cleanText("a\u0000b\r\nc\u0007"))
        val cut = Protocol.cleanText("x".repeat(Protocol.MAX_TEXT - 1) + "📱")
        assertEquals(Protocol.MAX_TEXT - 1, cut.length)
    }

    @Test fun emptyFlashIsRejected() {
        val json = """{"app":"mobilebeacon","v":1,"t":"flash","msg":"m","from":"pc","fromName":"PC","text":"  "}"""
        assertNull(Protocol.decode(json.toByteArray()))
    }

    @Test fun messagesFlagRoundTripsAndIsNullFromOlderPhones() {
        val m = Message.Here("p1", "Mia's phone", "Pixel", 55, messages = true)
        assertEquals(m, roundTrip(m))
        val old = """{"app":"mobilebeacon","v":1,"t":"here","id":"p1","name":"n","battery":5}"""
        assertNull((Protocol.decode(old.toByteArray()) as Message.Here).messages)
    }

    // ---- Seen receipts (1.10) --------------------------------------------------------------

    @Test fun seenRoundTrip() {
        val m = Message.Seen("m1", "p1")
        assertEquals(m, roundTrip(m))
    }

    @Test fun seenNeedsMessageAndSender() {
        listOf(
            """{"app":"mobilebeacon","v":1,"t":"seen","from":"p1"}""",
            """{"app":"mobilebeacon","v":1,"t":"seen","msg":"m1"}""",
        ).forEach { assertNull(it, Protocol.decode(it.toByteArray())) }
    }

    @Test fun receiptsFlagRoundTripsAndIsNullFromOlderPhones() {
        val m = Message.Here("p1", "Mia's phone", "Pixel", 55, messages = true, receipts = true)
        assertEquals(m, roundTrip(m))
        val v19 = """{"app":"mobilebeacon","v":1,"t":"here","id":"p1","name":"n","battery":5,"msgs":true}"""
        val here = Protocol.decode(v19.toByteArray()) as Message.Here
        assertEquals(true, here.messages)
        assertNull(here.receipts)
    }

    @Test fun nullAndWrongTypesAreRejectedNotCrashing() {
        listOf(
            """{"app":"mobilebeacon","t":"discover","from":null}""",
            """{"app":"mobilebeacon","t":"battery","msg":"m","from":"x","level":"lots"}""",
            """{"app":"mobilebeacon","t":{"nested":true}}""",
        ).forEach { assertNull(it, Protocol.decode(it.toByteArray())) }
    }
}
