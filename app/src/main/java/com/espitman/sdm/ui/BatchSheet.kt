package com.espitman.sdm.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.espitman.sdm.domain.*
import com.espitman.sdm.download.*
import com.espitman.sdm.notification.rememberTransferNotificationPermissionPreparer
import com.espitman.sdm.storage.explicitFolderAllocator
import com.espitman.sdm.ui.theme.*
import kotlinx.coroutines.*

@Composable
private fun BatchField(title: String, value: String, enabled: Boolean, modifier: Modifier = Modifier,
    numeric: Boolean = false, lines: Int = 1, change: (String) -> Unit) {
    Column(modifier.padding(vertical = 5.dp)) {
        Text(title, fontSize = 11.sp, color = SdmMuted, fontWeight = FontWeight.Bold)
        BasicTextField(value, change, Modifier.padding(top = 5.dp).fillMaxWidth()
            .background(SdmSurface, RoundedCornerShape(12.dp)).border(1.dp, SdmLine, RoundedCornerShape(12.dp))
            .padding(12.dp), enabled = enabled, singleLine = lines == 1, maxLines = lines,
            keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Ascii),
            textStyle = TextStyle(color = SdmText, fontSize = 13.sp, lineHeight = 18.sp),
            cursorBrush = SolidColor(SdmGold))
    }
}

@Composable
private fun BatchChip(label: String, selected: Boolean, enabled: Boolean, click: () -> Unit) {
    Text(label, color = if (selected) SdmGoldHigh else SdmText, fontSize = 12.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.border(1.dp, if (selected) SdmGold else SdmLine, RoundedCornerShape(10.dp))
            .clickable(enabled, onClick = click).padding(horizontal = 11.dp, vertical = 10.dp))
}

