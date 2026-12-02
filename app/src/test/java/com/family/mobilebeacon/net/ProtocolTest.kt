package com.family.mobilebeacon.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
