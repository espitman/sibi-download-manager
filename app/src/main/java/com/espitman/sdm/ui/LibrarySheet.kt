package com.espitman.sdm.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import org.json.JSONObject
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.espitman.sdm.ui.theme.*

@Composable internal fun LibraryChoice(label:String, value:String, choices:List<String>, select:(String)->Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.fillMaxWidth().background(SdmBackground,RoundedCornerShape(12.dp))
            .border(1.dp,SdmLine,RoundedCornerShape(12.dp)).clickable { open=true }.padding(14.dp),
            verticalAlignment=Alignment.CenterVertically) {
            Text(label, color=SdmText,fontSize=13.sp,fontWeight=FontWeight.Bold)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f),contentAlignment=Alignment.CenterEnd) {
                Text(value,color=SdmGoldHigh,fontSize=13.sp,maxLines=2)
            }
        }
        DropdownMenu(expanded=open,onDismissRequest={open=false},containerColor=SdmBackground,
            shape=RoundedCornerShape(12.dp),border=BorderStroke(1.dp,SdmLine)) {
            choices.forEach { option ->
                DropdownMenuItem(text={Text(option,color=if(value==option) SdmGoldHigh else SdmText)},
                    onClick={open=false;select(option)})
            }
        }
    }
}

@Composable internal fun LibrarySheet(store:LibraryViews, dismiss:()->Unit) {
    val current by store.current.collectAsState()
    val saved by store.saved.collectAsState()
    var draft by remember(current) { mutableStateOf(current.values) }
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    val fields = remember(current) { store.fields() }
    fun submit(action:String, key:String="") {
        runCatching { store.change(action,key,draft) }
            .onSuccess { if(action!="delete") dismiss() }
            .onFailure { error=it.message.orEmpty() }
    }
    EdgeSheet(true,dismiss) {
        Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Text("Sort & filter",fontWeight=FontWeight.Bold,fontSize=20.sp,color=SdmText)
            Column(Modifier.weight(1f,false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                saved.forEach { key ->
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        ArchiveButton(key,false,Modifier.weight(1f)){submit("load",key)}
                        ArchiveButton("Delete",false,Modifier.width(80.dp)){submit("delete",key)}
                    }
                }
                fields.forEach { field ->
                    LibraryChoice(field.label,draft[field.label] ?: "Default",field.values) { draft=draft+(field.label to it) }
                }
                Text("Filename contains",color=SdmMuted,fontSize=12.sp)
                ArchiveField(draft["Filename"].orEmpty()){draft=draft+("Filename" to it)}
                Text("Save as (optional)",color=SdmMuted,fontSize=12.sp)
                ArchiveField(name){name=it}
            }
            if(error.isNotBlank()) Text(error,color=SdmGoldHigh)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                ArchiveButton("Reset",false,Modifier.weight(1f)){submit("reset")}
                ArchiveButton("Apply",true,Modifier.weight(2f)){submit("apply",name)}
            }
        }
    }
}

