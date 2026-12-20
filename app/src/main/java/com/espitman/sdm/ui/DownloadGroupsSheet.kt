package com.espitman.sdm.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.espitman.sdm.data.*
import com.espitman.sdm.data.settings.SettingsRepository
import com.espitman.sdm.data.settings.automaticRetry
import kotlinx.coroutines.launch
import com.espitman.sdm.domain.*
import com.espitman.sdm.ui.theme.*

@Composable
internal fun GroupInput(value: String, hint: String, enabled: Boolean, suggestions: Boolean = true, change: (String) -> Unit) {
    val groups by DownloadGroups.get(LocalContext.current).groups.collectAsState()
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).background(SdmSurface, RoundedCornerShape(12.dp))
        .border(1.dp, SdmLine, RoundedCornerShape(12.dp)).padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(SdmIcons.FolderPlain, null, Modifier.size(17.dp), tint = SdmGoldHigh)
        Spacer(Modifier.width(10.dp))
        BasicTextField(value, change, Modifier.weight(1f), enabled = enabled, singleLine = true,
            textStyle = TextStyle(color = SdmText, fontSize = 13.sp, fontWeight = FontWeight.Bold),
            cursorBrush = SolidColor(SdmGold), decorationBox = { input ->
                Box { if (value.isEmpty()) Text(hint, color = SdmMuted, fontSize = 13.sp); input() }
            })
    }
    if (suggestions && groups.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        groups.forEach { group -> Text(group.name, Modifier.background(SdmSurfaceAlt, RoundedCornerShape(9.dp))
            .clickable(enabled) { change(group.name) }.padding(horizontal = 12.dp, vertical = 8.dp),
            color = SdmGoldHigh, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
    }
}

@Composable
internal fun GroupLine(label: String, value: String = "", action: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).clickable(onClick = action).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, Modifier.weight(1f), color = SdmText, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, color = SdmGoldHigh, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Icon(SdmIcons.Chevron, null, Modifier.size(15.dp), tint = SdmMuted)
    }
}

