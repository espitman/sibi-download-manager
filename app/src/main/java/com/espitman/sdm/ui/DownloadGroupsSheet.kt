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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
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
internal fun GroupInput(value: String, hint: String, enabled: Boolean, icon: ImageVector = SdmIcons.Layers, change: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).background(SdmSurface, RoundedCornerShape(12.dp))
        .border(1.dp, SdmLine, RoundedCornerShape(12.dp)).padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(17.dp), tint = SdmGoldHigh)
        Spacer(Modifier.width(10.dp))
        BasicTextField(value, change, Modifier.weight(1f), enabled = enabled, singleLine = true,
            textStyle = TextStyle(color = SdmText, fontSize = 13.sp, fontWeight = FontWeight.Bold),
            cursorBrush = SolidColor(SdmGold), decorationBox = { input ->
                Box { if (value.isEmpty()) Text(hint, color = SdmMuted, fontSize = 13.sp); input() }
            })
    }

}

@Composable
private fun GroupSection(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)
        .background(SdmSurface, RoundedCornerShape(16.dp))
        .border(1.dp, SdmLine, RoundedCornerShape(16.dp)), content = content)
}

@Composable
private fun GroupDivider() {
    Box(Modifier.fillMaxWidth().padding(start = 52.dp, end = 14.dp).height(1.dp).background(SdmLine))
}

@Composable
private fun GroupLine(label: String, value: String = "", icon: ImageVector = SdmIcons.Layers,
    enabled: Boolean = true, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(enabled, onClick = action)
        .padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, Modifier.size(18.dp), tint = if (enabled) SdmGoldHigh else SdmMuted)
        Text(label, Modifier.weight(1f), color = if (enabled) SdmText else SdmMuted, fontSize = 13.sp,
            fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (value.isNotEmpty()) Text(value, color = SdmMuted, fontSize = 12.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 134.dp))
        Icon(SdmIcons.Chevron, null, Modifier.size(15.dp), tint = SdmMuted)
    }
}

@Composable
private fun GroupLabel(text: String) {
    Text(text, color = SdmMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold,
        letterSpacing = 1.3.sp, modifier = Modifier.padding(start = 3.dp, top = 6.dp, bottom = 8.dp))
}

@Composable
private fun ColumnScope.GroupForm(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.weight(1f, fill = false).heightIn(max = 478.dp).verticalScroll(rememberScrollState()),
        content = content)
    Spacer(Modifier.height(10.dp))
}

