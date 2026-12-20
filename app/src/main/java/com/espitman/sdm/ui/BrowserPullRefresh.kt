package com.espitman.sdm.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.espitman.sdm.ui.theme.SdmGoldHigh
import com.espitman.sdm.ui.theme.SdmSurface
import kotlin.math.abs

internal class BrowserPullRefresh {
    var refreshing by mutableStateOf(false)
    var progress by mutableFloatStateOf(0f)
}

internal fun Modifier.browserPullRefresh(
    state: BrowserPullRefresh, atTop: () -> Boolean, reload: () -> Unit,
) = pointerInput(state) {
    val threshold = 86.dp.toPx()
    val slop = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (state.refreshing || !atTop()) return@awaitEachGesture
        var pulling = false
        try {
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull() ?: break
                if (change.isConsumed || change.id != down.id) break
                if (!change.pressed) {
                    if (pulling && change.changedToUp() && state.progress >= 1f && atTop()) {
                        state.refreshing = true
                        reload()
                    }
                    break
                }
                val delta = change.position - down.position
                if (!pulling) {
                    if (delta.getDistance() <= slop) continue
                    if (delta.y <= abs(delta.x) || !atTop() ||
                        change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis) break
                    pulling = true
                }
                change.consume()
                state.progress = ((delta.y - slop) / threshold).coerceIn(0f, 1f)
            }
        } finally {
            state.progress = 0f
        }
    }
}

@Composable
internal fun BoxScope.BrowserRefreshIndicator(state: BrowserPullRefresh) {
    val fraction = if (state.refreshing) 1f else state.progress
    if (fraction <= 0f) return
    Surface(Modifier.align(Alignment.TopCenter).offset(y = (fraction * 56 - 40).dp),
        shape = CircleShape, color = SdmSurface, shadowElevation = 4.dp) {
        val ring = Modifier.padding(10.dp).size(22.dp)
        if (state.refreshing) CircularProgressIndicator(ring, color = SdmGoldHigh, strokeWidth = 2.dp)
        else CircularProgressIndicator({ fraction }, ring, color = SdmGoldHigh, strokeWidth = 2.dp)
    }
}
