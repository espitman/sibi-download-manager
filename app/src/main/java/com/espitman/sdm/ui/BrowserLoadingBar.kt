package com.espitman.sdm.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import com.espitman.sdm.ui.theme.SdmGold
import com.espitman.sdm.ui.theme.SdmLine

@Composable
internal fun BrowserLoadingBar(progress: Int) {
    val width = remember { Animatable(0f) }
    val opacity = remember { Animatable(0f) }
    LaunchedEffect(progress) {
        if (progress < 100) {
            val target = progress.coerceAtLeast(5) / 100f
            if (width.value > target) width.snapTo(0f)
            opacity.snapTo(1f)
            width.animateTo(target, tween(120))
        } else if (opacity.value > 0f) {
            width.animateTo(1f, tween(120))
            opacity.animateTo(0f, tween(180))
        }
    }
    val line = SdmLine
    val gold = SdmGold
    Canvas(Modifier.fillMaxWidth().height(2.dp)) {
        drawRect(line, size = Size(size.width, 1.dp.toPx()))
        drawRect(gold, size = Size(size.width * width.value, size.height), alpha = opacity.value)
    }
}