@Composable
internal fun DownloadGroupsSheet(records: List<Download>, selected: Set<String>, initial: String?,
    close: () -> Unit, toast: (String) -> Unit, refresh: (Set<String>) -> Unit) {
    val context = LocalContext.current
    val store = DownloadGroups.get(context)
    val groups by store.groups.collectAsState()
    var current by remember { mutableStateOf(initial) }
    val group = groups.find { it.id == current }
    val byId = records.associateBy { it.id }
    val members = group?.members.orEmpty().mapNotNull(byId::get)
    var page by remember(current) { mutableStateOf("Overview") }
    var name by remember(current) { mutableStateOf(group?.name.orEmpty()) }
    val scope = rememberCoroutineScope()
    val settings by SettingsRepository.get(context).settings.collectAsState()
    var report by remember(current) { mutableStateOf<GroupReport?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember(current) { mutableStateOf("") }
    fun attempt(block: () -> Unit) {
        error = ""
        try { block() } catch (e: Exception) { error = e.message ?: "Could not save group" }
    }
    SettingsSheet(SdmIcons.FolderPlain, if (group == null) "DOWNLOADS" else "DOWNLOAD GROUP",
        group?.name ?: "Download groups", when {
            group != null -> "${members.size} files · $page"
            selected.isNotEmpty() -> "Choose a group for ${selected.size} selected files."
            else -> "Organize downloads without moving your files."
        }, close, true) {
        val scroll = rememberScrollState()
        LaunchedEffect(page, current) { scroll.scrollTo(0) }
        Column(Modifier.heightIn(max = 440.dp).verticalScroll(scroll)) {
            if (group == null) {
                GroupInput(name, "Group name", true, false) { name = it }
                SheetButton(if (selected.isEmpty()) "Create group" else "Add to group", true, Modifier.fillMaxWidth()) {
                    attempt {
                        val created = store.assign(name, selected.toList())
                        if (selected.isEmpty()) current = created.id else { toast("Added to ${created.name}"); close() }
                    }
                }
                groups.forEach { g -> GroupLine(g.name, "${g.members.count(byId::containsKey)} files") {
                    if (selected.isEmpty()) current = g.id else attempt { store.assign(g.name, selected.toList()); close() }
                } }
            } else {
                if (page != "Overview") GroupLine("Back to group") { page = "Overview" }
                when (page) {
                    "Overview" -> {
                        GroupLine("Files & order", members.size.toString()) { page = "Manual order" }
                        GroupLine("Group actions") { page = "Group actions" }
                        GroupLine("Group settings") { page = "Group settings" }
                        GroupLine("Group queue", if (group.sequential) "Sequential" else "Up to ${group.parallel}") { page = "Group queue" }
                        GroupLine("Rename or delete") { page = "Edit group" }
                    }
                    "Group settings" -> GroupPreferences(group, toast) { page = "Overview" }
                    "Group queue" -> QueuePreferences(group) { page = "Overview" }
                    "Group actions" -> {
                        GroupAction.entries.forEach { action ->
                            val count = members.count { action.eligible(it, settings.automaticRetry()) }
                            GroupLine(action.label, "$count eligible") {
                                if (!busy && count > 0) scope.launch {
                                    busy = true
                                    try {
                                        val result = performGroupAction(context, action, group.members)
                                        if (action == GroupAction.REFRESH && result.accepted.isNotEmpty())
                                            refresh(result.accepted.toSet())
                                        else report = result
                                    } finally { busy = false }
                                }
                            }
                        }
                        if (busy) Text("Working…", color = SdmMuted)
                        report?.let { result ->
                            Text(result.message, fontSize = 12.sp, color = if (result.errors.isEmpty()) SdmGoldHigh else SdmDanger)
                        }
                    }
                    "Manual order" -> members.forEachIndexed { index, file ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${index + 1}", color = SdmGoldHigh, modifier = Modifier.width(26.dp))
                            Text(file.fileName, Modifier.weight(1f), fontSize = 12.sp, color = SdmText,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            listOf(-1, 1).forEach { delta ->
                                val enabled = index + delta in members.indices
                                Icon(SdmIcons.Chevron, if (delta < 0) "Move up" else "Move down",
                                    Modifier.size(38.dp).clickable(enabled) { attempt {
                                        store.edit(group.id) { row ->
                                            val ids = row.members.filter(byId::containsKey).toMutableList()
                                            java.util.Collections.swap(ids, index, index + delta)
                                            row.copy(members = ids)
                                        }
                                    } }.padding(10.dp).rotate(delta * 90f), tint = if (enabled) SdmGoldHigh else SdmLine)
                            }
                            Icon(SdmIcons.Close, "Remove from group", Modifier.size(38.dp).clickable {
                                attempt { store.edit(group.id) { it.copy(members = it.members - file.id) } }
                            }.padding(11.dp), tint = SdmMuted)
                        }
                    }
                    "Edit group" -> {
                        GroupInput(name, "Group name", true, false) { name = it }
                        SheetButton("Save name", true, Modifier.fillMaxWidth()) {
                            attempt { store.edit(group.id) { it.copy(name = name) }; page = "Overview" }
                        }
                        Spacer(Modifier.height(10.dp))
                        SheetButton("Delete group · Keep files", false, Modifier.fillMaxWidth(), true) {
                            attempt { store.delete(group.id); close() }
                        }
                    }
                }
            }
            if (error.isNotEmpty()) Text(error, color = SdmDanger, fontSize = 12.sp)
        }
    }
}

@Composable
internal fun GroupBanner(header: GroupHeader, collapsed: Boolean, toggle: () -> Unit, manage: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom = if (collapsed) 0.dp else 9.dp)
        .background(SdmSurface, RoundedCornerShape(15.dp)).border(1.dp, SdmLine, RoundedCornerShape(15.dp)),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable(onClick = toggle).padding(vertical = 14.dp, horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(SdmIcons.Chevron, if (collapsed) "Expand" else "Collapse",
                Modifier.size(16.dp).rotate(if (collapsed) 0f else 90f), tint = SdmGoldHigh)
            Column(Modifier.weight(1f)) {
                Text(header.name, fontSize = 14.sp, color = SdmText, fontWeight = FontWeight.ExtraBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(header.summary, fontSize = 11.sp, color = SdmMuted, modifier = Modifier.padding(top = 3.dp))
            }
            Text(header.progress?.let { "$it%" } ?: "—", color = SdmGoldHigh, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
        Icon(SdmIcons.More, "Manage group", Modifier.size(42.dp).clickable(onClick = manage).padding(11.dp), tint = SdmText)
    }
}

@Composable
private fun GroupPreferences(group: DownloadGroup, toast: (String) -> Unit, done: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var folder by remember { mutableStateOf(group.folder) }
    var label by remember { mutableStateOf(group.folderLabel) }
    var schedule by remember { mutableStateOf(group.schedule) }
    var changeSchedule by remember { mutableStateOf(false) }
    var scheduleOpen by remember { mutableStateOf(false) }
    var moveCompleted by remember { mutableStateOf(false) }
    var speed by remember { mutableStateOf(speedDraft(group.speed)) }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf("") }
    FolderChoice(folder, label, !busy, toast, checking, { checking = it }) { uri, name ->
        folder = uri
        label = name
        moveCompleted = false
    }
    GroupLine("Schedule", scheduleSummary(schedule)) { scheduleOpen = true }
    if (scheduleOpen) DownloadScheduleSheet(schedule, true, { scheduleOpen = false }) {
        schedule = it
        changeSchedule = true
        scheduleOpen = false
    }
    Text("Shared speed limit · MB/s", color = SdmText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    GroupInput(speed, "Unlimited", !busy, false) { speed = it }
    Text("Shared across active downloads in this group.", fontSize = 11.sp, color = SdmMuted)
    ToggleRow(SdmIcons.FolderPlain, "Move completed files", "Only to the selected folder", moveCompleted) {
        if (folder != null) moveCompleted = it else toast("Choose a destination first")
    }
    if (failure.isNotBlank()) Text(failure, color = SdmDanger, fontSize = 12.sp)
    SheetButton(if (busy) "Saving…" else if (moveCompleted) "Save & move files" else "Save settings",
        true, Modifier.fillMaxWidth()) {
        if (!checking && !busy) scope.launch {
            busy = true
            try {
                val result = saveGroupPreferences(context, group, schedule, folder, label, speed, moveCompleted,
                    changeSchedule, folder != group.folder)
                if (result == "Group settings saved") { toast(result); done() } else failure = result
            } catch (e: Exception) { failure = e.message ?: "Unable to update group" }
            finally { busy = false }
        }
    }
}

@Composable
private fun QueuePreferences(group: DownloadGroup, done: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by SettingsRepository.get(context).settings.collectAsState()
    var parallel by remember { mutableIntStateOf(group.parallel) }
    var priority by remember { mutableIntStateOf(group.priority) }
    var sequential by remember { mutableStateOf(group.sequential) }
    var error by remember { mutableStateOf("") }
    ToggleRow(SdmIcons.Sort, "Sequential downloads", "One file at a time in manual order", sequential) { sequential = it }
    if (!sequential) {
        Text("Simultaneous downloads", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = SdmText)
        NumberGrid((1..10).toList(), parallel, 5) { parallel = it }
    }
    Text("App limit · ${settings.simultaneous} simultaneous downloads", color = SdmMuted, fontSize = 11.sp,
        modifier = Modifier.padding(vertical = 12.dp))
    Text("Group priority", color = SdmText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("Low","Normal","High").forEachIndexed { i, label ->
            SheetButton(label, priority == i + 1, Modifier.weight(1f)) { priority = i + 1 }
        }
    }
    if (error.isNotBlank()) Text(error, color = SdmDanger, fontSize = 12.sp)
    SheetButton("Save queue", true, Modifier.fillMaxWidth()) {
        scope.launch {
            try {
                GroupCommands(context).perform(org.json.JSONObject().put("command","queue").put("id",group.id)
                    .put("parallel",parallel).put("priority",priority).put("sequential",sequential))
                done()
            } catch (e: Exception) { error = e.message ?: "Could not update queue" }
        }
    }
}
