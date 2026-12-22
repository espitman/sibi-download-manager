package com.espitman.sdm.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.espitman.sdm.domain.Download
import com.espitman.sdm.domain.DownloadState
import com.espitman.sdm.torrent.*
import com.espitman.sdm.ui.theme.*
import kotlinx.coroutines.*
import org.json.JSONObject

private val corners = RoundedCornerShape(12.dp)

@Composable
internal fun TorrentOptions(download: Download, dismiss: () -> Unit) {
    val context = LocalContext.current
    val host = rememberSdmSheetHost()
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var data by remember { mutableStateOf<TorrentContents?>(null) }
    var generation by remember { mutableLongStateOf(0L) }
    val draft = remember { mutableStateMapOf<String,String>() }
    var playback by remember { mutableStateOf<Playback?>(null) }
    var editor by remember { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()
    fun close() = host.dismissThen(dismiss)
    LaunchedEffect(download.id) {
        try {
            val (contents, selection, fields) = withContext(Dispatchers.IO) {
                val store = TorrentStore(context)
                val contents = TorrentStore.inspect(store.metadata(download.id))
                val selection = store.selection(download.id)
                Triple(contents, selection, TorrentCommands(context).controls(selection, contents))
            }
            repeat(fields.length()) {
                val field = fields.getJSONObject(it)
                draft[field.getString("key")] = field.getString("value")
            }
            draft["seed"] = selection.seed.toString()
            generation = selection.policy.generation
            data = contents
        } catch (e: Exception) { error = e.message ?: "Torrent metadata is unavailable" }
    }
    playback?.let { TorrentPlayer(it) { playback = null } }
    editor?.let { key ->
        TorrentEditor(key, draft.getValue(key), { editor = null }) { draft[key] = it; editor = null }
    }
    EdgeSheet(host.visible, ::close, fixed = true, fixedHeight = 680.dp, outlined = false, canDismiss = !busy) {
        val contents = data
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(46.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SettingIcon(SdmIcons.Layers)
            Column {
                Text(contents?.name ?: download.fileName, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (contents != null) Text("${contents.files.size} files · ${formatBytes(contents.files.sumOf { it.size })}",
                    fontSize = 11.sp, lineHeight = 15.sp, color = SdmMuted)
            }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(48.dp)) {
            HorizontalDivider(Modifier.align(Alignment.BottomCenter), color = SdmLine)
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf("Files","Seeding","Advanced").forEachIndexed { index, title ->
                    Box(Modifier.width(92.dp).fillMaxHeight().clickable { tab = index },contentAlignment = Alignment.Center) {
                        Text(title, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                            color = if (tab == index) SdmGoldHigh else SdmMuted)
                        if (tab == index) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp).background(SdmGoldHigh))
                    }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp)) {
            if (contents != null) when (tab) {
                0 -> TorrentFiles(contents.files, draft, list, download.state == DownloadState.DOWNLOADING) { file ->
                    try { playback = TorrentPreviews.source(download.id).start(file.index, "phone") }
                    catch (e: Exception) { error = e.message }
                }
                1 -> SeedOptions(draft) { editor = it }
                else -> NetworkOptions(draft) { editor = it }
            }
        }
        error?.let { Text(it, color = SdmDanger, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp)) }
        SheetButton("Save changes", true, Modifier.fillMaxWidth().padding(
            start = 16.dp, end = 16.dp, top = 16.dp, bottom = 20.dp), enabled = contents != null && !busy) {
            val values = JSONObject().put("generation",generation)
            draft.forEach { (key,value) -> values.put(key, value) }
            values.put("seed",draft["seed"].toBoolean())
            busy = true
            error = null
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { TorrentCommands(context).configure(download.id,values) }
                    close()
                } catch (e: Exception) { error = e.message ?: "Unable to save changes"; busy = false }
            }
        }
    }
}

