package com.espitman.sdm.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Test

class WindowLayoutTest {
    @Test fun shortWindows() {
        assertTrue(WindowLayout(840.dp, 390.dp).compactLandscape)
        assertFalse(WindowLayout(390.dp, 840.dp).compactLandscape)
        assertFalse(WindowLayout(540.dp, 340.dp).compactLandscape)
        assertFalse(WindowLayout(1024.dp, 400.dp).twoPanes)
    }

    @Test fun resizingAcrossPaneBoundary() {
        assertTrue(WindowLayout(960.dp, 550.dp).twoPanes)
        assertFalse(WindowLayout(959.dp, 800.dp).twoPanes)
        assertFalse(WindowLayout(1000.dp, 1200.dp).twoPanes)
        assertTrue(WindowLayout(1280.dp, 800.dp).twoPanes)
    }
}