@Composable
internal fun DownloadGroupsSheet(records: List<Download>, selected: Set<String>, initial: String?,
    close: () -> Unit, toast: (String) -> Unit, refresh: (Set<String>) -> Unit) {
    val context = LocalContext.current
    val store = DownloadGroups.get(context)
    val groups by store.groups.collectAsState()
    var current by remember { mutableStateOf(initial) }
    val tree = remember(groups) { GroupTree(groups) }
    val group = groups.find { it.id == current }
    val byId = records.associateBy { it.id }
    val members = group?.members.orEmpty().mapNotNull(byId::get)
    val branch = group?.let(tree::members).orEmpty().mapNotNull(byId::get)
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
    fun submit(command: String, id: String = current.orEmpty(), text: String = name, parent: String? = null) {
        if (busy) return
        busy = true
        error = ""
        scope.launch {
            try {
                val result = GroupCommands(context).perform(org.json.JSONObject().put("command",command)
                    .put("name",text).put("parent",parent.orEmpty()).put("id",id).put("ids",org.json.JSONArray(selected.toList())))
                if (result.has("message")) toast(result.getString("message"))
                if (command == "assign" && selected.isNotEmpty()) close()
                else {
                    if (result.has("created")) current = result.getString("created")
                    page = "Overview"
                }
            } catch (e: Exception) { error = e.message ?: "Could not save group" }
            finally { busy = false }
        }
    }
    val overview = page == "Overview"
    val title = if (overview) group?.name ?: "Download groups" else page
    val description = when {
        group != null -> "${tree.path(group)} · ${branch.size} files"
        selected.isNotEmpty() -> "Choose a group for ${selected.size} selected files."
        else -> "${groups.size} groups · ${groups.sumOf { it.members.count(byId::containsKey) }} files"
    }
    val back: (() -> Unit)? = when {
        page == "Move group" -> ({ page = "Edit group" })
        !overview -> ({ page = "Overview" })
        group != null -> ({ current = null })
        else -> null
    }
    val host = rememberSdmSheetHost()
    EdgeSheet(host.visible, { host.dismissThen(close) }, canDismiss = !busy) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 26.dp)) body@{
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (back != null) {
                    Icon(SdmIcons.Back, "Back", Modifier.size(40.dp).clip(RoundedCornerShape(12.dp))
                        .background(SdmSurfaceAlt).clickable(onClick = back).padding(10.dp), tint = SdmGoldHigh)
                }
                Column(Modifier.weight(1f)) {
                    Text(title, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    Text(description, color = SdmMuted, fontSize = 12.sp, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                }
                if (overview && group == null && groups.isNotEmpty()) {
                    Row(Modifier.clip(RoundedCornerShape(12.dp)).background(SdmGold)
                        .clickable { page = "Create group" }.padding(horizontal = 13.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(SdmIcons.Add, null, Modifier.size(17.dp), tint = androidx.compose.ui.graphics.Color.Black)
                        Text("New group", color = androidx.compose.ui.graphics.Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            if (group != null && page == "Group settings") {
                GroupPreferences(group, tree, toast) { page = "Overview" }
                return@body
            }
            if (group != null && page == "Group queue") {
                QueuePreferences(group) { page = "Overview" }
                return@body
            }
            val scroll = rememberScrollState()
            LaunchedEffect(page, current) { scroll.scrollTo(0) }
            Column(Modifier.heightIn(max = 532.dp).verticalScroll(scroll)) {
                if (group == null) {
                    if (!overview || groups.isEmpty()) {
                        GroupInput(name, "Group name", !busy) { name = it }
                        SheetButton(if (selected.isEmpty()) "Create group" else "Add to group", true, Modifier.fillMaxWidth()) {
                            submit("assign")
                        }
                    } else {
                        if (selected.isEmpty()) {
                            GroupTreeList(tree, scroll, byId.keys, { current = it.id }) { g, parent ->
                                submit("reparent", g.id, parent = parent)
                            }
                        } else {
                            Spacer(Modifier.height(12.dp))
                            GroupSection {
                                tree.recent().forEachIndexed { index, g ->
                                    if (index > 0) GroupDivider()
                                    GroupLine(tree.path(g)) { submit("assign", text = tree.path(g)) }
                                }
                            }
                        }
                    }
                } else {
                    when (page) {
                        "Overview" -> {
                            if (tree.chain(group).size < GROUP_DEPTH) {
                                GroupLabel("SUBGROUPS")
                                GroupSection {
                                    tree.children(group.id).forEach { child ->
                                        GroupLine(child.name, "${tree.members(child).count(byId::containsKey)} files") { current = child.id }
                                        GroupDivider()
                                    }
                                    GroupLine("Add subgroup", icon = SdmIcons.Add) { page = "Add subgroup" }
                                }
                            }
                            GroupLabel("MANAGE")
                            GroupSection {
                                if (members.isNotEmpty()) {
                                    GroupLine("Files & order", members.size.toString(), SdmIcons.Reorder) { page = "Manual order" }
                                    GroupDivider()
                                }
                                GroupLine("Group actions", icon = SdmIcons.DownloadAll) { page = "Group actions" }
                                GroupDivider()
                                GroupLine("Group queue", if (group.sequential) "Sequential" else "Up to ${group.parallel}",
                                    SdmIcons.Sort) { page = "Group queue" }
                                GroupDivider()
                                GroupLine("Group settings", icon = SdmIcons.Settings) { page = "Group settings" }
                                GroupDivider()
                                GroupLine("Edit group", icon = SdmIcons.Rename) { page = "Edit group" }
                            }
                        }
                        "Add subgroup" -> {
                            var child by remember { mutableStateOf("") }
                            GroupInput(child, "Subgroup name", !busy) { child = it }
                            SheetButton("Create subgroup", true, Modifier.fillMaxWidth()) { submit("child", text = child) }
                        }
                        "Move group" -> {
                            if (tree.canMove(group, null)) GroupLine("Top level") { submit("reparent") }
                            val parents = tree.ordered().filter { tree.canMove(group, it) }
                            if (parents.isEmpty() && group.parent == null) Text("No eligible parent groups", color = SdmMuted)
                            parents.forEach { target -> GroupLine(tree.path(target)) { submit("reparent", parent = target.id) } }
                        }
                        "Group actions" -> {
                            GroupSection {
                            GroupAction.entries.forEachIndexed { index, action ->
                                if (index > 0) GroupDivider()
                                val glyph = when (action) {
                                    GroupAction.PAUSE -> SdmIcons.Pause
                                    GroupAction.RESUME -> SdmIcons.Play
                                    GroupAction.RETRY -> SdmIcons.Refresh
                                    GroupAction.REFRESH -> SdmIcons.Link
                                }
                                val count = branch.count { action.eligible(it, settings.automaticRetry()) }
                                GroupLine(action.label, "$count eligible", glyph, count > 0 && !busy) {
                                    if (!busy && count > 0) scope.launch {
                                        busy = true
                                        try {
                                            val result = performGroupAction(context, action, tree.members(group))
                                            if (action == GroupAction.REFRESH && result.accepted.isNotEmpty())
                                                refresh(result.accepted.toSet())
                                            else report = result
                                        } finally { busy = false }
                                    }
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
                            GroupLine("Move group", icon = SdmIcons.Reorder) { page = "Move group" }
                            GroupInput(name, "Group name", true) { name = it }
                            SheetButton("Save name", true, Modifier.fillMaxWidth()) {
                                submit("rename")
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
}


@Composable
internal fun GroupBanner(header: GroupHeader, collapsed: Boolean, toggle: () -> Unit, manage: () -> Unit) {
    val shape = RoundedCornerShape(15.dp)
    Row(Modifier.fillMaxWidth().padding(bottom = 9.dp)
        .clip(shape).background(SdmSurface).border(1.dp, SdmLine, shape)
        .clickable(onClick = toggle),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).padding(vertical = 14.dp, horizontal = 12.dp),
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
private fun ColumnScope.GroupPreferences(group: DownloadGroup, tree: GroupTree, toast: (String) -> Unit, done: () -> Unit) {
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
    val parent = group.parent?.let { tree.resolved(tree.get(it)) }
    var inheritFolder by remember { mutableStateOf(parent != null && group.inheritFolder) }
    var inheritSchedule by remember { mutableStateOf(parent != null && group.inheritSchedule) }
    var inheritSpeed by remember { mutableStateOf(parent != null && group.inheritSpeed) }
    var mirror by remember { mutableStateOf(group.mirror) }
    GroupForm {
        GroupLabel("STORAGE")
        GroupSection {
            if (parent != null) {
                val (_, destination) = tree.folderOption(group.copy(mirror = mirror),
                    AppRepositories.saveLocation(context).current().displayLabel)
                ToggleRow(SdmIcons.FolderPlain, "Use parent download location", "${parent.name} · $destination", inheritFolder) {
                    inheritFolder = it
                    moveCompleted = false
                }
                GroupDivider()
            }
            if (!inheritFolder) {
                Box(Modifier.padding(horizontal = 12.dp)) {
                    FolderChoice(folder, label, !busy, toast, checking, { checking = it }) { uri, name ->
                        folder = uri
                        label = name
                        moveCompleted = false
                    }
                }
            }
            if (inheritFolder && parent?.mirror == true)
                Text("Folder structure inherited from parent", fontSize = 12.sp, color = SdmMuted,
                    modifier = Modifier.padding(14.dp))
            else ToggleRow(SdmIcons.Layers, "Create group folders", "Use group names for new files", mirror) { mirror = it }
            GroupDivider()
            ToggleRow(SdmIcons.Reorder, "Move completed files", "Move existing files on save", moveCompleted) {
                if ((if (inheritFolder) parent?.folder else folder) != null) moveCompleted = it else toast("Choose a destination first")
            }
        }
        GroupLabel("DOWNLOADS")
        GroupSection {
            if (parent != null) ToggleRow(SdmIcons.Schedule, "Use parent schedule", scheduleSummary(parent.schedule), inheritSchedule) { inheritSchedule = it }
            if (!inheritSchedule) GroupLine("Schedule", scheduleSummary(schedule), SdmIcons.Schedule) { scheduleOpen = true }
            GroupDivider()
            if (parent != null) ToggleRow(SdmIcons.Gauge, "Use parent speed limit",
                parent.speed?.let { "${speedDraft(it)} MB/s" } ?: "Unlimited", inheritSpeed) { inheritSpeed = it }
            if (!inheritSpeed) {
                Column(Modifier.padding(14.dp)) {
                    Text("Shared speed limit · MB/s", color = SdmText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    GroupInput(speed, "Unlimited", !busy, icon = SdmIcons.Gauge) { speed = it }
                    Text("Shared across active downloads in this group.", fontSize = 11.sp, color = SdmMuted)
                }
            }
        }
    }
    if (scheduleOpen) DownloadScheduleSheet(schedule, true, { scheduleOpen = false }) {
        schedule = it
        changeSchedule = true
        scheduleOpen = false
    }
    if (failure.isNotBlank()) Text(failure, color = SdmDanger, fontSize = 12.sp)
    SheetButton(if (busy) "Saving…" else if (moveCompleted) "Save & move files" else "Save settings",
        true, Modifier.fillMaxWidth()) {
        if (!checking && !busy) scope.launch {
            busy = true
            try {
                val result = saveGroupPreferences(context, group, schedule, folder, label, speed, moveCompleted,
                    changeSchedule, folder != group.folder, inheritFolder, inheritSchedule, inheritSpeed, mirror)
                if (result == "Group settings saved") { toast(result); done() } else failure = result
            } catch (e: Exception) { failure = e.message ?: "Unable to update group" }
            finally { busy = false }
        }
    }
}

@Composable
private fun ColumnScope.QueuePreferences(group: DownloadGroup, done: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by SettingsRepository.get(context).settings.collectAsState()
    var parallel by remember { mutableIntStateOf(group.parallel) }
    var priority by remember { mutableIntStateOf(group.priority) }
    var sequential by remember { mutableStateOf(group.sequential) }
    var error by remember { mutableStateOf("") }
    GroupForm {
        GroupLabel("DOWNLOAD ORDER")
        GroupSection {
            ToggleRow(SdmIcons.Sort, "Sequential downloads", "One file at a time in manual order", sequential) { sequential = it }
            if (!sequential) {
                GroupDivider()
                Column(Modifier.padding(14.dp)) {
                    Text("Simultaneous downloads", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = SdmText)
                    NumberGrid((1..10).toList(), parallel, 5) { parallel = it }
                    Text("App limit · ${settings.simultaneous} simultaneous downloads", color = SdmMuted, fontSize = 11.sp,
                        modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
        GroupLabel("GROUP PRIORITY")
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Low","Normal","High").forEachIndexed { i, label ->
                SheetButton(label, priority == i + 1, Modifier.weight(1f)) { priority = i + 1 }
            }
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
