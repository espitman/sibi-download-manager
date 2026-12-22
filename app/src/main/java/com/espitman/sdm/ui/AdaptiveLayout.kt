package com.espitman.sdm.ui

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal data class WindowLayout(val width: Dp, val height: Dp) {
    val compactLandscape = width >= 560.dp && height < 480.dp
    val twoPanes = width >= 960.dp && height >= 550.dp && width > height
}

internal val LocalWindowLayout = compositionLocalOf { WindowLayout(0.dp, 0.dp) }
