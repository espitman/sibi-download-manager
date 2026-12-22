package com.espitman.sdm.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.espitman.sdm.ui.theme.*

@Composable
internal fun EdgeSheet(visible: Boolean, dismiss: () -> Unit, fixed: Boolean = false,
    canDismiss: Boolean = true, fixedHeight: androidx.compose.ui.unit.Dp = 630.dp, outlined: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = { if (canDismiss) dismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window?.apply {
                setDimAmount(0f)
                setWindowAnimations(0)
            }
        }
        val motion = rememberSdmSheetMotion(visible)
        val density = LocalDensity.current
        val threshold = with(density) { 76.dp.toPx() }
        var distance by remember { mutableFloatStateOf(0f) }
        var dragging by remember { mutableStateOf(false) }
        val settled by animateFloatAsState(distance, spring(stiffness = 650f), label = "Sheet return")
        val drag = rememberDraggableState { delta -> distance = (distance + delta).coerceAtLeast(0f) }
        val outline = SdmGold.copy(alpha = .35f)
        Box(Modifier.fillMaxSize().background(sdmSheetScrim(motion.scrim))
            .clickable(remember { MutableInteractionSource() }, null, enabled = canDismiss, onClick = dismiss)
            .statusBarsPadding().imePadding().padding(top = 12.dp), contentAlignment = Alignment.BottomCenter) {
            Surface(Modifier.widthIn(max = 560.dp).fillMaxWidth().graphicsLayer {
                val offset = if (dragging || !visible) distance else settled.coerceAtLeast(0f)
                translationY = (size.height + 24.dp.toPx()) * (1f - motion.travel) + offset * motion.travel
                alpha = .72f + .28f * motion.opacity
            }.clickable(remember { MutableInteractionSource() }, null) {},
                color = sdmColor(0xFF151618, 0xFFFAF8F2), contentColor = SdmText,
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
                Column(Modifier.drawWithContent {
                    drawContent()
                    if (!outlined) return@drawWithContent
                    val stroke = 1.dp.toPx()
                    val radius = 28.dp.toPx()
                    clipRect {
                        drawRoundRect(outline, Offset(stroke / 2, stroke / 2),
                            Size(size.width - stroke, size.height + radius),
                            CornerRadius(radius - stroke / 2), style = Stroke(stroke))
                    }
                }.navigationBarsPadding().displayCutoutPadding()
                    .then(if (fixed) Modifier.height(fixedHeight) else Modifier.heightIn(max = 680.dp))) {
                    Box(Modifier.fillMaxWidth().height(36.dp)
                        .semantics { if (canDismiss) dismiss { dismiss(); true } }
                        .draggable(drag, Orientation.Vertical, enabled = canDismiss && visible,
                            onDragStarted = { distance = settled.coerceAtLeast(0f); dragging = true },
                            onDragStopped = { speed ->
                                if (distance >= threshold || (distance > threshold / 5 && speed > threshold * 10)) {
                                    dismiss()
                                } else {
                                    dragging = false
                                    distance = 0f
                                }
                            }), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(42.dp, 4.dp).background(Color(0xFF66645E), CircleShape))
                    }
                    content()
                }
            }
        }
    }
}
