package com.espitman.sdm.data

import org.junit.Assert.*
import org.junit.Test

class LockOptionsTest {
    @Test fun coldStartAndTimeouts() {
        assertFalse(LockOptions().requiresPin(null, 0))
        for (minutes in listOf(0,1,5,15)) {
            val options = LockOptions(enabled=true, minutes=minutes)
            assertTrue(options.requiresPin(null, 100))
            assertTrue(options.requiresPin(100, 99))
            val deadline = 100L + minutes * 60_000
            if (minutes > 0) assertFalse(options.requiresPin(100, deadline - 1))
            assertTrue(options.requiresPin(100, deadline))
        }
    }
}
