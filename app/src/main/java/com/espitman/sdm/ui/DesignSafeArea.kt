package com.espitman.sdm.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
internal fun designOverlayBottomInset(): Dp {
    val density = LocalDensity.current
    val systemInset = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    return (68.dp - systemInset).coerceAtLeast(0.dp)
}

// Header space must stay identical even when an ancestor has consumed system insets.
@Composable
internal fun designHeaderTopSpace(): Dp {
    val density = LocalDensity.current
    return with(density) { WindowInsets.statusBars.getTop(this).toDp() }
}
