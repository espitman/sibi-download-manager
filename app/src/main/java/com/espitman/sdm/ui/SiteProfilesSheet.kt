package com.espitman.sdm.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.espitman.sdm.data.*
import com.espitman.sdm.data.settings.SettingsRepository
import com.espitman.sdm.ui.theme.*
import kotlinx.coroutines.*

@Composable
internal fun SiteProfilesSheet(toast: (String) -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    remember(context) { SiteProfiles.init(context) }
    val rules by SiteProfiles.rows.collectAsState()
    val settings by SettingsRepository.get(context).settings.collectAsState()
    var edit by remember { mutableStateOf<SiteProfile?>(null) }
    var url by remember { mutableStateOf("") }
    val host = rememberSdmSheetHost()
    var query by remember { mutableStateOf("") }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use {
                        it.write(SiteProfiles.encode(rules).toByteArray())
                    }
                }
                toast("Profiles exported without folders or request headers")
            } catch (e: Exception) { toast("Could not export profiles") }
        }
    }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val count = withContext(Dispatchers.IO) {
                    val raw = requireNotNull(context.contentResolver.openInputStream(uri)).bufferedReader().use { reader ->
                        val buffer = CharArray(4096)
                        buildString {
                            while (true) {
                                val n = reader.read(buffer)
                                if (n < 0) break
                                require(length + n <= 1048576)
                                append(buffer, 0, n)
                            }
                        }
                    }
                    val additions = SiteProfiles.decode(raw)
                    SiteProfiles.change(context, null, additions)
                    additions.size
                }
                toast("Imported $count profiles")
            } catch (e: Exception) { toast("Check the profile file and duplicate domains") }
        }
    }
    EdgeSheet(host.visible, { host.dismissThen(close) }, fixed = edit != null, fixedHeight = 776.dp) {
        val current = edit
        if (current != null) {
            SiteEditor(current) { edit = null; query = "" }
            return@EdgeSheet
        }
        LazyColumn(Modifier.weight(1f, fill = false), state = listState, contentPadding = PaddingValues(horizontal = 16.dp)) {
            item {
                Column(Modifier.padding(bottom = 14.dp)) {
                    Text("Site profiles", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(if (rules.size == 1) "1 profile" else "${rules.size} profiles", fontSize = 12.sp, color = SdmMuted)
                }
            }
            if (rules.isNotEmpty()) item {
                GroupInput(query, "Search domains", true, SdmIcons.Search) { query = it }
                Spacer(Modifier.height(6.dp))
            }
            val shown = rules.filter { it.domain.contains(query.trim(), true) }
            item {
                SiteCard {
                    if (shown.isEmpty()) ValueRow(SdmIcons.Language, if (rules.isEmpty()) "No site profiles" else "No matches",
                        if (rules.isEmpty()) "Use New profile to set download rules for a site." else "Try another domain.")
                    shown.forEachIndexed { index, rule ->
                        if (index > 0) SettingDivider()
                        ValueRow(SdmIcons.Language, rule.domain, if (rule.subdomains) "Includes subdomains" else "Exact domain",
                            chevron = true) { edit = rule }
                    }
                }
            }
            item {
                SiteLabel("TEST PROFILE")
                SiteCard {
                    Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                        GroupInput(url, "Paste a download URL", true, SdmIcons.Link) { url = it }
                    }
                    if (url.isNotBlank()) {
                        val match = rules.matchSite(url.trim())
                        val slots = minOf(settings.simultaneous, match?.slots ?: settings.simultaneous)
                        val count = match?.connections ?: settings.connections
                        ValueRow(if (match == null) SdmIcons.Info else SdmIcons.Check,
                            match?.let { "Matches ${it.domain}" } ?: "No matching profile",
                            "$count connection${if (count == 1) "" else "s"} · $slots at a time" + (match?.let {
                                "\n${it.label.ifBlank { "Default folder" }} · ${it.speedKiB?.let { speed -> "$speed KiB/s" } ?: "Default speed"}"
                            } ?: ""))
                    }
                }
                Spacer(Modifier.height(20.dp))
                SiteCard {
                    ValueRow(SdmIcons.Download, "Import profiles", "Add new domains from JSON", chevron = true) {
                        load.launch(arrayOf("application/json", "text/plain"))
                    }
                    SettingDivider()
                    ValueRow(SdmIcons.Share, "Export profiles", "Excludes folders and request headers", chevron = true) {
                        export.launch("sdm-sites.json")
                    }
                }
            }
        }
        SheetButton("New profile", true, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 22.dp)) {
            edit = SiteProfile()
        }
    }
}