@Composable internal fun AfterSheet(store:com.espitman.sdm.data.AfterDownload,dismiss:()->Unit) {
    val rule by store.rule.collectAsState()
    val options=remember(rule) {store.options()}
    var draft by remember(rule) {mutableStateOf(rule)}
    var error by remember { mutableStateOf("") }
    val context=androidx.compose.ui.platform.LocalContext.current
    val scope=rememberCoroutineScope()
    val owner="after-download"
    var selection by remember(rule) { mutableStateOf<Pair<String,String>?>(null) }
    var listing by remember { mutableStateOf<JSONObject?>(null) }
    var busy by remember {mutableStateOf(false)}
    var browsing by remember { mutableStateOf(false) }
    var creating by remember {mutableStateOf(false)}
    var name by remember {mutableStateOf("")}
    fun <T> runTask(task:suspend ()->T, done:(T)->Unit) {
        if(busy) return
        busy=true
        error=""
        scope.launch {
            try { done(withContext(Dispatchers.IO) { task() }) }
            catch(e:CancellationException) {throw e}
            catch(e:Exception) {error=e.message ?: "Folder unavailable"}
            finally {busy=false}
        }
    }
    fun browse(id:String?) = runTask({store.picker.list(owner,id)}) {listing=it;creating=false}
    fun choose(id:String,label:String) {
        browsing=false
        selection=id to label
        listing=null
        creating=false
        error=""
    }
    val picker=androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if(uri!=null) runTask({
            val label=grantDownloadFolder(context,uri)
            store.picker.treeToken(owner,uri.toString(),label) to label
        }) {choose(it.first,it.second)}
    }
    EdgeSheet(true,dismiss,canDismiss=!busy) {
        Column(Modifier.fillMaxWidth().padding(16.dp).imePadding(),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            val page=listing
            if(page==null) Text("After download",fontWeight=FontWeight.Bold,fontSize=20.sp,color=SdmText)
            if(page==null) {
                SettingsCard {
                    ValueRow(SdmIcons.Folder,"Move to",selection?.second ?: options.getValue(draft.destination),chevron=true) {
                        browse(null)
                    }
                    SettingDivider()
                    ToggleRow(SdmIcons.Open,"Suggest opening files","Show an Open button after completion",draft.suggest) {
                        draft=draft.copy(suggest=it)
                    }
                }
                ArchiveButton("Save settings",true,Modifier.fillMaxWidth(),!busy) {
                    val token=selection?.first
                    val next=draft
                    runTask({if(token==null) store.save(next) else store.saveSelection(owner,store.picker,token,next.suggest)}) {dismiss()}
                }
            } else {
                val current=page.optString("current").takeUnless { page.isNull("current") }
                val rows=page.getJSONArray("folders")
                val folderName = if (current != null) page.getString("name") else null
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    IconButton(enabled = !busy, onClick = {
                        error = ""
                        when {
                            creating -> creating = false
                            current != null -> browse(page.optString("parent").takeUnless { page.isNull("parent") })
                            browsing -> browsing = false
                            else -> listing = null
                        }
                    }) { Icon(SdmIcons.Back, "Back", tint = SdmGoldHigh) }
                    Column(Modifier.weight(1f)) {
                        Text(when {
                            creating -> "New folder"
                            folderName != null -> folderName
                            browsing -> "Browse folders"
                            else -> "Move to"
                        }, color = SdmText, fontWeight = FontWeight.Bold, fontSize = 20.sp,
                            maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        if (creating && folderName != null) {
                            Text(folderName, color = SdmMuted, fontSize = 12.sp, maxLines = 2,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                    }
                }
                if(creating && current!=null) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Folder name", color = SdmMuted, fontSize = 12.sp)
                        ArchiveField(name, invalid = error.isNotBlank()) {
                            name = it
                            error = ""
                        }
                        if (error.isNotBlank()) {
                            Text(error, color = SdmDanger, fontSize = 12.sp, lineHeight = 16.sp)
                        }
                    }
                    ArchiveButton("Create folder",true,Modifier.fillMaxWidth(),!busy) {
                        val input=name
                        runTask({store.picker.createFolder(owner,current,input)}) {choose(it.getString("id"),it.getString("name"))}
                    }
                } else {
                    if(current==null && !browsing) SettingsCard {
                        ValueRow(SdmIcons.FolderPlain,"Browse folders","Select or create a subfolder",chevron=true) {
                            browsing=true
                            error=""
                        }
                    }
                    SettingsCard {
                        key(page, browsing) {
                            androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().heightIn(max = 341.dp)) {
                                if(current==null && !browsing) item {
                                    options.entries.forEachIndexed { index,entry ->
                                        if(index>0) SettingDivider()
                                        Row(Modifier.fillMaxWidth().clickable(enabled=!busy) {
                                            draft=draft.copy(destination=entry.key)
                                            selection=null
                                            listing=null
                                            error=""
                                        }.padding(14.dp),verticalAlignment=Alignment.CenterVertically) {
                                            val checked=selection==null && draft.destination==entry.key
                                            Text(entry.value,Modifier.weight(1f),fontSize=14.sp,color=if(checked) SdmGoldHigh else SdmText)
                                            if(checked) Icon(SdmIcons.Check,null,tint=SdmGoldHigh)
                                        }
                                    }
                                } else if (rows.length() == 0) item {
                                    if (current == null) {
                                        ValueRow(SdmIcons.FolderPlain, "No folders", "Choose another folder to continue")
                                    } else {
                                        ValueRow(SdmIcons.FolderPlain, "No subfolders", "Use this folder or create a new one")
                                    }
                                } else items(rows.length()) { i ->
                                    val row = rows.getJSONObject(i)
                                    if (i > 0) SettingDivider()
                                    Row(Modifier.fillMaxWidth().clickable(enabled = !busy) {
                                        browse(row.getString("id"))
                                    }.padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        SettingIcon(SdmIcons.FolderPlain)
                                        Text(row.getString("name"), Modifier.weight(1f), color = SdmText,
                                            fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 2,
                                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                        Icon(SdmIcons.Chevron, null, tint = SdmMuted, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                    if(current==null) ArchiveButton("Choose another folder",true,Modifier.fillMaxWidth(),!busy){picker.launch(null)}
                    else Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        ArchiveButton("New folder",false,Modifier.weight(1f),!busy){name="";creating=true}
                        ArchiveButton("Use this folder",true,Modifier.weight(1f),!busy){choose(current,page.getString("name"))}
                    }
                }
            }
            if (!creating && error.isNotBlank()) Text(error, color = SdmDanger, fontSize = 12.sp)
        }
    }
}