@Composable
private fun TorrentFiles(files: List<TorrentFile>, draft: MutableMap<String,String>,
                         list: androidx.compose.foundation.lazy.LazyListState, active: Boolean, play: (TorrentFile) -> Unit) {
    val selected = files.count { draft["file-${it.index}"] != "Skip" }
    // Overlap adjoining card outlines so each divider is the same 1 dp as Settings.
    LazyColumn(state = list, contentPadding = PaddingValues(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy((-1).dp)) {
        item {
            SettingsCard {
                ToggleRow(SdmIcons.Download, "Sequential download", "Download pieces in order", draft["sequential"] == "On") {
                    draft["sequential"] = if (it) "On" else "Off"
                }
            }
            Row(Modifier.fillMaxWidth().height(52.dp),verticalAlignment = Alignment.CenterVertically) {
                Text("$selected files selected",Modifier.weight(1f),fontSize = 13.sp,fontWeight = FontWeight.Bold)
                Text("Select all",Modifier.clickable {
                    files.forEach { file -> val key = "file-${file.index}"; if(draft[key] == "Skip") draft[key] = "Normal" }
                }.padding(vertical = 12.dp),color = SdmGoldHigh,fontSize = 13.sp,fontWeight = FontWeight.Bold)
            }
        }
        items(files.size,key = { files[it].index }) { i ->
            val file = files[i]
            val key = "file-${file.index}"
            val priority = draft.getValue(key)
            val checked = priority != "Skip"
            var expanded by remember { mutableStateOf(false) }
            val top = if (i == 0) 16.dp else 0.dp
            val bottom = if (i == files.lastIndex) 16.dp else 0.dp
            val shape = RoundedCornerShape(top,top,bottom,bottom)
            Row(Modifier.fillMaxWidth().height(64.dp).clip(shape).background(SdmSurface).border(1.dp,SdmLine,shape).padding(end = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).fillMaxHeight().toggleable(checked,role = Role.Checkbox) {
                    draft[key] = if (it) "Normal" else "Skip"
                },verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.padding(horizontal = 14.dp).size(18.dp).border(1.dp,if(checked) SdmGold else SdmMuted,RoundedCornerShape(4.dp))
                        .background(if(checked) SdmGold else Color.Transparent,RoundedCornerShape(4.dp)),contentAlignment = Alignment.Center) {
                        if (checked) Icon(SdmIcons.Check,null,Modifier.size(14.dp),tint = Color.Black)
                    }
                    SettingCopy(file.path.removePrefix(files.first().path.substringBeforeLast('/', "") + "/"),
                        formatBytes(file.size), maxLines = 1)
                }
                Box {
                    Row(Modifier.width(84.dp).height(48.dp).clickable { expanded = true },verticalAlignment = Alignment.CenterVertically) {
                        Text(priority, color = SdmGoldHigh, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
                        Icon(SdmIcons.Chevron,null,Modifier.size(18.dp).rotate(90f),tint = SdmMuted)
                    }
                    DropdownMenu(expanded,{expanded=false},containerColor = SdmSurfaceAlt) {
                        fileChoices.forEach { choice ->
                            DropdownMenuItem(text = { Text(choice, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if(choice == priority) SdmGoldHigh else SdmText) },
                                onClick = { draft[key] = choice; expanded = false })
                        }
                    }
                }
                if (previewMime(file.path) != null) IconButton(enabled = checked && active, onClick = { play(file) }) {
                    val tint = if(checked && active) SdmGoldHigh else SdmMuted
                    Icon(SdmIcons.Play,"Preview ${file.path}",Modifier.size(23.dp).border(1.6.dp,tint,CircleShape).padding(3.dp),tint = tint)
                }
            }
        }
        item { Hint("Tap a priority to change download order.") }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text,Modifier.padding(top = 8.dp),fontSize = 11.sp,lineHeight = 15.sp,color = SdmMuted)
}

private val titles = mapOf("ratio" to "Share ratio","minutes" to "Time limit","uploadMiB" to "Upload limit",
    "rateKiB" to "Upload speed","trackers" to "Trackers","check" to "Recheck files","peers" to "Peer connections",
    "encryption" to "Encryption")
private val units = mapOf("ratio" to "","minutes" to " min","uploadMiB" to " MB","rateKiB" to " KB/s")

@Composable
private fun ValueRow(key: String, icon: ImageVector, draft: Map<String,String>, edit: (String) -> Unit) {
    val raw = draft[key]
    val value = when (key) {
        "trackers" -> raw?.lineSequence()?.count { it.isNotBlank() }?.toString() ?: "Private"
        "check" -> if(raw == "Yes") "Pending" else ""
        "peers","encryption" -> raw.orEmpty()
        else -> if(raw?.toDoubleOrNull() == 0.0) "Unlimited" else raw.orEmpty() + units.getValue(key)
    }
    val description = when (key) {
        "ratio" -> "Uploaded relative to downloaded"
        "minutes" -> "Maximum seeding time"
        "uploadMiB" -> "Total data sent"
        "rateKiB" -> "Maximum upload rate"
        "trackers" -> if (raw == null) "Managed by the private torrent" else "Manage tracker addresses"
        "check" -> "Verify downloaded pieces"
        "peers" -> "Maximum active connections"
        else -> "Peer connection policy"
    }
    ValueRow(icon, titles.getValue(key), description, value, chevron = raw != null,
        onClick = if (raw == null) null else ({ edit(key) }))
}

