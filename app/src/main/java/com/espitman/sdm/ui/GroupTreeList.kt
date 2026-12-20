package com.espitman.sdm.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.espitman.sdm.data.*
import com.espitman.sdm.ui.theme.*
import kotlinx.coroutines.delay

@Composable
internal fun GroupTreeList(tree: GroupTree, scroll: ScrollState, ids: Set<String>,
    open: (DownloadGroup) -> Unit, move: (DownloadGroup, String?) -> Unit) {
    val rows = listOf(null) + tree.ordered()
    var folded by remember { mutableStateOf(emptySet<String>()) }
    var dragged by remember(tree) { mutableStateOf<DownloadGroup?>(null) }
    var pointer by remember { mutableStateOf(Offset.Zero) }
    var start by remember { mutableIntStateOf(0) }
    val height = with(LocalDensity.current) { 52.dp.toPx() }
    val visible = rows.filter { g -> g == null || tree.chain(g).dropLast(1).none { it.id in folded } }
    val target = kotlin.math.floor((pointer.y + scroll.value - start) / height).toInt()
    val onMove by rememberUpdatedState(move)
    LaunchedEffect(dragged) {
        while (dragged != null) {
            val y = pointer.y + scroll.maxValue + scroll.viewportSize - height * visible.size - start
            if (y < height) scroll.scrollBy(-height / 10)
            if (y > scroll.viewportSize - height) scroll.scrollBy(height / 10)
            delay(24)
        }
    }
    Column(Modifier.pointerInput(tree, folded) {
        detectDragGesturesAfterLongPress(
            onDragStart = { pos ->
                start = scroll.value
                pointer = pos
                dragged = visible.getOrNull((pos.y / height).toInt())
            },
            onDragCancel = { dragged = null },
            onDragEnd = {
                val index = kotlin.math.floor((pointer.y + scroll.value - start) / height).toInt()
                val parent = visible.getOrNull(index)
                dragged?.let { g ->
                    if (index in visible.indices && tree.canMove(g, parent)) {
                        folded = folded - parent?.id.orEmpty()
                        onMove(g, parent?.id)
                    }
                }
                dragged = null
            }
        ) { change, delta -> change.consume(); pointer += delta }
    }) {
        visible.forEachIndexed { index, g ->
            val highlighted = dragged != null && target == index && tree.canMove(dragged!!, g)
            Row(Modifier.fillMaxWidth().height(52.dp)
                .background(if (highlighted) SdmSurfaceAlt else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(10.dp))
                .padding(start = (g?.let { tree.chain(it).size - 1 } ?: 0).times(16).dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (g == null) {
                    Text(if (dragged == null) "Hold and drag onto a group to move" else "Drop here for top level",
                        fontSize = 12.sp, color = if (highlighted) SdmGoldHigh else SdmMuted)
                } else {
                    val expandable = tree.children(g.id).isNotEmpty()
                    Box(Modifier.size(40.dp).clickable(expandable) {
                        folded = if (g.id in folded) folded - g.id else folded + g.id
                    }, contentAlignment = Alignment.Center) {
                        if (expandable) Text(if (g.id in folded) "▸" else "▾", color = SdmGoldHigh)
                        else Icon(SdmIcons.Layers, null, Modifier.size(16.dp), tint = SdmGoldHigh)
                    }
                    Text(g.name, Modifier.weight(1f).clickable { open(g) }.padding(vertical = 12.dp),
                        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp,
                        color = if (dragged == g || highlighted) SdmGoldHigh else SdmText)
                    Text("${tree.members(g).count(ids::contains)} files", color = SdmMuted, fontSize = 11.sp)
                    Icon(SdmIcons.Chevron, "Manage group", Modifier.size(34.dp).clickable { open(g) }.padding(9.dp), tint = SdmMuted)
                }
            }
        }
    }
}
