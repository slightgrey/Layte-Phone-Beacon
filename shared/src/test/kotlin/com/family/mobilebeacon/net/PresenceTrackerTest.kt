package com.family.mobilebeacon.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class PresenceTrackerTest {
    private val addr = InetAddress.getByName("192.168.1.20")
    private fun phone(id: String, seenAt: Long) = FoundBeacon(id, "Phone $id", "m", 50, addr, seenAt)

    /** Simulates the watcher: ticks every 15 s; [visible] decides which phones answer at each time. */
    private fun run(t: PresenceTracker, from: Long, to: Long, visible: (Long) -> List<String>): List<PresenceTracker.Event> {
        val events = mutableListOf<PresenceTracker.Event>()
        var now = from
        while (now <= to) {
            events += t.seen(visible(now).map { phone(it, now) })
            events += t.tick(now)
            now += 15_000
        }
        return events
    }

    @Test fun phoneGoesOfflineAfterTwoMinutesOnceAndComesBack() {
        val t = PresenceTracker()
        val events = run(t, 0, 600_000) { now -> if (now in 60_000..300_000) listOf("a") else listOf("a", "b") }
        val offline = events.filterIsInstance<PresenceTracker.Event.WentOffline>()
        val back = events.filterIsInstance<PresenceTracker.Event.BackOnline>()
        assertEquals(listOf("b"), offline.map { it.phone.id })
        assertEquals(listOf("b"), back.map { it.phone.id })
        assertTrue(t.offline().isEmpty())
    }

    @Test fun shortDropoutsDoNotAlert() {
        val t = PresenceTracker()
        // b misses replies for 90 s at a time (e.g. deep sleep), under the 2-minute limit
        val events = run(t, 0, 900_000) { now -> if ((now / 90_000) % 2 == 1L) listOf("a") else listOf("a", "b") }
        assertTrue(events.isEmpty())
    }

    @Test fun everyoneVanishingAtOnceIsOneAlertAboutThisDevice() {
        val t = PresenceTracker()
        val events = run(t, 0, 600_000) { now -> if (now in 100_000..400_000) emptyList() else listOf("a", "b", "c") }
        assertEquals(listOf(PresenceTracker.Event.AllGone(3), PresenceTracker.Event.AllBack), events)
    }

    @Test fun watcherSleepingIsNotReportedAsPhonesOffline() {
        val t = PresenceTracker()
        t.seen(listOf(phone("a", 0), phone("b", 0)))
        t.tick(0)
        // PC sleeps for an hour; when it wakes nobody has answered yet
        assertTrue(t.tick(3_600_000).isEmpty())
        // ...and they get a fresh 2 minutes from wake-up
        assertTrue(t.tick(3_600_000 + 60_000).isEmpty())
    }

    @Test fun singlePhoneThatIsTheOnlyOneKnownStillAlertsNormally() {
        val t = PresenceTracker()
        val events = run(t, 0, 400_000) { now -> if (now < 50_000) listOf("a") else emptyList() }
        assertEquals(1, events.filterIsInstance<PresenceTracker.Event.WentOffline>().size)
    }
}