@Composable
internal fun ColumnScope.BatchTab(initial: String, initialGroup: String, initialFolder: String?, initialLabel: String,
    active: Boolean, openPicker: (GroupChoice) -> Unit, busy: (Boolean) -> Unit, close: () -> Unit, toast: (String) -> Unit) {
    val context = LocalContext.current
    val service = remember { BatchDownloads(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf(initial.trim()) }
    val source = remember(input) { runCatching { BatchGenerator.inspect(input) }.getOrNull() }
    var offset by remember(input) { mutableIntStateOf(source?.preferred ?: -1) }
    var from by remember { mutableStateOf("1") }
    var to by remember { mutableStateOf("24") }
    var step by remember { mutableStateOf("1") }
    var exclude by remember { mutableStateOf("") }
    var pattern by remember { mutableStateOf(BatchGenerator.DEFAULT_PATTERN) }
    var group by remember { mutableStateOf(initialGroup) }
    var folder by remember { mutableStateOf(initialFolder) }
    var label by remember { mutableStateOf(initialLabel) }
    var checkingFolder by remember { mutableStateOf(false) }
    var rows by remember { mutableStateOf<List<BatchRow>>(emptyList()) }
    var preview by remember { mutableStateOf<List<BatchPreview>>(emptyList()) }
    var reviewing by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    var adding by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }
    val enabled = job == null && !checkingFolder && !adding
    val target = remember(folder,label) {
        BatchDestination(folder?.let { explicitFolderAllocator(context, it, label) }, tree = folder)
    }
    val selected = rows.count { it.selected }
    fun update(next: BatchRow) {
        rows = rows.map { if (it.index == next.index) next else it }
        message = ""
    }
    LaunchedEffect(rows, pattern, group, target, reviewing) {
        if (!reviewing) return@LaunchedEffect
        preview = withContext(Dispatchers.Default) { BatchGenerator.preview(rows, pattern) }
        delay(300)
        try { preview = service.review(rows, pattern, group, target) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { message = e.message ?: "Folder unavailable" }
    }
    fun run(start: Boolean?) {
        if (job != null) return
        progress = 0
        message = ""
        adding = start != null
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                if (start == null) {
                    rows = service.check(rows) { progress = it }
                    message = "Checked $progress links"
                } else {
                    val result = service.add(rows, pattern, group, target, start) { progress = it }
                    rows = result.remaining
                    message = "${result.added} added · ${rows.size} remaining"
                    if (rows.isEmpty()) { toast(message); close() }
                }
            } catch (e: CancellationException) { message = "Check cancelled"; throw e }
            catch (e: Exception) { message = e.message ?: "Could not process batch" }
            finally { adding = false; job = null }
        }
        job?.start()
    }
    val notifications = rememberTransferNotificationPermissionPreparer { run(true) }
    if (!active) return
    SideEffect { busy(adding || job != null || checkingFolder) }
    Column(Modifier.fillMaxWidth().weight(1f).padding(start = 16.dp, end = 16.dp, bottom = 26.dp)) {
        if (reviewing) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.clickable(enabled) { reviewing = false; message = "" }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(SdmIcons.Back, null, Modifier.size(16.dp), tint = SdmGoldHigh)
                    Text("Edit range", color = SdmGoldHigh, fontSize = 12.sp)
                }
                Spacer(Modifier.weight(1f))
                Text("$selected selected · ${rows.size} links", color = SdmMuted, fontSize = 12.sp)
            }
        }
        if (!reviewing) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                BatchField("Source link", input, enabled, lines = 3) { input = it; message = "" }
                source?.let { src ->
                    Text("Change number", color = SdmMuted, fontSize = 11.sp, modifier = Modifier.padding(vertical = 6.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        src.parts.forEach { part -> BatchChip(part.label, offset == part.offset, enabled) { offset = part.offset } }
                    }
                    if (src.warning.isNotEmpty()) Text(src.warning, color = SdmGoldHigh, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BatchField("From", from, enabled, Modifier.weight(1f), true) { from = it }
                    BatchField("To", to, enabled, Modifier.weight(1f), true) { to = it }
                    BatchField("Step", step, enabled, Modifier.weight(1f), true) { step = it }
                }
                BatchField("Skip numbers · e.g. 3, 5-7", exclude, enabled) { exclude = it }
                BatchField("Filename pattern", pattern, enabled) { pattern = it }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    BatchGenerator.tokens.forEach { token -> BatchChip(token, false, enabled) { pattern += token } }
                }
                Text("Example · S{season}E{episode}{ext}", color = SdmMuted, fontSize = 11.sp, modifier = Modifier.padding(vertical = 8.dp))
            }
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    AddGroupField(group, enabled, openPicker) { group = it }
                    FolderChoice(folder, label, enabled, toast, checkingFolder, { checkingFolder = it }) { uri, name ->
                        folder = uri; label = name
                    }
                    SiteDestinationPreview(rows.filter { it.selected }.map { it.url }, group, folder, label, true)
                    BatchField("Filename pattern", pattern, enabled) { pattern = it }
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        BatchChip(if (selected == rows.size) "Select none" else "Select all", false, enabled) {
                            rows = rows.map { it.copy(selected = selected != rows.size) }
                        }
                        BatchChip("Check links", true, enabled && selected > 0) { run(null) }
                    }
                }
                items(preview, key = { it.row.index }) { entry ->
                    val row = entry.row
                    Column(Modifier.fillMaxWidth().border(1.dp, SdmLine, RoundedCornerShape(14.dp)).padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (row.selected) SdmIcons.Check else SdmIcons.Add, "Select row ${row.index}",
                                Modifier.size(32.dp).clickable(enabled) { update(row.copy(selected = !row.selected)) }.padding(6.dp),
                                tint = if (row.selected) SdmGoldHigh else SdmMuted)
                            Text("${row.index}. ${entry.name}", Modifier.weight(1f), fontSize = 12.sp,
                                color = SdmText, fontWeight = FontWeight.Bold)
                            Icon(SdmIcons.Delete, "Remove row", Modifier.size(32.dp).clickable(enabled) {
                                rows = rows.filterNot { it.index == row.index }
                            }.padding(7.dp), tint = SdmMuted)
                        }
                        BatchField("Link", row.url, enabled, lines = 2) { update(row.copy(url = it, original = "", status = "")) }
                        BatchField("Custom filename · optional", row.overrideName, enabled) { update(row.copy(overrideName = it, status = "")) }
                        val issue = entry.error.ifEmpty { row.status }
                        if (issue.isNotBlank()) Text(issue, fontSize = 12.sp, color = if (issue == "Available") SdmSuccess else SdmDanger)
                    }
                }
            }
        }
        if (message.isNotBlank()) Text(message, color = SdmGoldHigh, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        Spacer(Modifier.height(12.dp))
        when {
            !reviewing -> SheetButton("Preview links", true, Modifier.fillMaxWidth()) {
                try {
                    rows = BatchGenerator.generate(input, offset, from, to, step, exclude)
                    reviewing = true
                    message = ""
                } catch (e: Exception) { message = e.message ?: "Check the range" }
            }
            adding -> SheetButton("Adding $progress / $selected", true, Modifier.fillMaxWidth()) {}
            job != null -> SheetButton("Cancel check · $progress / $selected", false, Modifier.fillMaxWidth()) { job?.cancel() }
            else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SheetButton("Queue", false, Modifier.weight(1f)) { if (enabled && selected > 0) run(false) }
                SheetButton("Start · $selected", true, Modifier.weight(1f)) {
                    if (enabled && selected > 0) { adding = true; notifications.prepareForForegroundTransfer { run(true) } }
                }
            }
        }
    }
}
