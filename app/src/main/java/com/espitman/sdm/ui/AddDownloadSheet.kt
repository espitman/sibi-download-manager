package com.espitman.sdm.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.espitman.sdm.domain.DownloadUrl
import com.espitman.sdm.domain.DownloadSchedule
import androidx.compose.ui.platform.LocalContext
import com.espitman.sdm.data.AppRepositories
import com.espitman.sdm.domain.matchDownloadHistory
import com.espitman.sdm.domain.requiresCopyDecision
import com.espitman.sdm.domain.duplicateSkipPlan
import com.espitman.sdm.domain.classifyDownloadLinks
import com.espitman.sdm.network.BrowserRequestContextRegistry
import com.espitman.sdm.download.DownloadSubmissionCoordinator
import com.espitman.sdm.notification.NotificationPermissionHandoff
import com.espitman.sdm.notification.rememberTransferNotificationPermissionPreparer
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.espitman.sdm.ui.theme.*
import com.espitman.sdm.network.ScopedRequestContext
import kotlinx.coroutines.launch
import com.espitman.sdm.storage.*

@Composable
internal fun AddDownloadSheet(
    onDismiss: () -> Unit,
    onViewDownload: (String) -> Unit = {},
    initialUrl: String = "",
    suggestedFileName: String? = null,
    requestContext: ScopedRequestContext? = null,
    onTorrentRequested: (String) -> Unit = {},
    onToast: (String) -> Unit = {},
    coordinator: DownloadSubmissionCoordinator = AppRepositories.submissionCoordinator(LocalContext.current),
) {
    var useBrowserSession by remember { mutableStateOf(true) }
    var retainBrowserSession by remember { mutableStateOf(true) }
    val selectedContext = requestContext?.takeIf { useBrowserSession }?.copy(retainSession = retainBrowserSession)
    val context = LocalContext.current
    var checkingFolder by remember { mutableStateOf(false) }
    var folder by rememberSaveable { mutableStateOf<String?>(null) }
    var folderLabel by rememberSaveable { mutableStateOf("") }
    val allocator = remember(folder, folderLabel) {
        folder?.let { uri -> explicitFolderAllocator(context, uri, folderLabel) }
    }
    val clipboard = LocalClipboardManager.current
    var url by rememberSaveable(initialUrl) {
        mutableStateOf(initialDownloadUrl(initialUrl, clipboard.getText()?.text))
    }
    var urlError by remember { mutableStateOf<String?>(null) }
    var schedule by remember { mutableStateOf<DownloadSchedule?>(null) }
    var groupName by rememberSaveable { mutableStateOf("") }
    var scheduleOpen by remember { mutableStateOf(false) }
    var isSubmitting by remember { mutableStateOf(false) }
    var submittedCount by remember { mutableIntStateOf(0) }
    var submittingTotal by remember { mutableIntStateOf(0) }
    var submissionJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var savedHandoffPhase by rememberSaveable {
        mutableStateOf(NotificationPermissionHandoff.Phase.Consumed.savedName)
    }
    var savedHandoffUrl by rememberSaveable { mutableStateOf("") }
    val permissionHandoff = NotificationPermissionHandoff.restore(savedHandoffPhase, savedHandoffUrl)
    fun publish(handoff: NotificationPermissionHandoff) {
        savedHandoffPhase = handoff.savedPhase
        savedHandoffUrl = handoff.savedPendingUrl
    }
    val parsedLinks = remember(url) { parseDownloadLinks(url) }
    val singleUrl = parsedLinks.urls.singleOrNull()
    val records by AppRepositories.downloads(context).downloads.collectAsState()
    var checkNumber by remember(url) { mutableIntStateOf(0) }
    var checking by remember(url) { mutableStateOf(false) }
    var similarity by remember(url) { mutableStateOf(emptyList<com.espitman.sdm.download.SimilarityReview>()) }
    var copies by remember(selectedContext != null) { mutableStateOf(emptyMap<String, Set<String>>()) }
    var replacement by remember { mutableStateOf<Pair<String, String>?>(null) }
    var acting by remember { mutableStateOf(false) }
    LaunchedEffect(url, checkNumber) {
        if (checkNumber == 0 || requestContext != null) return@LaunchedEffect
        checking = true
        similarity = emptyList()
        try {
            similarity = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.espitman.sdm.download.reviewSimilarFiles(
                    parsedLinks.urls, records, AppRepositories.metadataRetriever(),
                    com.espitman.sdm.storage.ContentResolverCompletedFileProbe(context),
                )
            }
        } finally {
            checking = false
        }
    }
    val matchState = records.map { listOf(it.id, it.url, it.sourceKey, it.state, it.fileName, it.destinationPath, it.schedule, it.error) }
    var skipUndo by remember { mutableStateOf<Pair<String, String>?>(null) }
    val lines = remember(url) { url.lines().map(String::trim).filter(String::isNotEmpty) }
    val review by produceState<AddLinkReview?>(null, lines, matchState, selectedContext != null, similarity) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val matches = matchDownloadHistory(parsedLinks.urls, records, singleUrl != null && selectedContext != null) {
                BrowserRequestContextRegistry.get(it) != null
            }
            val probe = com.espitman.sdm.storage.ContentResolverCompletedFileProbe(context)
            val rows = parsedLinks.urls.associateWith { link ->
                duplicateChoices(records, matches[link].orEmpty(), similarity.find { it.url == link }?.match, probe)
            }
            AddLinkReview(lines, rows, duplicateSkipPlan(classifyDownloadLinks(lines), matches))
        }
    }
    val currentReview = review?.takeIf { it.lines == lines }
    val choices = currentReview?.choices
    val needsDecision = choices?.any { (link, matches) ->
        link in parsedLinks.urls && matches.any { it.id !in copies[link].orEmpty() }
    } == true
    val canSubmit = !isSubmitting && !checkingFolder && !acting && !checking && !needsDecision && choices != null
    replacement?.let { (id, link) ->
        records.find { it.id == id }?.let { record ->
            RefreshDownloadLinksSheet(listOf(record), { replacement = null }, onToast, initialUrl = link)
        }
    }
    val fileName = if (singleUrl == null) {
        "${parsedLinks.urls.size} download links"
    } else {
        suggestedFileName?.takeIf { it.isNotBlank() }
            ?: singleUrl.substringBefore('?').substringAfterLast('/').ifBlank { "Download" }
    }
    val fileType = if (singleUrl == null) "LINKS" else fileName.substringAfterLast('.', "FILE").uppercase().take(5)
    val sheetHost = rememberSdmSheetHost()
    val motion = rememberSdmSheetMotion(sheetHost.visible)
    var panelHeight by remember { mutableIntStateOf(0) }
    val extraTravel = with(LocalDensity.current) { 24.dp.toPx() }
    val scope = rememberCoroutineScope()
    val dismissAnimated: () -> Unit = {
        submissionJob?.cancel()
        sheetHost.dismissThen(onDismiss)
    }
    fun applyUrl(value: String, preserveCopies: Boolean = false) {
        if (isSubmitting) return
        skipUndo = null
        if (!preserveCopies) copies = emptyMap()
        url = value
        urlError = null
    }
    suspend fun processBatch(input: String, startNow: Boolean) {
        val links = parseDownloadLinks(input)
        val current = AppRepositories.downloads(context)
        current.awaitInitialized()
        val conflicts = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            matchDownloadHistory(links.urls, current.downloads.value, links.urls.size == 1 && selectedContext != null) {
                BrowserRequestContextRegistry.get(it) != null
            }
        }
        if (conflicts.any { (link, matches) -> requiresCopyDecision(matches, copies[link].orEmpty()) }) {
            isSubmitting = false
            urlError = "Choose Skip or Separate copy before adding"
            return
        }
        submissionJob = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
        submittingTotal = links.urls.size
        submittedCount = 0
        val outcome = submitDownloadLinks(links.urls, onProgress = { done, _ -> submittedCount = done }) { link ->
            coordinator.submit(link, startNow, if (links.urls.size == 1) selectedContext else null, schedule, destinationAllocatorOverride = allocator,
                approvedCopyIds = copies[link].orEmpty(), groupName = groupName)
        }
        val remaining = links.invalidLines + outcome.failedUrls
        skipUndo = null
        isSubmitting = false
        if (outcome.added > 0) {
            onToast(if (outcome.added == 1) "Download added" else "${outcome.added} downloads added")
        }
        if (remaining.isEmpty()) {
            sheetHost.dismissThen(onDismiss)
        } else {
            url = remaining.joinToString("\n")
            urlError = if (outcome.added > 0) {
                "${outcome.added} added · ${remaining.size} links need attention"
            } else {
                outcome.firstFailure ?: "${remaining.size} links are not valid download URLs"
            }
        }
    }
    fun launchSubmit(input: String, startNow: Boolean) {
        scope.launch {
            try {
                processBatch(input, startNow)
            } catch (cancellation: kotlinx.coroutines.CancellationException) {
                isSubmitting = false
                throw cancellation
            } catch (_: Throwable) {
                urlError = "Failed to submit download"
                isSubmitting = false
            }
        }
    }
    val prepareForegroundNotifications = rememberTransferNotificationPermissionPreparer {
        val current = NotificationPermissionHandoff.restore(savedHandoffPhase, savedHandoffUrl)
        publish(current.onSystemResult())
    }
    fun submit(startNow: Boolean) {
        if (isSubmitting) return
        if (url.trim().startsWith("magnet:", true) || android.net.Uri.parse(url.trim()).path?.endsWith(".torrent", true) == true) { onTorrentRequested(url.trim()); return }
        val links = parseDownloadLinks(url)
        if (links.urls.isEmpty()) {
            urlError = if (url.isBlank()) DownloadUrl.errorMessage(com.espitman.sdm.domain.DownloadUrlError.EMPTY)
                else "Enter one direct HTTP or HTTPS URL per line."
            return
        }
        urlError = null
        isSubmitting = true
        if (startNow && schedule == null) {
            val waiting = NotificationPermissionHandoff.awaitingPermission(url)
            publish(waiting)
            prepareForegroundNotifications.prepareForForegroundTransfer {
                publish(waiting.onSystemResult())
            }
        } else {
            launchSubmit(url, startNow = false)
        }
    }
    LaunchedEffect(permissionHandoff.phase) {
        if (permissionHandoff.phase == NotificationPermissionHandoff.Phase.ReadyToSubmit) {
            publish(permissionHandoff.markSubmitting())
        }
    }
    LaunchedEffect(permissionHandoff.phase, permissionHandoff.pendingUrl) {
        if (permissionHandoff.phase != NotificationPermissionHandoff.Phase.Submitting) return@LaunchedEffect
        val pendingInput = permissionHandoff.pendingUrl ?: return@LaunchedEffect
        try {
            processBatch(pendingInput, true)
            publish(permissionHandoff.consume())
        } catch (cancellation: kotlinx.coroutines.CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            urlError = "Failed to submit download"
            publish(permissionHandoff.consume())
            isSubmitting = false
        }
    }
    Dialog(onDismissRequest = dismissAnimated, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window?.apply {
                setDimAmount(0f)
                setWindowAnimations(0)
            }
        }
        Box(
            Modifier.fillMaxSize().background(sdmSheetScrim(motion.scrim)).clickable(remember { MutableInteractionSource() }, indication = null, onClick = dismissAnimated)
                .statusBarsPadding().navigationBarsPadding().imePadding().padding(start = 12.dp, end = 12.dp, bottom = designOverlayBottomInset(), top = 12.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth().widthIn(max = 560.dp).onSizeChanged { panelHeight = it.height }.sdmSheetPanel(motion, panelHeight, extraTravel).clickable(remember { MutableInteractionSource() }, indication = null) {},
                color = sdmColor(0xFF151618, 0xFFFAF8F2), contentColor = SdmText,
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp, bottomStart = 22.dp, bottomEnd = 22.dp),
                border = BorderStroke(1.dp, SdmGold.copy(alpha = .35f)),
            ) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 9.dp, bottom = 2.dp).size(width = 42.dp, height = 4.dp).background(Color(0xFF514F48), RoundedCornerShape(99.dp)))
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 16.dp, top = 7.dp, bottom = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (requestContext != null) "Confirm download" else "New download", fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        IconButton(onClick = dismissAnimated, modifier = Modifier.size(44.dp).background(sdmColor(0xFF222326, 0xFFECE8DF), RoundedCornerShape(12.dp))) {
                            Icon(SdmIcons.Close, "Close add download", tint = SdmMuted, modifier = Modifier.size(18.dp))
                        }
                    }
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 8.dp)) {
                        if (requestContext == null) Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Link / Magnet", color = SdmGold, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1f).border(1.dp, SdmGold, RoundedCornerShape(12.dp)).padding(12.dp))
                            Text("Torrent file", color = SdmMuted, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1f).border(1.dp, SdmLine, RoundedCornerShape(12.dp)).clickable { onTorrentRequested("") }.padding(12.dp))
                        }
                        Text("Download link or magnet URI", color = SdmMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = .4.sp)
                        Spacer(Modifier.height(8.dp))
                        BasicTextField(
                            value = url, onValueChange = { applyUrl(it) },
                            enabled = !isSubmitting,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = SdmText, fontSize = 12.sp, lineHeight = 17.4.sp),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            cursorBrush = SolidColor(SdmGold),
                            minLines = 3, maxLines = 6,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 76.dp, max = 148.dp)
                                .background(SdmSurface, RoundedCornerShape(14.dp))
                                .border(1.dp, if (urlError == null) SdmLine else SdmDanger, RoundedCornerShape(14.dp))
                                .semantics { urlError?.let { error(it) } }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            decorationBox = { inner -> Box { if (url.isEmpty()) Text("Paste one download URL per line", color = SdmMuted, fontSize = 12.sp); inner() } },
                        )
                        Row(Modifier.padding(top = 7.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            FieldTool("Paste", SdmIcons.Paste, enabled = !isSubmitting) { clipboard.getText()?.text?.let { applyUrl(it) } }
                            FieldTool("Clear", SdmIcons.Close, enabled = !isSubmitting) { applyUrl("") }
                            if (requestContext == null && parsedLinks.urls.isNotEmpty()) {
                                FieldTool(if (checking) "Checking…" else "Check similar files", SdmIcons.Search,
                                    enabled = !checking && !isSubmitting) { checkNumber++ }
                            }
                        }
                        currentReview?.skip?.let { plan ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(plan.preview, color = SdmMuted, fontSize = 10.sp, modifier = Modifier.weight(1f))
                                Text("Skip all duplicates", color = SdmGoldHigh, fontSize = 11.sp,
                                    modifier = Modifier.clickable(enabled = !isSubmitting && !acting && !checking) {
                                        val original = url
                                        applyUrl(plan.keep.joinToString("\n") { lines[it] })
                                        skipUndo = original to plan.summary
                                    }.padding(vertical = 10.dp))
                            }
                        }
                        skipUndo?.let { (original, summary) ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(summary, color = SdmMuted, fontSize = 10.sp, modifier = Modifier.weight(1f))
                                Text("Undo", color = SdmGoldHigh, fontSize = 11.sp,
                                    modifier = Modifier.clickable(enabled = !isSubmitting && !acting) {
                                        applyUrl(original)
                                    }.padding(vertical = 10.dp))
                            }
                        }
                        val messages = similarity.mapNotNull { it.message }
                        if (similarity.isNotEmpty() && messages.isEmpty())
                            Text("No similar files found", color = SdmMuted, fontSize = 10.sp)
                        messages.forEach { message ->
                            Text(message, color = SdmGoldHigh, fontSize = 10.sp, modifier = Modifier.padding(top = 3.dp))
                        }
                        parsedLinks.urls.forEachIndexed { index, link ->
                            choices?.get(link).orEmpty().forEach { match ->
                                val prefix = if (parsedLinks.urls.size > 1) "Link ${index + 1} · " else ""
                                DuplicateRow(match, prefix, match.id in copies[link].orEmpty(), !isSubmitting && !acting) { action ->
                                    urlError = null
                                    when (action) {
                                        DuplicateAction.Skip -> applyUrl(withoutDuplicate(url, link), preserveCopies = true)
                                        DuplicateAction.Copy -> copies = if (link in copies) copies - link else
                                            copies + (link to choices?.get(link).orEmpty().map { it.id }.toSet())
                                        DuplicateAction.View -> sheetHost.dismissThen { onDismiss(); onViewDownload(match.id) }
                                        DuplicateAction.Refresh -> replacement = match.id to ""
                                        else -> scope.launch {
                                            acting = true
                                            try {
                                                runExistingAction(context, match.id, action)
                                                if (action == DuplicateAction.Resume) {
                                                    val remaining = withoutDuplicate(url, link)
                                                    if (remaining.isBlank()) dismissAnimated() else applyUrl(remaining, preserveCopies = true)
                                                }
                                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                                throw cancelled
                                            } catch (error: Exception) {
                                                urlError = error.message ?: "Action unavailable"
                                            } finally { acting = false }
                                        }
                                    }
                                }
                            }
                        }
                        urlError?.let {
                            Text(
                                text = it,
                                color = SdmDanger,
                                fontSize = 11.sp,
                                lineHeight = 15.4.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 22.dp).padding(top = 8.dp),
                            )
                        }
                        if (parsedLinks.urls.isNotEmpty()) {
                            Row(Modifier.fillMaxWidth().padding(top = 15.dp, bottom = 9.dp, start = 2.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(38.dp).background(sdmColor(0xFF242218, 0xFFF3EDDD), RoundedCornerShape(11.dp)), contentAlignment = Alignment.Center) {
                                    Text(fileType, color = SdmGoldHigh, fontSize = 9.sp, fontWeight = FontWeight.Black)
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(fileName, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    val summary = if (parsedLinks.duplicates > 0 || parsedLinks.invalidLines.isNotEmpty()) {
                                        "${parsedLinks.urls.size} unique · ${parsedLinks.duplicates} duplicate${if (parsedLinks.duplicates == 1) "" else "s"} · ${parsedLinks.invalidLines.size} invalid"
                                    } else fileType
                                    Text(summary, color = SdmMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 3.dp))
                                }
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(top = 8.dp)
                                .background(SdmSurface, RoundedCornerShape(12.dp))
                                .border(1.dp, SdmLine, RoundedCornerShape(12.dp))
                                .clickable(enabled = !isSubmitting) { scheduleOpen = true }
                                .padding(horizontal = 13.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Schedule", fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text(
                                scheduleSummary(schedule), color = SdmGoldHigh, fontSize = 11.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 176.dp),
                            )
                        }
                    if (!url.trim().startsWith("magnet:", true) && android.net.Uri.parse(url.trim()).path?.endsWith(".torrent", true) != true) {
                        GroupInput(groupName, "Group · optional", !isSubmitting) { groupName = it }
                        FolderChoice(folder, folderLabel, !isSubmitting, onToast, checkingFolder, { checkingFolder = it }) { uri, label ->
                            folder = uri
                            folderLabel = label
                        }
                    }
                    }
                    if (requestContext != null) BrowserSessionConsent(useBrowserSession, retainBrowserSession, requestContext.isPrivate, !isSubmitting, { useBrowserSession = it }, { retainBrowserSession = it })
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 26.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(contentPadding = PaddingValues(horizontal = 8.dp), onClick = { submit(startNow = false) }, enabled = canSubmit, colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = SdmMuted), shape = RoundedCornerShape(15.dp), border = BorderStroke(1.dp, SdmLine), modifier = Modifier.weight(.58f).height(48.dp)) {
                            Text(if (isSubmitting) "$submittedCount/$submittingTotal" else if (parsedLinks.urls.size > 1) "Queue ${parsedLinks.urls.size}" else "Queue", fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        Button(onClick = { submit(startNow = true) }, enabled = url.isNotBlank() && canSubmit, colors = ButtonDefaults.buttonColors(containerColor = SdmGold, contentColor = Color(0xFF080808)), shape = RoundedCornerShape(15.dp), modifier = Modifier.weight(1.2f).height(48.dp)) {
                            Icon(SdmIcons.Download, null, modifier = Modifier.size(21.dp))
                            Spacer(Modifier.width(9.dp))
                            Text(if (schedule != null) "Add scheduled" else if (parsedLinks.urls.size > 1) "Download ${parsedLinks.urls.size}" else "Download", fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                }
            }
        }
    }
    if (scheduleOpen) DownloadScheduleSheet(schedule, true, { scheduleOpen = false }) {
        schedule = it
        scheduleOpen = false
    }
}

