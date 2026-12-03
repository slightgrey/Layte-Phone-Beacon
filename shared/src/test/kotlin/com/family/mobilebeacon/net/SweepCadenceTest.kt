package com.family.mobilebeacon.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SweepCadenceTest {
    private fun sweepRounds(intervalMs: Long, rounds: Int) =
        (0L until rounds).filter { BeaconScanner.shouldSweep(it, intervalMs) }

    @Test fun firstRoundAlwaysSweeps() {
        listOf(500L, 2_000L, 5_999L, 6_000L, 30_000L).forEach {
            assertTrue("interval $it", BeaconScanner.shouldSweep(0, it))
        }
    }

    @Test fun findScreenSweepsEveryThirdRoundSoEverySixSeconds() {
        assertEquals(listOf(0L, 3L, 6L, 9L), sweepRounds(2_000, 12))
    }

    @Test fun slowRoundsSweepEveryTime() {
        assertEquals(listOf(0L, 1L, 2L, 3L), sweepRounds(30_000, 4)) // desktop tray
        assertEquals(listOf(0L, 1L, 2L), sweepRounds(6_000, 3))
    }

    @Test fun neverLongerThanSixSecondsBetweenSweeps() {
        for (interval in listOf(500L, 1_000L, 1_500L, 2_000L, 2_500L, 4_000L, 5_000L)) {
            val rounds = sweepRounds(interval, 200)
            val longestGapMs = rounds.zipWithNext { a, b -> (b - a) * interval }.maxOrNull() ?: 0
            assertTrue("interval $interval: gap $longestGapMs", longestGapMs <= BeaconScanner.SWEEP_EVERY_MS)
        }
    }

    @Test fun staleTimeoutOutlastsTheGapBetweenSweeps() {
        assertTrue(BeaconScanner.STALE_AFTER_MS > BeaconScanner.SWEEP_EVERY_MS)
    }
}
