package com.espitman.sdm.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.espitman.sdm.data.*
import com.espitman.sdm.ui.theme.*
import kotlinx.coroutines.*

internal class GroupChoice(val path: String, val select: (String) -> Unit)

@Composable
internal fun AddGroupField(path: String, enabled: Boolean, open: (GroupChoice) -> Unit, select: (String) -> Unit) {
    val focus = LocalFocusManager.current
    val shape = RoundedCornerShape(14.dp)
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(shape).border(1.dp, SdmLine, shape)
        .clickable(enabled) { focus.clearFocus(); open(GroupChoice(path, select)) }.padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(SdmIcons.Layers, null, Modifier.size(19.dp), tint = SdmGoldHigh)
        Column(Modifier.weight(1f)) {
            Text("Download group", fontWeight = FontWeight.Bold, fontSize = 12.sp)
            Text(path.ifBlank { "Choose or create a group" }, color = if (path.isBlank()) SdmMuted else SdmGoldHigh,
                fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Icon(SdmIcons.Chevron, null, Modifier.size(16.dp), tint = SdmMuted)
    }
}

@Composable
internal fun ColumnScope.AddGroupPicker(choice: GroupChoice, back: () -> Unit) {
    val store = DownloadGroups.get(LocalContext.current)
    val groups by store.groups.collectAsState()
    val tree = remember(groups) { GroupTree(groups) }
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var folded by remember { mutableStateOf(emptySet<String>()) }
    var parent by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    val creating = parent != null
    val prefix = groups.find { it.id == parent }?.let(tree::path)
    fun choose(path: String) { choice.select(path); back() }
    Column(Modifier.fillMaxWidth().weight(1f).padding(start = 16.dp, end = 16.dp, bottom = 26.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(SdmIcons.Back, "Back", Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(SdmSurfaceAlt)
                .clickable(!saving) { if (creating) { parent = null; name = ""; error = "" } else back() }
                .padding(10.dp), tint = SdmGoldHigh)
            Text(if (!creating) "Choose group" else if (parent == "") "New group" else "New subgroup",
                modifier = Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.Bold)
            if (!creating) Row(Modifier.clip(RoundedCornerShape(12.dp)).background(SdmGold)
                .clickable { parent = "" }.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(SdmIcons.Add, null, Modifier.size(17.dp), tint = androidx.compose.ui.graphics.Color.Black)
                Spacer(Modifier.width(5.dp))
                Text("New group", fontSize = 12.sp, color = androidx.compose.ui.graphics.Color.Black, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(12.dp))
        if (creating) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Text(prefix ?: "Top level", color = SdmGoldHigh, fontSize = 12.sp)
                GroupInput(name, "Group name", !saving) { name = it; error = "" }
                if (error.isNotBlank()) Text(error, fontSize = 12.sp, color = SdmDanger)
            }
            SheetButton("Create & select", true, Modifier.fillMaxWidth()) {
                if (!saving) scope.launch {
                    saving = true
                    try {
                        val path = withContext(Dispatchers.IO) {
                            store.createForPicker(parent.orEmpty().ifEmpty { null }, name)
                        }
                        choose(path)
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = e.message ?: "Could not create group" }
                    finally { saving = false }
                }
            }
        } else {
            if (groups.isNotEmpty()) GroupInput(query, "Search groups", true, SdmIcons.Search) { query = it }
            val searching = query.isNotBlank()
            val visible = tree.ordered().filter { group ->
                if (searching) tree.path(group).contains(query.trim(), true)
                else tree.chain(group).dropLast(1).none { it.id in folded }
            }
            val shape = RoundedCornerShape(16.dp)
            LazyColumn(Modifier.fillMaxWidth().padding(top = 8.dp).clip(shape)
                .background(SdmSurface).border(1.dp, SdmLine, shape)) {
                if (!searching) item {
                    Row(Modifier.fillMaxWidth().height(54.dp).clickable { choose("") }.padding(horizontal = 15.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(SdmIcons.Layers, null, Modifier.size(18.dp), tint = SdmMuted)
                        Spacer(Modifier.width(14.dp))
                        Text("No group", Modifier.weight(1f), fontSize = 13.sp, color = SdmMuted)
                        if (choice.path.isEmpty()) Icon(SdmIcons.Check, "Selected", Modifier.size(18.dp), tint = SdmGoldHigh)
                    }
                }
                if (searching && visible.isEmpty()) item {
                    Text("No matching groups", Modifier.padding(16.dp), fontSize = 13.sp, color = SdmMuted)
                }
                items(visible, key = { it.id }) { g ->
                    val path = tree.path(g)
                    val selected = choice.path == path
                    val depth = tree.chain(g).size
                    val expanded = g.id !in folded
                    Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp).background(SdmLine))
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { choose(path) }
                        .padding(start = if (searching) 0.dp else ((depth-1)*20).dp, end = 5.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        if (!searching && tree.children(g.id).isNotEmpty()) {
                            Icon(SdmIcons.Chevron, if (expanded) "Collapse" else "Expand", Modifier.size(46.dp)
                                .clickable { folded = if (expanded) folded + g.id else folded - g.id }
                                .padding(14.dp).rotate(if (expanded) 90f else 0f), tint = SdmGoldHigh)
                        } else Icon(SdmIcons.Layers, null, Modifier.size(46.dp).padding(14.dp), tint = SdmGoldHigh)
                        Text(if (searching) path else g.name, Modifier.weight(1f), maxLines = 2,
                            overflow = TextOverflow.Ellipsis, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                            color = if (selected) SdmGoldHigh else SdmText)
                        if (selected) Icon(SdmIcons.Check, "Selected", Modifier.size(18.dp), tint = SdmGoldHigh)
                        if (depth < GROUP_DEPTH) Icon(SdmIcons.Add, "New subgroup in ${g.name}",
                            Modifier.size(44.dp).clickable { parent = g.id }.padding(12.dp), tint = SdmGoldHigh)
                        else Spacer(Modifier.width(10.dp))
                    }
                }
            }
        }
    }
}