internal fun initialDownloadUrl(explicitUrl: String, clipboardText: String?): String {
    if (explicitUrl.isNotBlank()) return explicitUrl
    val links = parseDownloadLinks(clipboardText.orEmpty())
    return when {
        links.invalidLines.isNotEmpty() -> ""
        links.duplicates > 0 -> clipboardText.orEmpty().trim()
        else -> links.urls.joinToString("\n")
    }
}

@Composable
private fun FieldTool(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier
            .height(32.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (enabled) SdmMuted else SdmMuted.copy(alpha = 0.5f), modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = if (enabled) SdmMuted else SdmMuted.copy(alpha = 0.5f), fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun FolderChoice(
    selected: String?, label: String, enabled: Boolean, onError: (String) -> Unit,
    checking: Boolean, setChecking: (Boolean) -> Unit,
    select: (String?, String) -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("saved_download_folders", 0) }
    var folders by remember { mutableStateOf(prefs.all.mapValues { it.value.toString() }) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var saving by rememberSaveable { mutableStateOf(false) }

    val scope = rememberCoroutineScope()
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            setChecking(true)
            scope.launch {
                try {
                    val key = uri.toString()
                    val name = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        val resolver = context.contentResolver
                        resolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                        val info = DocumentsContractTreeAccess(resolver).inspect(key)
                        check(info.state == UserTreeState.Writable)
                        SaveLocationLabels.fromTree(key, info.displayName)
                    }
                    if (saving) {
                        prefs.edit().putString(key, name).apply()
                        folders = folders + (key to name)
                    }
                    select(key, name)
                    expanded = false
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    onError("Could not access this folder. Choose a writable folder.")
                } finally {
                    setChecking(false)
                }
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).border(1.dp, SdmLine, RoundedCornerShape(14.dp))) {
        Row(Modifier.fillMaxWidth().clickable(enabled && !checking) { expanded = !expanded }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(SdmIcons.FolderPlain, null, tint = SdmGoldHigh, modifier = Modifier.size(19.dp))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("Save to", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(if (checking) "Checking folder…" else if (selected == null) "Default" else label, color = SdmMuted, fontSize = 12.sp)
            }
            Icon(SdmIcons.Chevron, null, tint = SdmMuted, modifier = Modifier.size(16.dp))
        }
        if (expanded && enabled && !checking) {
            Text("Default", color = if (selected == null) SdmGoldHigh else LocalContentColor.current,
                modifier = Modifier.fillMaxWidth().clickable { select(null, ""); expanded = false }.padding(14.dp))
            folders.entries.sortedBy { it.value }.forEach { (uri, name) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable { select(uri, name); expanded = false }.padding(14.dp)) {
                        Text(name, color = if (selected == uri) SdmGoldHigh else LocalContentColor.current)
                        Text(android.net.Uri.parse(uri).lastPathSegment.orEmpty(), color = SdmMuted, fontSize = 11.sp)
                    }
                    IconButton(onClick = {
                        prefs.edit().remove(uri).apply()
                        folders = folders - uri
                    }) { Icon(SdmIcons.Close, "Remove $name from saved folders", tint = SdmMuted) }
                }
            }
            listOf("Choose once" to false, "Add saved folder" to true).forEach { (title, save) ->
                Text(title, color = SdmGoldHigh, fontSize = 13.sp, modifier = Modifier.fillMaxWidth().clickable {
                    saving = save
                    picker.launch(selected?.let(android.net.Uri::parse))
                }.padding(14.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DuplicateRow(match: DuplicateChoice, prefix: String, copy: Boolean, enabled: Boolean, onAction: (DuplicateAction) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).background(SdmSurface, RoundedCornerShape(12.dp)).padding(10.dp)) {
        Text("${prefix}In history · ${match.status}", color = SdmGoldHigh, fontSize = 11.sp)
        Text(match.name, color = SdmText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            match.actions.forEach { action ->
                val selected = action == DuplicateAction.Copy && copy
                Text(if (selected) "✓ Separate copy" else action.label,
                    color = if (selected) SdmGoldHigh else SdmText, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable(enabled = enabled) { onAction(action) }.padding(vertical = 10.dp))
            }
        }
    }
}

private data class AddLinkReview(
    val lines: List<String>,
    val choices: Map<String, List<DuplicateChoice>>,
    val skip: com.espitman.sdm.domain.DuplicateSkipPlan?,
)
