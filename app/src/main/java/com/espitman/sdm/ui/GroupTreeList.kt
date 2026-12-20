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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.clip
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
    val rows = tree.ordered()
    var folded by remember { mutableStateOf(emptySet<String>()) }
    var dragged by remember(tree) { mutableStateOf<DownloadGroup?>(null) }
    var pointer by remember { mutableStateOf(Offset.Zero) }
    var start by remember { mutableIntStateOf(0) }
    val height = with(LocalDensity.current) { 56.dp.roundToPx().toFloat() }
    val visible = rows.filter { g -> tree.chain(g).dropLast(1).none { it.id in folded } }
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
    val shape = RoundedCornerShape(16.dp)
    val line = SdmLine
    val branch = SdmGold.copy(alpha = .46f)
    val droppingAtRoot = dragged?.let { target == -1 && tree.canMove(it, null) } == true
    Row(Modifier.fillMaxWidth().height(38.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Icon(SdmIcons.Reorder, null, Modifier.size(15.dp), tint = if (droppingAtRoot) SdmGoldHigh else SdmMuted)
        Text(if (dragged == null) "Hold and drag to move" else "Drop here for top level",
            color = if (droppingAtRoot) SdmGoldHigh else SdmMuted, fontSize = 11.sp)
    }
    Column(Modifier.clip(shape).background(SdmSurface).border(1.dp, SdmLine, shape).pointerInput(tree, folded) {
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
                    if (index in -1..visible.lastIndex && tree.canMove(g, parent)) {
                        folded = folded - parent?.id.orEmpty()
                        onMove(g, parent?.id)
                    }
                }
                dragged = null
            }
        ) { change, delta -> change.consume(); pointer += delta }
    }) {
        visible.forEachIndexed { index, g ->
            val highlighted = dragged?.let { target == index && tree.canMove(it, g) } == true
            val chain = tree.chain(g)
            val depth = chain.lastIndex
            val expanded = tree.children(g.id).isNotEmpty() && g.id !in folded
            val continuing = chain.map { tree.children(it.parent).lastOrNull()?.id != it.id }
            Row(Modifier.fillMaxWidth().height(56.dp)
                .background(if (highlighted) SdmSurfaceAlt else androidx.compose.ui.graphics.Color.Transparent)
                .drawBehind {
                    val middle = size.height / 2
                    val step = 24.dp.toPx()
                    val first = 24.dp.toPx()
                    val stroke = 1.dp.toPx()
                    if (index > 0) drawLine(line, Offset(first + depth * step + 18.dp.toPx(), 0f),
                        Offset(size.width - 14.dp.toPx(), 0f), stroke)
                    for (level in 0 until depth) {
                        val x = first + step * level
                        if (level == depth - 1) {
                            drawLine(branch, Offset(x, 0f), Offset(x, middle), stroke)
                            drawLine(branch, Offset(x, middle), Offset(x + step - 11.dp.toPx(), middle), stroke)
                        }
                        if (continuing[level + 1]) drawLine(branch, Offset(x, if (level == depth - 1) middle else 0f),
                            Offset(x, size.height), stroke)
                    }
                    val x = first + step * depth
                    if (expanded) drawLine(branch, Offset(x, middle + 11.dp.toPx()), Offset(x, size.height), stroke)
                }
                .clickable { open(g) }.padding(start = (depth * 24).dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (tree.children(g.id).isNotEmpty()) {
                    Box(Modifier.size(48.dp).clickable {
                        folded = if (expanded) folded + g.id else folded - g.id
                    }, contentAlignment = Alignment.Center) {
                        Icon(SdmIcons.Chevron, if (expanded) "Collapse" else "Expand",
                            Modifier.size(18.dp).rotate(if (expanded) 90f else 0f), tint = SdmGoldHigh)
                    }
                } else Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    Icon(SdmIcons.Layers, null, Modifier.size(18.dp), tint = SdmGoldHigh)
                }
                Text(g.name, Modifier.weight(1f), fontWeight = FontWeight.Bold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, fontSize = 14.sp,
                    color = if (dragged == g || highlighted) SdmGoldHigh else SdmText)
                Text("${tree.members(g).count(ids::contains)} files", color = SdmMuted, fontSize = 12.sp)
                Spacer(Modifier.width(10.dp))
                Icon(SdmIcons.Chevron, "Manage group", Modifier.size(16.dp), tint = SdmMuted)
            }
        }
    }
}
