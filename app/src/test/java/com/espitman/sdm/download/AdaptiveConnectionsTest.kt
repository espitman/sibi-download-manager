package com.espitman.sdm.download

import org.junit.Assert.assertEquals
import org.junit.Test

class AdaptiveConnectionsTest {
    @Test fun increasesOnGainAndRevertsOnSlowdown() {
        val window = AdaptiveConnections(16)
        assertEquals(2, window.parallelism)
        window.sample(100, 100)
        assertEquals(4, window.parallelism)
        window.sample(200, 100)
        assertEquals(8, window.parallelism)
        window.sample(150, 100)
        assertEquals(4, window.parallelism)
        window.sample(200, 100)
        assertEquals(4, window.parallelism)
    }

    @Test fun respectsSingleConnectionAndUnevenLimits() {
        val one = AdaptiveConnections(1)
        val five = AdaptiveConnections(5)
        repeat(5) {
            one.sample(100L shl it, 1)
            five.sample(100L shl it, 1)
            assertEquals(1, one.parallelism)
        }
        assertEquals(5, five.parallelism)
    }

    @Test fun temporaryServerPenaltiesStayLocalAndRespectLowerCaps() {
        val limits = ServerLimits()
        limits.throttle("a", 8, 0)
        assertEquals(4, limits.ceiling("a", 32, 299_000_000_000L))
        assertEquals(2, limits.ceiling("a", 2, 1))
        assertEquals(8, limits.ceiling("b", 8, 1))
        assertEquals(8, limits.ceiling("a", 8, 301_000_000_000L))
    }
}