@Composable
private fun SeedOptions(draft: MutableMap<String,String>, edit: (String) -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 16.dp)) {
        SettingsCard {
            ToggleRow(SdmIcons.Upload, "Seed after download", "Keep sharing completed files", draft["seed"].toBoolean()) {
                draft["seed"] = it.toString()
            }
        }
        SettingsGroup("STOP SEEDING") {
            ValueRow("ratio", SdmIcons.Share, draft, edit)
            SettingDivider()
            ValueRow("minutes", SdmIcons.Schedule, draft, edit)
            SettingDivider()
            ValueRow("uploadMiB", SdmIcons.Upload, draft, edit)
        }
        Hint("Stop when the first limit is reached.")
        SettingsGroup("SPEED") { ValueRow("rateKiB", SdmIcons.Gauge, draft, edit) }
    }
}

@Composable
private fun NetworkOptions(draft: Map<String,String>, edit: (String) -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        SettingsGroup("THIS TORRENT") {
            ValueRow("trackers", SdmIcons.Link, draft, edit)
            SettingDivider()
            ValueRow("check", SdmIcons.Refresh, draft, edit)
        }
        SettingsGroup("ALL TORRENTS") {
            ValueRow("peers", SdmIcons.Peers, draft, edit)
            SettingDivider()
            ValueRow("encryption", SdmIcons.Lock, draft, edit)
        }
        Hint("Network settings apply to all torrents.")
    }
}

@Composable
private fun TorrentEditor(key: String, value: String, close: () -> Unit, apply: (String) -> Unit) {
    val host = rememberSdmSheetHost()
    var text by remember { mutableStateOf(value) }
    val choices = when (key) {
        "encryption" -> TorrentNetwork.modes
        "check" -> listOf("Yes","No")
        "ratio" -> listOf("0","1","1.5","2")
        "minutes" -> listOf("0","15","30","60")
        "uploadMiB" -> listOf("0","100","500","1024")
        "rateKiB" -> listOf("0","100","250","500")
        "peers" -> listOf("30","50","100","200")
        else -> emptyList()
    }
    fun done(result: String) = host.dismissThen { apply(result) }
    EdgeSheet(host.visible,{host.dismissThen(close)},outlined = false) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp,end = 16.dp,bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(titles.getValue(key) + units[key].orEmpty(),fontSize = 17.sp,fontWeight = FontWeight.Bold)
            if (key == "check") Hint("Verify downloaded pieces when the transfer runs.")
            if (key == "trackers") Hint("One tracker address per line")
            if (key == "encryption" || key == "check") {
                SettingsCard {
                    choices.forEach { choice ->
                        Row(Modifier.fillMaxWidth().height(48.dp).clickable { done(choice) }.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(choice,Modifier.weight(1f),fontSize = 13.sp,fontWeight = FontWeight.Bold)
                            if(choice == value) Icon(SdmIcons.Check,null,tint = SdmGoldHigh)
                        }
                    }
                }
            } else {
                if(choices.isNotEmpty()) Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    choices.forEach { item ->
                        Box(Modifier.weight(if(item=="0") 1.6f else 1f).height(42.dp).clip(corners)
                            .border(1.dp,if(item==text) SdmGoldHigh else SdmLine,corners).clickable { text = item },
                            contentAlignment = Alignment.Center) {
                            Text(if(item=="0") "Unlimited" else item,fontSize = 13.sp,color = if(item==text) SdmGoldHigh else SdmText)
                        }
                    }
                }
                BasicTextField(text,{ text=it },Modifier.fillMaxWidth().border(1.dp,SdmLine,corners).padding(14.dp),
                    textStyle = LocalTextStyle.current.copy(color = SdmText,fontSize = 13.sp),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(SdmGoldHigh),
                    keyboardOptions = KeyboardOptions(keyboardType = when(key) {
                        "trackers" -> KeyboardType.Uri
                        "ratio" -> KeyboardType.Decimal
                        else -> KeyboardType.Number
                    }),singleLine = key != "trackers",maxLines = if(key=="trackers") 6 else 1)
                SheetButton("Apply", true, Modifier.fillMaxWidth()) { done(text.trim()) }
            }
        }
    }
}