@Composable
private fun SiteCard(content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, SdmLine),
        colors = CardDefaults.cardColors(containerColor = SdmSurface, contentColor = SdmText), content = content)
}

@Composable
private fun SiteLabel(text: String) {
    Text(text, Modifier.padding(top = 12.dp, bottom = 6.dp), color = SdmMuted, fontSize = 11.sp,
        fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
}

@Composable
private fun SiteEditor(original: SiteProfile, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var p by remember { mutableStateOf(original) }
    var field by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val existing = original.domain.isNotEmpty()
    fun save(remove: Boolean) {
        if (saving || (checking && !remove)) return
        scope.launch {
            saving = true
            try {
                val rules = if (remove) emptyList() else listOf(p)
                withContext(Dispatchers.IO) {
                    SiteProfiles.change(context, original.domain.takeIf { existing }, rules)
                }
                close()
            } catch (e: Exception) {
                error = e.message ?: "Could not save profile"
                saving = false
            }
        }
    }
    Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, bottom = 22.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(SdmIcons.Back, "Back", Modifier.size(36.dp).clip(RoundedCornerShape(10.dp))
                .background(SdmSurfaceAlt).clickable(enabled = !saving, onClick = close).padding(8.dp), tint = SdmGoldHigh)
            Text(if (existing) "Edit profile" else "New profile", Modifier.weight(1f).padding(start = 12.dp),
                fontWeight = FontWeight.Bold, fontSize = 18.sp)
            if (existing) IconButton(onClick = { deleting = !deleting; error = "" }) {
                Icon(SdmIcons.Delete, "Delete profile", tint = SdmDanger, modifier = Modifier.size(19.dp))
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            if (deleting) {
                Text("Delete the profile for ${original.domain}?", fontSize = 14.sp)
                SheetButton("Cancel", false, Modifier.fillMaxWidth()) { deleting = false }
            } else {
                GroupInput(p.domain, "example.com", true, SdmIcons.Language) { p = p.copy(domain = it) }
                SiteCard {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Include subdomains", Modifier.weight(1f), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        SdmSwitch("Include subdomains", p.subdomains) { p = p.copy(subdomains = it) }
                    }
                }
                SiteLabel("DOWNLOADS")
                SiteCard {
                    @Composable fun option(icon: ImageVector, title: String, value: String, hint: String,
                        current: String, numeric: Boolean = true, update: (String) -> Unit) {
                        Row(Modifier.fillMaxWidth().clickable { field = if (field == title) "" else title }
                            .padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            SettingIcon(icon)
                            Text(title, Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text(value, color = SdmGoldHigh, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Icon(SdmIcons.Chevron, null, Modifier.size(14.dp), tint = SdmMuted)
                        }
                        if (field == title) Box(Modifier.padding(horizontal = 12.dp)) {
                            GroupInput(current, hint, true, icon) {
                                if (!numeric || it.isEmpty() || it.toIntOrNull() != null) update(it)
                            }
                        }
                    }
                    option(SdmIcons.Connections, "Connections", p.connections?.toString() ?: "Default", "1–32 or blank for default",
                        p.connections?.toString().orEmpty()) { p = p.copy(connections = it.toIntOrNull()) }
                    SettingDivider()
                    option(SdmIcons.Simultaneous, "Simultaneous downloads", p.slots?.toString() ?: "Default", "1–10 or blank for default",
                        p.slots?.toString().orEmpty()) { p = p.copy(slots = it.toIntOrNull()) }
                    SettingDivider()
                    option(SdmIcons.Gauge, "Speed limit", p.speedKiB?.let { "$it KiB/s" } ?: "Unlimited", "KiB/s or blank for unlimited",
                        p.speedKiB?.toString().orEmpty()) { p = p.copy(speedKiB = it.toIntOrNull()) }
                    SettingDivider()
                    option(SdmIcons.Refresh, "Automatic retry", p.retries?.toString() ?: "Default", "0–10 retries or blank for default",
                        p.retries?.toString().orEmpty()) { p = p.copy(retries = it.toIntOrNull()) }
                }
                SiteLabel("FILES")
                FolderChoice(p.folder, p.label, !saving, { error = it }, checking, { checking = it }) { uri, label ->
                    p = p.copy(folder = uri, label = label)
                }
                SiteCard {
                    ValueRow(SdmIcons.Layers, "File naming", p.prefix.ifEmpty { "Default" }, chevron = true) {
                        field = if (field == "name") "" else "name"
                    }
                    if (field == "name") GroupInput(p.prefix, "Filename prefix", true, SdmIcons.Rename) { p = p.copy(prefix = it) }
                }
                Spacer(Modifier.height(6.dp))
                SiteCard {
                    ValueRow(SdmIcons.DownloadPreferences, "Request headers", "User-Agent and Referer", chevron = true) {
                        field = if (field == "headers") "" else "headers"
                    }
                    if (field == "headers") {
                        GroupInput(p.agent, "User-Agent", true, SdmIcons.Browser) { p = p.copy(agent = it) }
                        GroupInput(p.referer, "Referer URL", true, SdmIcons.Link) { p = p.copy(referer = it) }
                    }
                }
            }
        }
        if (error.isNotBlank()) Text(error, color = SdmDanger, fontSize = 12.sp)
        Spacer(Modifier.height(10.dp))
        SheetButton(if (deleting) "Delete profile" else "Save profile", !deleting, Modifier.fillMaxWidth(), danger = deleting) { save(deleting) }
    }
}

@Composable
internal fun SiteDestinationPreview(urls: List<String>, group: String, folder: String?, label: String, batch: Boolean = false) {
    val context = LocalContext.current
    val sites by SiteProfiles.rows.collectAsState()
    if (sites.isEmpty()) return
    val groups = DownloadGroups.get(context)
    val rows by groups.groups.collectAsState()
    val tree = GroupTree(rows)
    val selected = groups.named(group)
    val resolved = selected?.let(tree::resolved)
    val path = selected?.let(tree::directories).orEmpty()
    val categories by com.espitman.sdm.storage.CategoryFolderStore.get(context).settings.collectAsState()
    val default = AppRepositories.saveLocation(context).current().displayLabel
    val descriptions = remember(urls, sites, folder, label, resolved, path, categories, default, batch) {
        urls.mapNotNull { url ->
            val site = sites.matchSite(url) ?: return@mapNotNull null
            val type = com.espitman.sdm.storage.FileCategory.classify(url.substringBefore('?'), null)
            val category = categories.rules[type]?.takeIf { categories.enabled }
            val target = when {
                folder != null -> "Selected folder · $label"
                resolved != null && (resolved.folder != null || path.isNotEmpty()) ->
                    "Group · " + (listOf(resolved.folderLabel.ifBlank { default }) + path).joinToString(" / ")
                site.folder != null -> "Site folder · ${site.label}"
                category != null -> "File type · ${category.label}"
                else -> "Default · $default"
            }
            "${site.domain} → $target" + if (!batch && site.prefix.isNotBlank()) " · Prefix ${site.prefix}" else ""
        }.distinct()
    }
    descriptions.forEach { Text(it, color = SdmGoldHigh, fontSize = 12.sp, modifier = Modifier.padding(vertical = 5.dp)) }
}
