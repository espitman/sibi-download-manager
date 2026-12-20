package com.espitman.sdm.ui

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.abs
import kotlin.math.sign
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.espitman.sdm.ui.theme.*
import android.graphics.Bitmap
import android.graphics.Canvas
import android.webkit.WebView
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

private fun WebView.preview(): Bitmap? {
    if (width <= 0 || height <= 0) return null
    val scale = 360f / width
    val image = Bitmap.createBitmap(360, (height * scale).toInt().coerceIn(1, 540), Bitmap.Config.RGB_565)
    val canvas = Canvas(image)
    canvas.scale(scale, scale)
    canvas.translate(-scrollX.toFloat(), -scrollY.toFloat())
    draw(canvas)
    return image
}

@Composable
internal fun BrowserTabOverview(snapshot: BrowserTabsSnapshot, views: Map<String, WebView>,
    select: (String) -> Unit, close: (String) -> Unit, create: (Boolean) -> Unit, dismiss: () -> Unit) {
    var privateMode by remember { mutableStateOf(snapshot.active.isPrivate) }
    val host = rememberSdmSheetHost()
    val shown = snapshot.tabs.filter { it.isPrivate == privateMode }
    EdgeSheet(host.visible, { host.dismissThen(dismiss) }, fixed = true) {
        Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, bottom = 22.dp)) {
            Text("Tabs", fontWeight = FontWeight.Bold, fontSize = 19.sp)
            Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(false, true).forEach { mode ->
                    val selected = mode == privateMode
                    val tint = if (selected) SdmGoldHigh else SdmMuted
                    val shape = RoundedCornerShape(12.dp)
                    Row(Modifier.weight(1f).height(44.dp).clip(shape).border(1.dp, if (selected) SdmGold else SdmLine, shape)
                        .clickable { privateMode = mode }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        Icon(if (mode) SdmIcons.Lock else SdmIcons.Browser, null, Modifier.size(16.dp), tint = tint)
                        Spacer(Modifier.width(7.dp))
                        val label = if (mode) "Private" else "Regular"
                        Text("$label  ${snapshot.tabs.count { it.isPrivate == mode }}", color = tint, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (shown.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(if (privateMode) "No private tabs" else "No regular tabs", color = SdmMuted)
            } else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(shown, key = { it.id }) { tab ->
                    val image = remember(tab.id, tab.url) {
                        if (tab.isPrivate || tab.url == null) null else views[tab.id]?.preview()
                    }
                    val shape = RoundedCornerShape(16.dp)
                    SwipeableTab(
                        modifier = Modifier.animateItem(
                            fadeInSpec = null, placementSpec = tween(200), fadeOutSpec = null,
                        ),
                        onClose = { close(tab.id) },
                    ) {
                        Column(Modifier.clip(shape).background(SdmSurface)
                            .border(1.dp, if (tab.id == snapshot.activeId) SdmGold else SdmLine, shape)
                            .clickable { select(tab.id) }.padding(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(tab.title, Modifier.weight(1f).padding(start = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                IconButton({ close(tab.id) }, Modifier.size(38.dp)) { Icon(SdmIcons.Close, "Close ${tab.title}", Modifier.size(16.dp)) }
                            }
                            Box(Modifier.fillMaxWidth().aspectRatio(.94f).clip(RoundedCornerShape(12.dp)).background(SdmSurfaceAlt),
                                contentAlignment = Alignment.Center) {
                                if (image != null) Image(image.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
                                else Icon(if (tab.isPrivate) SdmIcons.Lock else SdmIcons.Browser, null, Modifier.size(30.dp), tint = SdmGoldHigh)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            BrowserPrimary(if (privateMode) "New private tab" else "New tab", SdmIcons.Add) { create(privateMode) }
        }
    }
}

@Composable
private fun SwipeableTab(modifier: Modifier, onClose: () -> Unit, content: @Composable () -> Unit) {
    var offset by remember { mutableFloatStateOf(0f) }
    var target by remember { mutableStateOf<Float?>(null) }
    val close by rememberUpdatedState(onClose)
    val exitDistance = 1.25f
    LaunchedEffect(target) {
        val end = target ?: return@LaunchedEffect
        animate(offset, end, animationSpec = tween(160)) { value, _ -> offset = value }
        if (end != 0f) close() else target = null
    }
    // Keep the moving card above both columns until it settles or exits.
    Box(modifier.zIndex(if (offset != 0f) 1f else 0f).pointerInput(Unit) {
        detectHorizontalDragGestures(
            onDragCancel = { if (target == null) target = 0f },
            onDragEnd = {
                if (target == null) {
                    target = if (abs(offset) >= .35f) offset.sign * exitDistance else 0f
                }
            },
        ) { change, distance ->
            change.consume()
            if (target == null) offset = (offset + distance / size.width).coerceIn(-exitDistance, exitDistance)
        }
    }) {
        Box(Modifier.graphicsLayer {
            translationX = size.width * offset
            alpha = 1f - abs(offset) / exitDistance
        }) { content() }
    }
}

@Composable
internal fun BrowserControls(count: Int, tabs: () -> Unit, menu: () -> Unit) {
    IconButton(tabs, Modifier.size(42.dp).semantics { contentDescription = "Tabs" }) {
        Box(Modifier.size(22.dp).border(1.6.dp, SdmText, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
            Text(count.toString(), color = SdmText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }
    IconButton(menu, Modifier.size(42.dp)) { Icon(SdmIcons.More, "Browser menu", Modifier.size(20.dp), tint = SdmText) }
}
