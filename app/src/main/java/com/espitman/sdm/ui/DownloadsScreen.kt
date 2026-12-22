package com.espitman.sdm.ui

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.flow.transform
import androidx.lifecycle.compose.collectAsStateWithLifecycle

import com.espitman.sdm.data.pauseTargets

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.unit.IntOffset
import com.espitman.sdm.ui.theme.*
import com.espitman.sdm.data.AppRepositories
import com.espitman.sdm.data.DailyTransferAccounting
import com.espitman.sdm.domain.Download
import com.espitman.sdm.domain.DownloadPriorityMutation
import com.espitman.sdm.domain.DownloadState
import com.espitman.sdm.data.settings.SettingsRepository
import com.espitman.sdm.data.settings.automaticRetry
import com.espitman.sdm.download.Clock
import com.espitman.sdm.download.DownloadChecksumVerifier
import com.espitman.sdm.download.CompletedFileDeleteCoordinator
import com.espitman.sdm.download.DownloadRenameCoordinator
import com.espitman.sdm.download.DownloadRenameResult
import com.espitman.sdm.download.DownloadTransferService
import com.espitman.sdm.download.IncompleteDownloadDeleteCoordinator
import com.espitman.sdm.storage.DocumentsContractContentDocuments
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.roundToInt

internal enum class HomeOverlay { KeepActive, SpeedLimit, Preferences }
internal val LocalHomeSheetVisible = staticCompositionLocalOf { true }

@Stable
internal class DownloadsUiState {
    var category by mutableStateOf(DownloadCategory.All)
    var searchOpen by mutableStateOf(false)
    var query by mutableStateOf("")
    var menuOpen by mutableStateOf(false)
    var overlay by mutableStateOf<HomeOverlay?>(null)
}

internal fun saveDownloadsUiState(state: DownloadsUiState): List<Any> = listOf(
    state.category.name,
    state.searchOpen,
    state.query,
)

internal fun restoreDownloadsUiState(saved: List<*>): DownloadsUiState {
    val restored = DownloadsUiState()
    restored.category = (saved.getOrNull(0) as? String)
        ?.let { name -> DownloadCategory.entries.firstOrNull { it.name == name }
            ?: if (name == "Downloading") DownloadCategory.Active else null }
        ?: DownloadCategory.All
    restored.searchOpen = saved.getOrNull(1) as? Boolean ?: false
    restored.query = saved.getOrNull(2) as? String ?: ""
    restored.menuOpen = false
    restored.overlay = null
    return restored
}

private val DownloadsUiStateSaver = listSaver<DownloadsUiState, Any>(
    save = { saveDownloadsUiState(it) },
    restore = { restoreDownloadsUiState(it) },
)

@Composable
internal fun rememberDownloadsUiState(): DownloadsUiState =
    rememberSaveable(saver = DownloadsUiStateSaver) { DownloadsUiState() }

internal fun resolveSelectedDownload(records: List<Download>, id: String?): Download? {
    if (id == null) return null
    return records.firstOrNull { it.id == id }
}

internal enum class TransferCardAction {
    Start,
    Pause,
    Resume,
    Retry,
    None,
}

internal fun transferCardAction(state: DownloadState): TransferCardAction = when (state) {
    DownloadState.QUEUED -> TransferCardAction.Start
    DownloadState.PAUSED -> TransferCardAction.Resume
    DownloadState.CONNECTING, DownloadState.DOWNLOADING -> TransferCardAction.Pause
    DownloadState.FAILED -> TransferCardAction.Retry
    DownloadState.CANCELLED -> TransferCardAction.Resume
    else -> TransferCardAction.None
}

internal fun detailsPrimaryAction(state: DownloadState): TransferCardAction = when (transferCardAction(state)) {
    TransferCardAction.Start -> TransferCardAction.Start
    TransferCardAction.Retry -> TransferCardAction.Retry
    TransferCardAction.Resume -> TransferCardAction.Resume
    TransferCardAction.Pause -> TransferCardAction.Pause
    TransferCardAction.None -> TransferCardAction.None
}

internal fun detailsPrimaryActionLabel(action: TransferCardAction): String = when (action) {
    TransferCardAction.Start -> "Start"
    TransferCardAction.Retry -> "Retry"
    TransferCardAction.Resume -> "Resume"
    TransferCardAction.Pause -> "Pause"
    TransferCardAction.None -> ""
}

internal fun dispatchTransferCardAction(
    action: TransferCardAction,
    start: () -> Unit,
    pause: () -> Unit,
    resumeOrRetry: () -> Unit,
) {
    when (action) {
        TransferCardAction.Start -> start()
        TransferCardAction.Pause -> pause()
        TransferCardAction.Resume, TransferCardAction.Retry -> resumeOrRetry()
        TransferCardAction.None -> Unit
    }
}

internal fun confirmCancelDownload(
    dispatchCancel: () -> Unit,
    closeDialog: () -> Unit,
    returnToList: () -> Unit,
) {
    dispatchCancel()
    closeDialog()
    returnToList()
}

internal fun priorityToggleToast(highPriority: Boolean): String =
    if (highPriority) "High priority enabled" else "Priority returned to normal"

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun InteractiveDownloadsScreen(
    uiState: DownloadsUiState,
    selectedDownloadId: String?,
    showHeader: Boolean = true,
    onSelectedDownloadIdChange: (String?) -> Unit,
    onToast: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onRevealFileInFiles: (String) -> Unit = {},
    onBrowserSignIn: (com.espitman.sdm.domain.Download) -> Unit = {},
) {
    val context = LocalContext.current
    val repository = AppRepositories.downloads(context)
    val completedVisibility = remember(context) { CompletedDownloadsVisibility(context) }
    var hiddenCompletedIds by remember(context) { mutableStateOf(completedVisibility.hiddenIds()) }
    androidx.compose.runtime.DisposableEffect(completedVisibility) {
        val observation = completedVisibility.observe { hiddenCompletedIds = it }
        onDispose { observation.close() }
    }
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val resumed = lifecycleState == Lifecycle.State.RESUMED
    // StateFlow conflates intermediate progress while the UI waits. Always deliver the latest value.
    val records by remember(repository) {
        repository.downloads.transform { rows ->
            emit(rows)
            if (rows.any { it.state == DownloadState.DOWNLOADING }) delay(250L)
        }
    }.collectAsStateWithLifecycle(remember(repository) { repository.downloads.value }, minActiveState = Lifecycle.State.RESUMED)
    val availability = com.espitman.sdm.storage.LibraryAvailability
    val unavailable by availability.messages.collectAsState()
    val completed = remember(records) { records.filter { it.state == DownloadState.COMPLETED } }
    LaunchedEffect(resumed, completed) {
        if (!resumed) return@LaunchedEffect
        do {
            availability.refresh(context,completed)
            delay(8500)
        } while(completed.isNotEmpty())
    }
    val speedTracker = remember { RecentTransferSpeedTracker() }
    var nowEpochMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val hasActive = remember(records) {
        records.any { it.state == DownloadState.CONNECTING || it.state == DownloadState.DOWNLOADING }
    }
    val downloadingIds = remember(records) {
        records.filter { it.state == DownloadState.DOWNLOADING }.mapTo(HashSet()) { it.id }
    }
    val hasRetryWait = records.any { it.state == DownloadState.FAILED }
    val hasScheduledQueue = records.any { it.state == DownloadState.QUEUED && it.schedule != null }
    LaunchedEffect(resumed, hasActive, hasRetryWait, hasScheduledQueue) {
        if (!resumed) return@LaunchedEffect
        while (true) {
            nowEpochMillis = System.currentTimeMillis()
            delay(
                nextDownloadsStatusRefreshDelayMillis(
                    nowEpochMillis = nowEpochMillis,
                    zoneId = ZoneId.systemDefault(),
                    hasActiveTransfers = hasActive || hasRetryWait || hasScheduledQueue,
                ),
            )
        }
    }
    val zoneId = ZoneId.systemDefault()
    val dayKey = DailyTransferAccounting.dayKey(nowEpochMillis, zoneId)
    var downloadedTodayBytes by remember { mutableLongStateOf(0L) }
    LaunchedEffect(resumed, records, dayKey) {
        if (!resumed) return@LaunchedEffect
        downloadedTodayBytes = transferredBytesForLocalDayOrZero {
            repository.transferredBytesForLocalDay(nowEpochMillis, zoneId)
        }
    }
    val recentRates = remember(records, nowEpochMillis) {
        speedTracker.bytesPerSecondById(records, nowEpochMillis)
    }
    var displayedRates by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    val latestRates by rememberUpdatedState(recentRates)
    LaunchedEffect(downloadingIds) {
        displayedRates = displayedRates.filterKeys { it in downloadingIds }
    }
    LaunchedEffect(resumed, hasActive) {
        if (!resumed) return@LaunchedEffect
        if (!hasActive) {
            displayedRates = emptyMap()
            return@LaunchedEffect
        }
        while (true) {
            displayedRates = latestRates
            delay(STATUS_SPEED_DISPLAY_REFRESH_MILLIS)
        }
    }
    val displayedBytesPerSecond = displayedRates
        .filterKeys { it in downloadingIds }
        .values.fold(0L, ::saturatingAdd)
    val retryPreferences by SettingsRepository.get(LocalContext.current).settings.collectAsState()
    val retrySettings = retryPreferences.automaticRetry()
    val copyPercentages by com.espitman.sdm.storage.CopyProgress.percentages.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val torrentStats by com.espitman.sdm.torrent.TorrentRuntime.telemetry.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val afterStore = remember { com.espitman.sdm.data.AfterDownload.get(context) }
    val afterRevision by afterStore.revision.collectAsState()
    var afterOpen by remember { mutableStateOf(false) }
    if(afterOpen) AfterSheet(afterStore) { afterOpen=false }
    val downloads = key(afterRevision) { orderDownloadCards(visibleDownloadCards(
        orderedDownloads(records, uiState.category).map { record ->
            mapDownloadToCard(
                record,
                nowEpochMillis,
                if (record.id in downloadingIds) displayedRates[record.id] ?: 0L else 0L,
                retrySettings,
                copyPercent = copyPercentages[record.id],
            ).let { card ->
                val message = unavailable[record.id] ?: afterStore.summary(record) ?: if (afterStore.suggest(record)) "Completed · Open in details" else null
                if (message != null) return@let card.copy(metadataValue=message)
                val stats = torrentStats[record.id]
                if (stats == null) card else card.copy(
                    metadataValue = "TORRENT · " + when { stats.checking -> "Checking pieces…"; stats.seeding -> "Seeding · ↑ ${formatBytes(stats.uploadRate.toLong())}/s"; else -> formatBytes(stats.downloadRate.toLong()) + "/s" },
                    trailing = "${stats.peers} peers · ${stats.seeds} seeds",
                )
            }
        },
        hiddenCompletedIds,
    )) }
    var clearCompletedRequested by remember { mutableStateOf(false) }
    var deletingCompleted by remember { mutableStateOf(false) }
    var overlayClosing by remember { mutableStateOf(false) }
    val overlayScope = rememberCoroutineScope()
    var networkNoticeOpen by remember { mutableStateOf(false) }
    var importLinksOpen by remember { mutableStateOf(false) }
    var exportLinksIds by remember { mutableStateOf<Set<String>?>(null) }
    if (importLinksOpen) ImportLinksSheet({ importLinksOpen = false }, onToast)
    exportLinksIds?.let { ids -> ExportLinksSheet(records, ids, { exportLinksIds = null }, onToast) }
    var showQueueSpace by remember { mutableStateOf(false) }
    if (showQueueSpace) QueueSpaceSheet { showQueueSpace = false }
    var refreshIds by remember { mutableStateOf<Set<String>?>(null) }
    refreshIds?.let { ids ->
        val targets = records.filter { it.id in ids && it.publication == null && !it.isTorrent && it.state != DownloadState.COMPLETED }
        if (targets.isNotEmpty()) RefreshDownloadLinksSheet(targets, { refreshIds = null }, onToast)
    }
    var actionNotice by remember { mutableStateOf<Pair<String, String>?>(null) }
    val downloadsListState = rememberLazyListState()
    var reorderSelectedIds by remember { mutableStateOf(setOf<String>()) }
    var draggedGroupIds by remember { mutableStateOf(setOf<String>()) }
    var draggingQueuedId by remember { mutableStateOf<String?>(null) }
    var dragQueuedOffset by remember { mutableFloatStateOf(0f) }
    var dropQueuedTargetId by remember { mutableStateOf<String?>(null) }
    var dropQueuedAfter by remember { mutableStateOf(false) }
    var dragEdgeDirection by remember { mutableIntStateOf(0) }
    val reorderPreviewIds = remember { mutableStateListOf<String>() }
    var dragStartQueuedIndex by remember { mutableIntStateOf(-1) }
    var reorderDragGeneration by remember { mutableIntStateOf(0) }
    val edgeScrollPx = with(LocalDensity.current) { 80.dp.toPx() }
    val edgeScrollStepPx = with(LocalDensity.current) { 14.dp.toPx() }
    fun updateReorderTarget(sourceId: String) {
        val layout = downloadsListState.layoutInfo
        val visible = layout.visibleItemsInfo
        val source = visible.firstOrNull { it.key == sourceId }
        if (source == null) {
            dragEdgeDirection = 0
            return
        }
        val sourceCenter = source.offset + source.size / 2f
        val movedCenter = sourceCenter + dragQueuedOffset
        val sourceIndex = reorderPreviewIds.indexOf(sourceId)
        val neighborIndex = when {
            dragQueuedOffset > 0f -> sourceIndex + 1
            dragQueuedOffset < 0f -> sourceIndex - 1
            else -> -1
        }
        val neighborId = reorderPreviewIds.getOrNull(neighborIndex)
            ?.takeIf { id -> records.any { it.id == id && it.state != DownloadState.COMPLETED } }
        val neighbor = visible.firstOrNull { it.key == neighborId }
        val neighborCenter = neighbor?.let { it.offset + it.size / 2f }
        val movingDown = neighborIndex > sourceIndex
        if (sourceIndex >= 0 && neighborCenter != null &&
            (movingDown && movedCenter > neighborCenter || !movingDown && movedCenter < neighborCenter)
        ) {
            reorderPreviewIds.removeAt(sourceIndex)
            reorderPreviewIds.add(neighborIndex, sourceId)
            dragQueuedOffset += if (movingDown) -neighbor.size.toFloat() else neighbor.size.toFloat()
            dropQueuedTargetId = null
        } else {
            dropQueuedTargetId = if (neighborCenter != null &&
                kotlin.math.abs(movedCenter - neighborCenter) < kotlin.math.abs(movedCenter - sourceCenter)
            ) neighborId else null
            dropQueuedAfter = movingDown
        }
        dragEdgeDirection = when {
            movedCenter > layout.viewportEndOffset - edgeScrollPx -> 1
            movedCenter < layout.viewportStartOffset + edgeScrollPx -> -1
            else -> 0
        }
    }
    LaunchedEffect(draggingQueuedId, dragEdgeDirection) {
        val id = draggingQueuedId ?: return@LaunchedEffect
        val direction = dragEdgeDirection
        if (direction == 0) return@LaunchedEffect
        while (draggingQueuedId == id && dragEdgeDirection == direction) {
            val consumed = downloadsListState.scrollBy(direction * edgeScrollStepPx)
            if (consumed == 0f) {
                dragEdgeDirection = 0
                break
            }
            dragQueuedOffset += consumed
            updateReorderTarget(id)
            delay(16L)
        }
    }
    val pendingActions = remember { mutableStateMapOf<String, Pair<DownloadState, String>>() }
    val pendingResumeChecks = remember { mutableStateMapOf<String, Long>() }
    var resumeCheckSequence by remember { mutableLongStateOf(0L) }
    fun showPending(id: String, label: String) {
        val state = records.firstOrNull { it.id == id }?.state ?: return
        pendingActions[id] = state to label
        overlayScope.launch {
            delay(2_000L)
            if (pendingActions[id] == (state to label)) pendingActions.remove(id)
        }
    }
    fun allowedNetworkOrNotice(): Boolean {
        val restriction = AppRepositories.networkRestriction(context)
        if (restriction.batteryBlocked()) {
            onToast("Waiting for battery or charger")
            return false
        }
        if (restriction.allowsTransfers()) return true
        networkNoticeOpen = true
        return false
    }
    fun pauseWithFeedback(id: String) {
        pendingResumeChecks.remove(id)
        showPending(id, "Pausing…")
        DownloadTransferService.pauseTransfer(context, id)
    }
    fun resumeOrShowNetworkNotice(id: String) {
        val authFailed = records.firstOrNull { it.id == id && com.espitman.sdm.domain.DownloadFailure.classify(it.error) == com.espitman.sdm.domain.DownloadFailure.BROWSER_SESSION_EXPIRED }
        if (authFailed != null) { onBrowserSignIn(authFailed); return }
        if (records.firstOrNull { it.id == id }?.schedule?.isOpen(System.currentTimeMillis()) == false) {
            onToast("Waiting for scheduled time")
            return
        }
        if (allowedNetworkOrNotice()) {
            val before = records.firstOrNull { it.id == id }
            val checkId = ++resumeCheckSequence
            pendingResumeChecks[id] = checkId
            showPending(id, "Resuming…")
            DownloadTransferService.resumeTransfer(context, id)
            overlayScope.launch {
                delay(2_000L)
                if (pendingResumeChecks[id] != checkId) return@launch
                pendingResumeChecks.remove(id)
                val after = repository.get(id)
                if (after != null && before != null &&
                    (after.state == DownloadState.FAILED || after.state == DownloadState.PAUSED) &&
                    (after.updatedAtEpochMillis >= before.updatedAtEpochMillis)
                ) {
                    actionNotice = "Download did not resume" to
                        (after.error?.let { "The retry failed: $it. Check your connection and try again." }
                            ?: "The download is still paused. Check your connection and try again.")
                }
            }
        }
    }
    val dismissOverlay: () -> Unit = {
        if (!overlayClosing) overlayScope.launch {
            overlayClosing = true
            delay(SDM_SHEET_TRAVEL_MS.toLong())
            uiState.overlay = null
            overlayClosing = false
        }
    }
    val settingsRepository = SettingsRepository.get(LocalContext.current)
    val settings by settingsRepository.settings.collectAsState()
    var selectedIds by remember { mutableStateOf(setOf<String>()) }
    var groupDialog by remember { mutableStateOf<String?>(null) }
    val groupStore = com.espitman.sdm.data.DownloadGroups.get(context)
    val groups by groupStore.groups.collectAsState()
    val views = remember { LibraryViews.get(context) }
    val view by views.current.collectAsState()
    var viewOpen by remember { mutableStateOf(false) }
    if(viewOpen) LibrarySheet(views) { viewOpen=false }
    val filtered = remember(view,downloads,records,groups) { view.cards(records,groups,downloads) }
    var collapsedGroups by remember(uiState.category, uiState.query, view) { mutableStateOf(emptySet<String>()) }
    groupDialog?.let { id ->
        DownloadGroupsSheet(records, if (id.isEmpty()) selectedIds else emptySet(), id.ifEmpty { null },
            { groupDialog = null; selectedIds = emptySet() }, onToast,
            { ids -> groupDialog = null; refreshIds = ids })
    }
    val availableSelectionIds = remember(downloads) { downloads.map { it.id }.toSet() }
    LaunchedEffect(availableSelectionIds) {
        selectedIds = pruneDownloadsSelection(selectedIds, availableSelectionIds)
    }
    val selectionMode = selectedIds.isNotEmpty()
    var reorderMode by remember { mutableStateOf(false) }
    BackHandler(reorderMode) {
        reorderMode = false
        reorderSelectedIds = emptySet()
        reorderPreviewIds.clear()
    }
    var selectionDeleteOpen by remember { mutableStateOf(false) }
    var deletingSelection by remember { mutableStateOf(false) }
    var selectionActing by remember { mutableStateOf(false) }
    LaunchedEffect(selectedDownloadId) {
        val id = selectedDownloadId ?: return@LaunchedEffect
        repository.awaitInitialized()
        if (repository.get(id) == null) onSelectedDownloadIdChange(null)
    }
    BackHandler(uiState.searchOpen) { uiState.searchOpen = false }

    val selectedRecord = resolveSelectedDownload(records, selectedDownloadId)
    val split = LocalWindowLayout.current.twoPanes && selectedRecord != null
    if (selectedDownloadId != null) {
        if (selectedRecord != null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
                Box(Modifier.fillMaxWidth(if (split) .52f else 1f).fillMaxHeight()) {
                    key(selectedRecord.id) {
                        DownloadDetailsScreen(
                            download = selectedRecord,
                            onBrowserSignIn = { onBrowserSignIn(selectedRecord) },
                            nowEpochMillis = nowEpochMillis,
                            priorityActive = DownloadPriorityMutation.isHigh(selectedRecord.priority),
                            actionScope = overlayScope,
                            onBack = { onSelectedDownloadIdChange(null) },
                            onToast = onToast,
                            onRename = { fileName ->
                                DownloadRenameCoordinator.rename(
                                    downloadId = selectedRecord.id,
                                    rawFilename = fileName,
                                    repository = repository,
                                    clock = Clock.SystemClock,
                                    contentDocuments = DocumentsContractContentDocuments(context),
                                )
                            },
                            onSchedule = { schedule ->
                                val updated = repository.updateSchedule(
                                    selectedRecord.id, schedule, System.currentTimeMillis(),
                                )
                                if (updated != null) AppRepositories.scheduleCoordinator(context).apply()
                                updated != null
                            },
                            onMoveToTop = {
                                overlayScope.launch {
                                    val after = repository.moveToTop(
                                        selectedRecord.id,
                                        System.currentTimeMillis(),
                                    )
                                    AppRepositories.queueScheduler(context).schedule()
                                    onToast(moveToTopActionMessage(selectedRecord, after))
                                }
                            },
                            onPause = {
                                dispatchTransferCardAction(
                                    action = availableTransferAction(selectedRecord, retrySettings, nowEpochMillis, torrentStats[selectedRecord.id]?.seeding == true),
                                    start = {
                                        if (selectedRecord.schedule?.isOpen(System.currentTimeMillis()) == false) {
                                            onToast("Waiting for scheduled time")
                                            return@dispatchTransferCardAction
                                        }
                                        if (!allowedNetworkOrNotice()) return@dispatchTransferCardAction
                                        overlayScope.launch {
                                            AppRepositories.queueScheduler(context).startQueued(selectedRecord.id)
                                        }
                                    },
                                    pause = {
                                        pauseWithFeedback(selectedRecord.id)
                                    },
                                    resumeOrRetry = { resumeOrShowNetworkNotice(selectedRecord.id) },
                                )
                            },
                            onCancel = {
                                DownloadTransferService.cancelTransfer(context, selectedRecord.id)
                            },
                            onPriority = {
                                val previousPriority = selectedRecord.priority
                                overlayScope.launch {
                                    val updated = AppRepositories.queueScheduler(context).togglePriority(selectedRecord.id)
                                        ?: return@launch
                                    if (updated.priority != previousPriority) {
                                        onToast(priorityToggleToast(DownloadPriorityMutation.isHigh(updated.priority)))
                                    }
                                }
                            },
                            onRevealFileInFiles = onRevealFileInFiles,
                        )
                    }
                }
            }
        }
        if (!split) {
            if (networkNoticeOpen) SdmNoticeDialog(
                title = "No internet connection",
                message = "This download remains paused. Reconnect to the internet, or use Wi-Fi if Wi-Fi only is enabled, then tap Resume.",
                onDismiss = { networkNoticeOpen = false },
            )
            actionNotice?.let { (title, message) ->
                SdmNoticeDialog(title, message) { actionNotice = null }
            }
            return
        }
    }

    BackHandler(selectionMode) {
        selectedIds = emptySet()
        selectionDeleteOpen = false
    }

    val onReorderAction: () -> Unit = {
        if (downloads.count { it.category == DownloadCategory.Queued } < 2) {
            actionNotice = "Nothing to reorder" to "Add at least two unfinished downloads to change their order."
        } else {
            reorderSelectedIds = downloads.filter { it.id in selectedIds && it.category == DownloadCategory.Queued }.map { it.id }.toSet()
            selectedIds = emptySet()
            reorderMode = true
        }
    }
    val onDownloadAllAction: () -> Unit = {
        if (records.none { it.state != DownloadState.COMPLETED }) {
            actionNotice = "Nothing to download" to "There are no unfinished downloads to start."
        } else if (allowedNetworkOrNotice()) overlayScope.launch {
            AppRepositories.queueScheduler(context).downloadAll()
        }
    }
    val onPauseAllAction: () -> Unit = {
        val pauseable = records.pauseTargets(retrySettings)
        if (pauseable.isEmpty()) {
            actionNotice = "Nothing to pause" to "There are no active or queued downloads."
        } else {
            pauseable.forEach { pendingResumeChecks.remove(it.id) }
            pauseable.forEach { showPending(it.id, "Pausing…") }
            DownloadTransferService.pauseAll(context)
        }
    }
    val onClearCompletedAction: () -> Unit = {
        if (downloads.any { it.category == DownloadCategory.Completed }) clearCompletedRequested = true
    }

    Column(Modifier.fillMaxWidth(if (split) .48f else 1f).fillMaxHeight().background(SdmBackground)) {
        if (showHeader || split) DownloadsTopBar(uiState)
        LazyColumn(
            state = downloadsListState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 112.dp),
        ) {
            item { DownloadStatusCard(records, downloadedTodayBytes, displayedBytesPerSecond, settings.connections) }
            item { Spacer(Modifier.height(18.dp)) }
            stickyHeader(key = "download-tabs") {
                Column(Modifier.fillMaxWidth().background(SdmBackground)) {
                    Spacer(Modifier.height(8.dp))
                    if (reorderMode) {
                        DownloadReorderToolbar {
                            reorderMode = false
                            reorderSelectedIds = emptySet()
                            reorderPreviewIds.clear()
                        }
                    } else if (selectionMode) {
                        DownloadSelectionToolbar(
                        count = selectedIds.size,
                        onGroup = { groupDialog = "" },
                        canPause = downloadsSelectionPauseIds(records, selectedIds, retrySettings).isNotEmpty(),
                        canResume = downloadsSelectionStartQueuedIds(records, selectedIds).isNotEmpty() ||
                            downloadsSelectionResumeOrRetryIds(records, selectedIds).isNotEmpty(),
                        canReorder = !view.custom && uiState.category != DownloadCategory.Completed && uiState.query.isBlank() &&
                            downloads.any { it.id in selectedIds && it.category == DownloadCategory.Queued },
                        onReorder = onReorderAction,
                        canRefresh = records.any { it.id in selectedIds && it.publication == null && !it.isTorrent && it.state != DownloadState.COMPLETED },
                        onRefresh = { refreshIds = selectedIds },
                        onExport = { exportLinksIds = selectedIds },
                        onClose = {
                            selectedIds = emptySet()
                            selectionDeleteOpen = false
                        },
                        onPause = {
                            if (selectionActing || deletingSelection) return@DownloadSelectionToolbar
                            selectionActing = true
                            overlayScope.launch {
                                try {
                                    val pauseIds = downloadsSelectionPauseIds(records, selectedIds, retrySettings)
                                    val succeeded = mutableSetOf<String>()
                                    pauseIds.forEach { id ->
                                        try {
                                            pauseWithFeedback(id)
                                            succeeded += id
                                        } catch (_: Throwable) {
                                        }
                                    }
                                    selectedIds = removeActedOnDownloadsSelection(selectedIds, succeeded)
                                    onToast(downloadsSelectionPauseToast(succeeded.size))
                                } finally {
                                    selectionActing = false
                                }
                            }
                        },
                        onResume = {
                            if (selectionActing || deletingSelection) return@DownloadSelectionToolbar
                            if (!allowedNetworkOrNotice()) return@DownloadSelectionToolbar
                            selectionActing = true
                            overlayScope.launch {
                                try {
                                    val succeeded = mutableSetOf<String>()
                                    downloadsSelectionStartQueuedIds(records, selectedIds).forEach { id ->
                                        try {
                                            showPending(id, "Starting…")
                                            AppRepositories.queueScheduler(context).startQueued(id)
                                            succeeded += id
                                        } catch (_: Throwable) {
                                        }
                                    }
                                    downloadsSelectionResumeOrRetryIds(records, selectedIds).forEach { id ->
                                        try {
                                            resumeOrShowNetworkNotice(id)
                                            succeeded += id
                                        } catch (_: Throwable) {
                                        }
                                    }
                                    selectedIds = removeActedOnDownloadsSelection(selectedIds, succeeded)
                                    onToast(downloadsSelectionResumeToast(succeeded.size))
                                } finally {
                                    selectionActing = false
                                }
                            }
                        },
                        onDelete = {
                            if (selectionActing || deletingSelection) return@DownloadSelectionToolbar
                            if (!downloadsSelectionDeleteTargets(records, selectedIds).isEmpty) {
                                selectionDeleteOpen = true
                            }
                        },
                        )
                    } else {
                        DownloadTabs(
                            selected = uiState.category,
                            counts = downloadTabCounts(filtered),
                            onView = { viewOpen=true },
                            onAfter = { afterOpen=true },
                            onSelect = {
                                uiState.category = it
                                uiState.query = ""
                            },
                            onDownloadAll = onDownloadAllAction,
                            onPauseAll = onPauseAllAction,
                            onClearCompleted = onClearCompletedAction,
                            onGroups = { groupDialog = "" },
                            onQueueSpace = { showQueueSpace = true },
                            onImport = { importLinksOpen = true },
                            onExport = { exportLinksIds = emptySet() },
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
            val matches = filterDownloadCards(filtered, uiState.category, uiState.query)
            val visibleDownloads = if (view.sorted) view.cards(records,groups,matches) else matches
            val previewRanks = reorderPreviewIds.withIndex().associate { it.value to it.index }
            val layout = groupLayout(visibleDownloads.map { it.id }, if (reorderMode || view.sorted) emptyList() else groups, records)
            val cardsById = visibleDownloads.associateBy { it.id }
            val renderedDownloads = if (reorderPreviewIds.isEmpty()) layout.ids.filter {
                !layout.hidden(it, collapsedGroups) || layout.visibleHeaders(it, collapsedGroups).isNotEmpty()
            }.mapNotNull(cardsById::get) else
                visibleDownloads.filter { draggingQueuedId == null || it.id !in draggedGroupIds || it.id == draggingQueuedId }
                    .sortedBy { previewRanks[it.id] ?: Int.MAX_VALUE }
            if (renderedDownloads.isEmpty()) {
                item { EmptyDownloads(uiState.category) }
            } else {
                itemsIndexed(renderedDownloads, key = { _, row -> row.id }) { index, item ->
                    val root = layout.owners[item.id]?.firstOrNull()
                    fun sameTree(at: Int) = root != null &&
                        renderedDownloads.getOrNull(at)?.let { layout.owners[it.id]?.firstOrNull() } == root
                    val fromPrevious = sameTree(index - 1)
                    val toNext = sameTree(index + 1)
                    val cardGap = 10.dp
                    val headers = layout.visibleHeaders(item.id, collapsedGroups)
                    val hidden = layout.hidden(item.id, collapsedGroups)
                    val accent = SdmGold.copy(alpha = .8f)
                    fun Modifier.groupLine(first: Boolean, tail: androidx.compose.ui.unit.Dp) =
                        if (root == null) this else drawWithContent {
                            drawContent()
                            val x = (-8).dp.toPx()
                            val start = if (first) 6.dp.toPx() else 0f
                            drawLine(accent, Offset(x, start), Offset(x, size.height + tail.toPx()),
                                strokeWidth = 2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                        }
                    if (headers.isNotEmpty()) {
                        Column(Modifier.groupLine(!fromPrevious, if (hidden && !toNext) (-15).dp else 0.dp)) {
                            headers.forEach { header ->
                                val collapsed = header.id in collapsedGroups
                                GroupBanner(header, collapsed, {
                                    collapsedGroups = if (collapsed) collapsedGroups - header.id else collapsedGroups + header.id
                                }, { groupDialog = header.id })
                            }
                        }
                    }
                    if (hidden) return@itemsIndexed
                    val canReorder = canReorderDownloadCard(item, uiState.category, uiState.query,
                        false, reorderMode)
                    val insertionGold = SdmGold
                    Box(
                        Modifier.fillMaxWidth()
                            .groupLine(!fromPrevious && headers.isEmpty(), if (toNext) cardGap else (-6).dp)
                            .then(if (draggingQueuedId == item.id) Modifier else Modifier.animateItem(
                                fadeInSpec = null,
                                fadeOutSpec = null,
                                placementSpec = tween(170),
                            ))
                            .zIndex(if (draggingQueuedId == item.id) 3f else 0f)
                            .drawWithContent {
                                drawContent()
                                if (dropQueuedTargetId == item.id) {
                                    val y = if (dropQueuedAfter) size.height else 0f
                                    drawLine(insertionGold, Offset(0f, y), Offset(size.width, y), strokeWidth = 2.dp.toPx())
                                }
                            },
                    ) {
                    DownloadCard(
                        item = pendingActions[item.id]?.let { item.copy(metadataValue = it.second, trailing = it.second) } ?: item,
                        selected = item.id in (if (reorderMode) reorderSelectedIds else selectedIds),
                        selectionMode = selectionMode || reorderMode,
                        dragCount = if (draggingQueuedId == item.id) draggedGroupIds.size else 0,
                        reorderEnabled = canReorder,
                        dragging = draggingQueuedId == item.id,
                        dropTarget = dropQueuedTargetId == item.id,
                        dropAfter = dropQueuedAfter,
                        dragOffset = if (draggingQueuedId == item.id) dragQueuedOffset else 0f,
                        onDragStart = {
                            reorderDragGeneration++
                            reorderPreviewIds.clear()
                            draggedGroupIds = if (item.id in reorderSelectedIds) reorderSelectedIds.filter { id ->
                                records.any { it.id == id && it.state != DownloadState.COMPLETED }
                            }.toSet() else setOf(item.id)
                            reorderPreviewIds.addAll(renderedDownloads.map { it.id }.filter { it !in draggedGroupIds || it == item.id })
                            dragStartQueuedIndex = reorderPreviewIds.indexOf(item.id)
                            draggingQueuedId = item.id
                            val sourceLayout = downloadsListState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == item.id }
                            dragQueuedOffset = downloadsListState.layoutInfo.visibleItemsInfo
                                .filter { it.key in draggedGroupIds && it.key != item.id && sourceLayout != null && it.index < sourceLayout.index }
                                .sumOf { it.size + downloadsListState.layoutInfo.mainAxisItemSpacing }.toFloat()
                            dropQueuedTargetId = null
                            dragEdgeDirection = 0
                        },
                        onDragBy = { delta ->
                            dragQueuedOffset += delta
                            updateReorderTarget(item.id)
                        },
                        onDragEnd = {
                            val finishedGeneration = reorderDragGeneration
                            val nextOrder = reorderPreviewIds.filter { id ->
                                records.any { it.id == id && it.state != DownloadState.COMPLETED }
                            }
                            val sourceIndex = nextOrder.indexOf(item.id)
                            val changed = sourceIndex >= 0 && (sourceIndex != dragStartQueuedIndex || draggedGroupIds.size > 1)
                            val finishedGroupIds = draggedGroupIds
                            val targetId = if (sourceIndex > 0) nextOrder[sourceIndex - 1]
                                else nextOrder.getOrNull(1)
                            val after = sourceIndex > 0
                            draggingQueuedId = null
                            dragQueuedOffset = 0f
                            dropQueuedTargetId = null
                            dragEdgeDirection = 0
                            dragStartQueuedIndex = -1
                            if (changed && targetId != null) overlayScope.launch {
                                try {
                                    if (repository.reorderQueuedGroup(finishedGroupIds, targetId, after, System.currentTimeMillis())) {
                                        AppRepositories.queueScheduler(context).schedule()
                                    }
                                } finally {
                                    if (reorderDragGeneration == finishedGeneration && draggingQueuedId == null) {
                                        reorderPreviewIds.clear()
                                    }
                                }
                            } else reorderPreviewIds.clear()
                        },
                        onDragCancel = {
                            draggingQueuedId = null
                            dragQueuedOffset = 0f
                            dropQueuedTargetId = null
                            dragEdgeDirection = 0
                            dragStartQueuedIndex = -1
                            reorderPreviewIds.clear()
                        },
                        onOpen = { if (!reorderMode) onSelectedDownloadIdChange(item.id) },
                        onToggleSelection = {
                            if (reorderMode) {
                                if (canReorder) reorderSelectedIds = toggleDownloadsSelection(reorderSelectedIds, item.id)
                            } else selectedIds = toggleDownloadsSelection(selectedIds, item.id)
                        },
                        onLongPressSelect = {
                            if (reorderMode) { if (canReorder) reorderSelectedIds = reorderSelectedIds + item.id }
                            else selectedIds = selectedIds + item.id
                        },
                        onAction = {
                            if (reorderMode) return@DownloadCard
                            val record = records.firstOrNull { it.id == item.id }
                            if (record?.state == DownloadState.FAILED && record.publication == null &&
                                com.espitman.sdm.domain.DownloadFailure.classify(record.error) == com.espitman.sdm.domain.DownloadFailure.BROWSER_SESSION_EXPIRED) {
                                onBrowserSignIn(record)
                                return@DownloadCard
                            }
                            if (record?.state == DownloadState.FAILED && record.publication == null &&
                                com.espitman.sdm.domain.DownloadFailure.classify(record.error) == com.espitman.sdm.domain.DownloadFailure.EXPIRED_LINK) {
                                refreshIds = setOf(record.id)
                                return@DownloadCard
                            }
                            val action = record?.let { availableTransferAction(it, retrySettings, nowEpochMillis, torrentStats[it.id]?.seeding == true) }
                            if (action == null || action == TransferCardAction.None) {
                                Unit
                            } else {
                                dispatchTransferCardAction(
                                    action = action,
                                    start = {
                                        if (!allowedNetworkOrNotice()) return@dispatchTransferCardAction
                                        overlayScope.launch {
                                            AppRepositories.queueScheduler(context).startQueued(item.id)
                                        }
                                    },
                                    pause = {
                                        pauseWithFeedback(item.id)
                                    },
                                    resumeOrRetry = { resumeOrShowNetworkNotice(item.id) },
                                )
                            }
                        },
                    )
                    if (dropQueuedTargetId == item.id) {
                        Box(
                            Modifier.align(if (dropQueuedAfter) Alignment.BottomCenter else Alignment.TopCenter)
                                .offset(y = if (dropQueuedAfter) 5.dp else (-5).dp)
                                .fillMaxWidth(.92f)
                                .height(3.dp)
                                .background(SdmGold, CircleShape)
                                .zIndex(2f),
                        )
                    }
                    }
                    Spacer(Modifier.height(cardGap))
                }
            }
        }
    }

    val selectionDeleteTargets = remember(selectionDeleteOpen, records, selectedIds) {
        if (!selectionDeleteOpen) {
            DownloadsSelectionDeleteTargets(emptyList(), emptyList())
        } else {
            downloadsSelectionDeleteTargets(records, selectedIds)
        }
    }
    LaunchedEffect(selectionDeleteOpen, selectionDeleteTargets.isEmpty, deletingSelection) {
        if (selectionDeleteOpen && selectionDeleteTargets.isEmpty && !deletingSelection) {
            selectionDeleteOpen = false
        }
    }
    if (selectionDeleteOpen && !selectionDeleteTargets.isEmpty) {
        val copy = downloadsSelectionDeleteCopy(selectionDeleteTargets)
        val incompleteIds = selectionDeleteTargets.incompleteIds
        val completedIds = selectionDeleteTargets.completedIds
        SdmConfirmDialog(
            title = copy.title,
            message = copy.message,
            dismissLabel = copy.dismissLabel,
            confirmLabel = copy.confirmLabel,
            deleteFileLabel = copy.deleteFileLabel,
            submitting = deletingSelection,
            onDismiss = { if (!deletingSelection) selectionDeleteOpen = false },
            onConfirm = {
                if (deletingSelection) return@SdmConfirmDialog
                deletingSelection = true
                overlayScope.launch {
                    try {
                        val succeeded = mutableSetOf<String>()
                        var incompleteFailed = 0
                        incompleteIds.forEach { id ->
                            val deleted = try {
                                IncompleteDownloadDeleteCoordinator.delete(id, repository) { cancelId ->
                                    DownloadTransferService.cancelTransfer(context, cancelId)
                                }
                            } catch (_: Throwable) {
                                false
                            }
                            if (deleted) succeeded += id else incompleteFailed += 1
                        }
                        if (completedIds.isNotEmpty()) {
                            hiddenCompletedIds = completedVisibility.hide(completedIds)
                            succeeded += completedIds
                        }
                        selectedIds = removeActedOnDownloadsSelection(selectedIds, succeeded)
                        onToast(
                            downloadsSelectionDeleteToast(
                                incompleteSucceeded = incompleteIds.size - incompleteFailed,
                                incompleteFailed = incompleteFailed,
                                completedSucceeded = completedIds.size,
                                completedFailed = 0,
                                deleteCompletedFiles = false,
                            ),
                        )
                        if (incompleteFailed == 0) selectionDeleteOpen = false
                    } finally {
                        deletingSelection = false
                    }
                }
            },
            onDeleteFile = if (copy.deleteFileLabel == null) {
                null
            } else {
                {
                    if (!deletingSelection) {
                        deletingSelection = true
                        overlayScope.launch {
                            try {
                                val succeeded = mutableSetOf<String>()
                                var incompleteFailed = 0
                                var completedFailed = 0
                                incompleteIds.forEach { id ->
                                    val deleted = try {
                                        IncompleteDownloadDeleteCoordinator.delete(id, repository) { cancelId ->
                                            DownloadTransferService.cancelTransfer(context, cancelId)
                                        }
                                    } catch (_: Throwable) {
                                        false
                                    }
                                    if (deleted) succeeded += id else incompleteFailed += 1
                                }
                                completedIds.forEach { id ->
                                    val result = try {
                                        CompletedFileDeleteCoordinator.delete(
                                            id,
                                            repository,
                                            DocumentsContractContentDocuments(context),
                                        )
                                    } catch (_: Throwable) {
                                        null
                                    }
                                    if (result != null && shouldCloseDeleteDialog(result)) {
                                        succeeded += id
                                    } else {
                                        completedFailed += 1
                                    }
                                }
                                selectedIds = removeActedOnDownloadsSelection(selectedIds, succeeded)
                                onToast(
                                    downloadsSelectionDeleteToast(
                                        incompleteSucceeded = incompleteIds.size - incompleteFailed,
                                        incompleteFailed = incompleteFailed,
                                        completedSucceeded = completedIds.size - completedFailed,
                                        completedFailed = completedFailed,
                                        deleteCompletedFiles = true,
                                    ),
                                )
                                if (incompleteFailed == 0 && completedFailed == 0) selectionDeleteOpen = false
                            } finally {
                                deletingSelection = false
                            }
                        }
                    }
                }
            },
        )
    }
    if (clearCompletedRequested) {
        val visibleCompletedIds = downloads.filter { it.category == DownloadCategory.Completed }.map { it.id }
        SdmConfirmDialog(
            title = "Clear Completed list?",
            message = "Choose whether to keep the ${visibleCompletedIds.size} downloaded files in Files.",
            dismissLabel = "Keep in list",
            confirmLabel = "Clear list only",
            deleteFileLabel = "Clear list and delete files",
            submitting = deletingCompleted,
            onDismiss = { if (!deletingCompleted) clearCompletedRequested = false },
            onConfirm = {
                if (deletingCompleted) return@SdmConfirmDialog
                deletingCompleted = true
                overlayScope.launch {
                    try {
                        hiddenCompletedIds = completedVisibility.hide(visibleCompletedIds)
                        onToast("Completed list cleared. Files remain in Files.")
                        clearCompletedRequested = false
                    } finally {
                        deletingCompleted = false
                    }
                }
            },
            onDeleteFile = {
                if (deletingCompleted) return@SdmConfirmDialog
                deletingCompleted = true
                overlayScope.launch {
                    try {
                        val results = visibleCompletedIds.map { id ->
                            CompletedFileDeleteCoordinator.delete(
                                id,
                                repository,
                                DocumentsContractContentDocuments(context),
                            )
                        }
                        val failures = results.filterNot(::shouldCloseDeleteDialog)
                        if (failures.isEmpty()) {
                            clearCompletedRequested = false
                            onToast("Completed downloads and files deleted")
                        } else {
                            onToast("${failures.size} files could not be deleted. Please try again.")
                        }
                    } finally {
                        deletingCompleted = false
                    }
                }
            },
        )
    }
    if (networkNoticeOpen) SdmNoticeDialog(
        title = "No internet connection",
        message = "Downloads cannot start on this connection. Reconnect to the internet, or use Wi-Fi if Wi-Fi only is enabled, then try again.",
        onDismiss = { networkNoticeOpen = false },
    )
    actionNotice?.let { (title, message) ->
        SdmNoticeDialog(title, message) { actionNotice = null }
    }

    CompositionLocalProvider(LocalHomeSheetVisible provides !overlayClosing) { when (uiState.overlay) {
        HomeOverlay.KeepActive -> {
            var enabled by remember { mutableStateOf(settings.keepActive) }
            var duration by remember { mutableStateOf(settings.keepActiveDuration) }
            KeepActiveSheet(enabled, { enabled = it }, duration, { duration = it }, dismissOverlay) { message ->
                settingsRepository.update { it.copy(keepActive = enabled, keepActiveDuration = duration) }
                onToast(message)
            }
        }
        HomeOverlay.SpeedLimit -> {
            var unlimited by remember { mutableStateOf(settings.unlimitedSpeed) }
            var limit by remember { mutableFloatStateOf(settings.speedLimitMbps) }
            var wifiOnly by remember { mutableStateOf(settings.speedLimitWifiOnly) }
            SpeedLimitSheet(unlimited, { unlimited = it }, limit, { limit = it }, wifiOnly, { wifiOnly = it }, dismissOverlay) { message ->
                settingsRepository.update { it.copy(unlimitedSpeed = unlimited, speedLimitMbps = limit, speedLimitWifiOnly = wifiOnly) }
                onToast(message)
            }
        }
        HomeOverlay.Preferences -> PreferencesSheet(dismissOverlay, onToast, onOpenSettings)
        else -> Unit
    } }
}

@Composable
internal fun DownloadsTopBar(uiState: DownloadsUiState) {
    DownloadsHeader(
        searchOpen = uiState.searchOpen,
        query = uiState.query,
        onQueryChange = { uiState.query = it },
        onSearch = {
            uiState.searchOpen = !uiState.searchOpen
            if (!uiState.searchOpen) uiState.query = ""
        },
    )
}

@Composable
private fun DownloadsHeader(
    searchOpen: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
) {
    val searchFocusRequester = remember { FocusRequester() }
    LaunchedEffect(searchOpen) {
        if (searchOpen) {
            delay(50)
            searchFocusRequester.requestFocus()
        }
    }
    Box(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().background(SdmBackground)) {
            Row(Modifier.fillMaxWidth().padding(top = designHeaderTopSpace()).height(63.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(36.dp).background(sdmColor(0xFF171712, 0xFFF2EAD2), RoundedCornerShape(11.dp)).border(1.dp, SdmGold.copy(alpha = .5f), RoundedCornerShape(11.dp)), contentAlignment = Alignment.Center) { Text("SD", color = SdmGoldHigh, fontSize = 13.sp, fontWeight = FontWeight.Black) }
                Spacer(Modifier.width(10.dp))
                Text("Downloads", color = SdmText, fontSize = 18.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.36).sp, modifier = Modifier.weight(1f))
                IconButton(onClick = onSearch, modifier = Modifier.size(42.dp)) { Icon(SdmIcons.Search, "Search downloads", tint = SdmText, modifier = Modifier.size(21.dp)) }
            }
            HorizontalDivider(thickness = 1.dp, color = SdmGold.copy(alpha = .14f))
            AnimatedVisibility(searchOpen, enter = fadeIn(tween(140)), exit = fadeOut(tween(120))) {
                Box(Modifier.fillMaxWidth().padding(start = 16.dp, top = 16.dp, end = 16.dp)) {
                    BasicTextField(
                        value = query, onValueChange = onQueryChange, singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = SdmText, fontSize = 13.sp), cursorBrush = SolidColor(SdmGold),
                        modifier = Modifier.fillMaxWidth().height(48.dp).background(SdmSurface, RoundedCornerShape(14.dp)).border(1.dp, SdmLine, RoundedCornerShape(14.dp)).padding(start = 46.dp, end = 42.dp).focusRequester(searchFocusRequester),
                        decorationBox = { inner -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) { if (query.isEmpty()) Text("Search filenames", color = sdmColor(0xFF77746D, 0xFF77736A), fontSize = 13.sp); inner() } },
                    )
                    Icon(SdmIcons.Search, null, tint = SdmMuted, modifier = Modifier.align(Alignment.CenterStart).padding(start = 14.dp).size(20.dp))
                    if (query.isNotEmpty()) IconButton(onClick = { onQueryChange("") }, modifier = Modifier.align(Alignment.CenterEnd).size(42.dp)) { Icon(SdmIcons.Close, "Clear search", tint = SdmMuted, modifier = Modifier.size(17.dp)) }
                }
            }
        }

    }
}

@Composable
private fun HomeMenuItem(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).clickable(remember { MutableInteractionSource() }, null, onClick = onClick).padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(34.dp).background(sdmColor(0xFF242318, 0xFFF2EAD2), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) { Icon(icon, null, tint = SdmGoldHigh, modifier = Modifier.size(17.dp)) }
        Column(Modifier.weight(1f)) { Text(title, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1); Text(subtitle, color = SdmMuted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp)) }
    }
}

@Composable
internal fun DownloadStatusCard(
    records: List<Download>,
    downloadedTodayBytes: Long,
    recentBytesPerSecond: Long,
    connectionsPerDownload: Int,
) {
    val values = downloadStatusCardValues(records, downloadedTodayBytes, recentBytesPerSecond, connectionsPerDownload)
    if (LocalWindowLayout.current.compactLandscape) {
        Surface(color = SdmSurface, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, SdmGold.copy(alpha = .34f))) {
            Row(Modifier.fillMaxWidth().padding(12.dp)) {
                DownloadStat("${values.speedValue} ${values.speedUnit}", "${values.activeCount} active", Modifier.weight(1f))
                DownloadStat(values.downloadedToday, "Downloaded today", Modifier.weight(1f))
                DownloadStat(values.remaining, "Remaining", Modifier.weight(1f))
                DownloadStat(values.connections, "Connections", Modifier.weight(1f))
            }
        }
        return
    }
    Surface(color = SdmSurface, shape = RoundedCornerShape(20.dp), border = BorderStroke(1.dp, SdmGold.copy(alpha = .34f)), modifier = Modifier.fillMaxWidth()) {
        Box {
            Text("SDM", color = SdmGold.copy(alpha = .055f), fontSize = 86.sp, lineHeight = 86.sp, letterSpacing = (-6.8).sp, fontWeight = FontWeight.Black, modifier = Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 12.dp))
            Column(Modifier.padding(20.dp)) {
                Row(verticalAlignment = Alignment.Top) { Text("PREMIUM STATUS", color = SdmGoldHigh, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.43.sp, modifier = Modifier.weight(1f)); Box(Modifier.padding(top = 3.dp).size(7.dp).background(SdmSuccess, CircleShape)); Spacer(Modifier.width(6.dp)); Text("${values.activeCount} active", color = SdmSuccess, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                Row(Modifier.padding(top = 10.dp).height(44.dp), verticalAlignment = Alignment.Bottom) { Text(values.speedValue, fontSize = 40.sp, lineHeight = 44.sp, letterSpacing = (-1.8).sp, fontWeight = FontWeight.Black); Spacer(Modifier.width(6.dp)); Text(values.speedUnit, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 3.dp)) }
                Text("Aggregate download speed", color = SdmMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 7.dp, bottom = 14.dp))
                Row(Modifier.fillMaxWidth()) { DownloadStat(values.downloadedToday, "Downloaded today", Modifier.weight(1f)); VerticalDivider(); DownloadStat(values.remaining, "Remaining", Modifier.weight(1f).padding(start = 10.dp)); VerticalDivider(); DownloadStat(values.connections, "Connections", Modifier.weight(1f).padding(start = 10.dp)) }
            }
        }
    }
}

@Composable private fun VerticalDivider() = Box(Modifier.width(1.dp).height(36.dp).background(SdmLine))
@Composable private fun DownloadStat(value: String, label: String, modifier: Modifier) { Column(modifier.padding(end = 7.dp)) { Text(value, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1); Text(label, color = SdmMuted, fontSize = 10.sp, lineHeight = 13.sp, modifier = Modifier.padding(top = 4.dp)) } }

@Composable
private fun DownloadReorderToolbar(onDone: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(48.dp).background(SdmGold, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(SdmIcons.Sort, null, tint = SdmBackground, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(9.dp))
        Text("Tap to select · hold handle to move", color = SdmBackground, fontSize = 12.sp,
            fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
        Surface(onClick = onDone, color = SdmBackground, contentColor = SdmGoldHigh,
            shape = RoundedCornerShape(9.dp), modifier = Modifier.height(30.dp)) {
            Box(Modifier.padding(horizontal = 13.dp), contentAlignment = Alignment.Center) {
                Text("Done", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}

@Composable
private fun DownloadSelectionToolbar(
    onGroup: () -> Unit,
    count: Int,
    canPause: Boolean,
    canResume: Boolean,
    canReorder: Boolean,
    onReorder: () -> Unit,
    canRefresh: Boolean,
    onRefresh: () -> Unit,
    onExport: () -> Unit,
    onClose: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onDelete: () -> Unit,
) {
    val onGold = sdmColor(0xFF080808, 0xFF181713)
    Row(
        Modifier.fillMaxWidth().height(48.dp)
            .background(SdmGold, RoundedCornerShape(14.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.padding(start = 4.dp).size(28.dp).background(onGold, CircleShape),
            contentAlignment = Alignment.Center) {
            Text(count.toString(), color = SdmGold, fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold, maxLines = 1)
        }
        Box(Modifier.size(28.dp).clickable(role = Role.Button, onClick = onClose),
            contentAlignment = Alignment.Center) {
            Icon(SdmIcons.Close, "Close selection", tint = onGold, modifier = Modifier.size(20.dp))
        }
        val actionScroll = rememberScrollState()
        BoxWithConstraints(Modifier.weight(1f)) {
            val actionWidth = (maxWidth - 12.dp) / 4
            Row(Modifier.fillMaxWidth().horizontalScroll(actionScroll),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                SelectionActionButton("Pause", SdmIcons.Pause, Modifier.width(actionWidth), canPause, onPause)
                SelectionActionButton("Resume", SdmIcons.Play, Modifier.width(actionWidth), canResume, onResume)
                SelectionActionButton("Group", SdmIcons.Layers, Modifier.width(actionWidth), true, onGroup)
                SelectionActionButton("Reorder", SdmIcons.Reorder, Modifier.width(actionWidth), canReorder, onReorder)
                SelectionActionButton("Delete", SdmIcons.Delete, Modifier.width(actionWidth), true, onDelete, danger = true)
                SelectionActionButton("Refresh links", SdmIcons.Link, Modifier.width(actionWidth), canRefresh, onRefresh)
                SelectionActionButton("Export links", SdmIcons.Share, Modifier.width(actionWidth), true, onExport)
            }
            if (actionScroll.canScrollForward) Box(Modifier.align(Alignment.CenterEnd).width(12.dp).height(28.dp)
                .background(Brush.horizontalGradient(listOf(Color.Transparent, SdmGold))))
            if (actionScroll.canScrollBackward) Box(Modifier.align(Alignment.CenterStart).width(8.dp).height(28.dp)
                .background(Brush.horizontalGradient(listOf(SdmGold, Color.Transparent))))
        }
    }
}

@Composable
private fun SelectionActionButton(
    label: String,
    icon: ImageVector,
    modifier: Modifier,
    enabled: Boolean,
    onClick: () -> Unit,
    danger: Boolean = false,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        color = sdmColor(0xFF121315, 0xFF181713),
        contentColor = if (danger) sdmColor(0xFFEF756B, 0xFFEF756B) else sdmColor(0xFFF3D675, 0xFFD4AF37),
        shape = RoundedCornerShape(9.dp),
        modifier = modifier.height(28.dp).alpha(if (enabled) 1f else .38f),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(icon, label, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
internal fun DownloadTabs(
    selected: DownloadCategory,
    counts: Map<DownloadCategory, Int>,
    onSelect: (DownloadCategory) -> Unit,
    onDownloadAll: () -> Unit,
    onPauseAll: () -> Unit,
    onClearCompleted: () -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onAfter: (() -> Unit)? = null,
    onView: (() -> Unit)? = null,
    onQueueSpace: (() -> Unit)? = null,
    onGroups: (() -> Unit)? = null,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    Box(Modifier.fillMaxWidth().background(SdmSurface, RoundedCornerShape(14.dp))) {
        Row(
            Modifier.fillMaxWidth().padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DownloadCategory.entries.forEach { category ->
                val active = selected == category
                Box(
                    Modifier
                        .weight(if (category == DownloadCategory.Completed) 1.5f else 1f)
                        .height(40.dp)
                        .background(if (active) sdmColor(0xFF25251F, 0xFFF5EDD4) else Color.Transparent, RoundedCornerShape(10.dp))
                        .then(if (active) Modifier.border(1.dp, SdmGold.copy(alpha = .28f), RoundedCornerShape(10.dp)) else Modifier)
                        .clickable { onSelect(category) }
                        .padding(horizontal = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(category.label, color = if (active) SdmGoldHigh else SdmMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                        Text((counts[category] ?: 0).toString(), color = (if (active) SdmGoldHigh else SdmMuted).copy(alpha = .55f), fontSize = 9.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
                    }
                }
            }
            Box(Modifier.width(1.dp).height(28.dp).background(SdmLine))
            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                IconButton(onClick = { menuOpen = !menuOpen }, modifier = Modifier.size(40.dp)) {
                    Icon(SdmIcons.More, "Download actions", tint = SdmMuted, modifier = Modifier.size(20.dp))
                }
                if (menuOpen) Popup(
                    alignment = Alignment.TopEnd,
                    offset = IntOffset(0, with(density) { 44.dp.roundToPx() }),
                    onDismissRequest = { menuOpen = false },
                    properties = PopupProperties(focusable = true),
                ) {
                    Surface(
                        color = sdmColor(0xFF1B1C1F, 0xFFFFFFFF),
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, SdmLine),
                        shadowElevation = 18.dp,
                        modifier = Modifier.width(216.dp),
                    ) {
                        Column(Modifier.padding(8.dp)) {
                            val actions = if (selected == DownloadCategory.Completed) {
                                listOf(Triple("Clear All", SdmIcons.Delete, onClearCompleted))
                            } else {
                                listOf(
                                    Triple("Download All", SdmIcons.DownloadAll, onDownloadAll),
                                    Triple("Pause All", SdmIcons.Pause, onPauseAll),
                                )
                            }
                            val storage = listOfNotNull(onAfter?.let { Triple("After download", SdmIcons.FolderPlain, it) }, onView?.let { Triple("Sort & filter", SdmIcons.Search, it) }, onGroups?.let { Triple("Download groups", SdmIcons.Layers, it) }, onQueueSpace?.let { Triple("Queue storage", SdmIcons.FolderPlain, it) })
                            (actions + storage + listOf(Triple("Import links", SdmIcons.File, onImport), Triple("Export links", SdmIcons.Share, onExport))).forEach { (label, icon, action) ->
                                Row(
                                    Modifier.fillMaxWidth().height(48.dp).clickable {
                                        menuOpen = false
                                        action()
                                    }.padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(icon, null, tint = if (label == "Download All") SdmGoldHigh else SdmMuted,
                                        modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(12.dp))
                                    Text(label, color = SdmText, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyDownloads(category: DownloadCategory) {
    SdmEmptyState(
        emptyDownloadsTitle(category),
        emptyDownloadsDescription(category),
    )
}

@Composable
internal fun SdmEmptyState(title: String, description: String) {
    val textStyle = MaterialTheme.typography.bodyLarge.copy(
        fontSize = 16.sp,
        lineHeight = 24.8.sp,
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
        textAlign = TextAlign.Center,
    )
    // A native paragraph rounds its 24.8sp line box up. Round the complete
    // line-height + CSS margin once so a fractional density does not add a
    // second pixel between the two lines.
    val lineGap = with(LocalDensity.current) {
        ((textStyle.lineHeight.toPx() + 5.dp.toPx()).roundToInt() - ceil(textStyle.lineHeight.toPx()).toInt()).toDp()
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, color = SdmText, fontWeight = FontWeight.Bold, style = textStyle)
        Text(description, color = SdmMuted, style = textStyle, modifier = Modifier.padding(top = lineGap))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DownloadCard(
    item: DownloadCardModel,
    selected: Boolean = false,
    selectionMode: Boolean = false,
    reorderEnabled: Boolean = false,
    dragging: Boolean = false,
    dragCount: Int = 0,
    dropTarget: Boolean = false,
    dropAfter: Boolean = false,
    dragOffset: Float = 0f,
    onDragStart: () -> Unit = {},
    onDragBy: (Float) -> Unit = {},
    onDragEnd: () -> Unit = {},
    onDragCancel: () -> Unit = {},
    onOpen: (() -> Unit)?,
    onToggleSelection: () -> Unit = {},
    onLongPressSelect: () -> Unit = {},
    onAction: () -> Unit,
) {
    val queued = item.isQueued
    val currentDragStart by rememberUpdatedState(onDragStart)
    val currentDragBy by rememberUpdatedState(onDragBy)
    val currentDragEnd by rememberUpdatedState(onDragEnd)
    val currentDragCancel by rememberUpdatedState(onDragCancel)
    val targetFade by animateFloatAsState(
        targetValue = if (dropTarget) 1f else 0f,
        animationSpec = tween(180),
        label = "Reorder target fade",
    )
    Box(Modifier.fillMaxWidth()
        .zIndex(if (dragging) 1f else 0f)
        .graphicsLayer { translationY = dragOffset }) {
    Surface(
        color = if (selected) sdmColor(0xFF211F17, 0xFFF5EDD4) else SdmSurface,
        contentColor = SdmText,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, if (selected || dragging) SdmGold.copy(alpha = .65f) else SdmLine),
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { if (dragging) shadowElevation = 12.dp.toPx() }
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                if (targetFade > 0f) {
                    val farFade = Color.Black.copy(alpha = .12f * targetFade)
                    val middleFade = Color.Black.copy(alpha = .45f * targetFade)
                    val nearFade = Color.Black.copy(alpha = .88f * targetFade)
                    drawRect(
                        brush = Brush.verticalGradient(
                            colorStops = if (dropAfter) arrayOf(
                                0f to farFade,
                                .55f to middleFade,
                                1f to nearFade,
                            ) else arrayOf(
                                0f to nearFade,
                                .45f to middleFade,
                                1f to farFade,
                            ),
                        ),
                        blendMode = BlendMode.DstOut,
                    )
                }
            }
            .combinedClickable(
                onClick = { if (selectionMode) onToggleSelection() else onOpen?.invoke() },
                onLongClick = onLongPressSelect,
            )
            .semantics {
                if (selectionMode) {
                    stateDescription = if (selected) "Selected" else "Not selected"
                }
            },
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    Modifier
                        .size(width = 46.dp, height = 52.dp)
                        .background(
                            if (selected) sdmColor(0xFF2A2616, 0xFFF5EDD4)
                            else if (queued) sdmColor(0xFF17181A, 0xFFF0ECE3)
                            else sdmColor(0xFF181813, 0xFFF2EAD2),
                            RoundedCornerShape(12.dp),
                        )
                        .border(
                            1.dp,
                            if (selected) SdmGold.copy(alpha = .7f) else if (queued) SdmLine else SdmGold.copy(alpha = .3f),
                            RoundedCornerShape(12.dp),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        item.type,
                        color = if (selected || !queued) SdmGoldHigh else SdmMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = .6.sp,
                    )
                    if (dragging && dragCount > 1) {
                        Box(Modifier.align(Alignment.TopEnd).offset(x = 8.dp, y = (-7).dp)
                            .background(SdmGold, RoundedCornerShape(7.dp)).padding(horizontal = 6.dp, vertical = 3.dp)) {
                            Text("$dragCount", color = SdmBackground, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                    if (selected) {
                        Box(
                            Modifier.align(Alignment.BottomEnd)
                                .offset(x = 6.dp, y = 6.dp)
                                .size(18.dp)
                                .background(SdmGold, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(SdmIcons.Check, "Selected", tint = SdmBackground, modifier = Modifier.size(11.dp))
                        }
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) { Text(item.name, fontSize = 14.sp, lineHeight = 18.9.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis); Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) { Text(item.size, color = SdmMuted, fontSize = 11.sp); Spacer(Modifier.width(8.dp)); Box(Modifier.size(3.dp).background(sdmColor(0xFF5E5C56, 0xFF8C887E), CircleShape)); Spacer(Modifier.width(8.dp)); Text(item.metadataValue, color = SdmMuted, fontSize = 11.sp) } }
                Spacer(Modifier.width(6.dp))
                if (item.category == DownloadCategory.Completed) {
                    Box(Modifier.size(width = 32.dp, height = 44.dp), contentAlignment = Alignment.Center) {
                        Icon(SdmIcons.Check, "Completed", tint = SdmGoldHigh, modifier = Modifier.size(19.dp))
                    }
                } else {
                    Box(
                        Modifier
                            .size(width = 32.dp, height = 44.dp)
                            .then(if (reorderEnabled) Modifier.pointerInput(item.id) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { currentDragStart() },
                                    onDragEnd = { currentDragEnd() },
                                    onDragCancel = { currentDragCancel() },
                                    onDrag = { change, amount -> change.consume(); currentDragBy(amount.y) },
                                )
                            } else Modifier.clickable(
                                role = Role.Button, onClick = if (selectionMode) onToggleSelection else onAction)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (reorderEnabled) SdmIcons.Sort else if (item.metadataValue == "Error · Link expired") SdmIcons.Link else if (item.showPlayAction) SdmIcons.Play else SdmIcons.Pause,
                            if (reorderEnabled) "Drag to reorder" else if (item.metadataValue == "Error · Link expired") "Refresh link" else if (item.trailing == "Sign in again") "Sign in again" else if (item.trailing == "Retry") "Retry" else if (item.showPlayAction) "Start" else "Pause",
                            tint = SdmGoldHigh,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
            }
            Box(Modifier.fillMaxWidth().padding(top = 14.dp).height(3.dp).background(sdmColor(0xFF34332F, 0xFFDED8CB), CircleShape)) { Box(Modifier.fillMaxWidth(if (queued) 0f else item.progress).height(3.dp).background(SdmGold, CircleShape)) }
            Row(Modifier.fillMaxWidth().padding(top = 9.dp)) { Text(item.progressLabel, color = SdmGoldHigh, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)); Text(if (item.metadataValue == "Error · Link expired") "Refresh link" else item.trailing, color = SdmMuted, fontSize = 11.sp) }
        }
    }
    if (item.speedLimitBytesPerSecond != null) {
        Canvas(Modifier.matchParentSize().semantics {
            contentDescription = "Speed limited to ${individualSpeedLimitLabel(item.speedLimitBytesPerSecond)}"
        }) {
            // Center on the 45-degree point of the 16 dp corner arc; half outside the card.
            val corner = (16f * (1f - kotlin.math.sqrt(.5f))).dp.toPx()
            drawCircle(Color(0xFFFF9F43), radius = 6.dp.toPx(), center = Offset(corner, corner))
        }
    }
    }

}

@Composable
private fun HomeSheet(icon: ImageVector, eyebrow: String, title: String, description: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val visible = LocalHomeSheetVisible.current
    val motion = rememberSdmSheetMotion(visible)
    var panelHeight by remember { mutableIntStateOf(0) }
    val extraTravel = with(LocalDensity.current) { 24.dp.toPx() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        DisableDialogWindowDim()
        Box(Modifier.fillMaxSize().statusBarsPadding().background(sdmSheetScrim(motion.scrim)).clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss)) {
            Box(Modifier.fillMaxSize().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 28.dp, bottom = designOverlayBottomInset()), contentAlignment = Alignment.BottomCenter) {
                Surface(Modifier.widthIn(max = 560.dp).fillMaxWidth().onSizeChanged { panelHeight = it.height }.sdmSheetPanel(motion, panelHeight, extraTravel).clickable(remember { MutableInteractionSource() }, null) {}, color = sdmColor(0xFF17181A, 0xFFFFFFFF), contentColor = SdmText, shape = RoundedCornerShape(22.dp), border = BorderStroke(1.dp, SdmGold.copy(alpha = .35f)), shadowElevation = 18.dp) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(17.dp)) {
                        Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 16.dp).size(width = 42.dp, height = 4.dp).background(sdmColor(0xFF514F48, 0xFFB8B2A7), CircleShape))
                        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.size(44.dp).background(sdmColor(0xFF211F16, 0xFFF2EAD2), RoundedCornerShape(13.dp)).border(1.dp, SdmGold.copy(alpha = .32f), RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) { Icon(icon, null, tint = SdmGoldHigh, modifier = Modifier.size(21.dp)) }
                            Column(Modifier.weight(1f)) { Text(eyebrow, color = SdmGoldHigh, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.43.sp); Text(title, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 2.dp)); Text(description, color = SdmMuted, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 4.dp)) }
                            Box(Modifier.size(44.dp).background(sdmColor(0xFF222326, 0xFFECE8DF), RoundedCornerShape(12.dp)).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) { Icon(SdmIcons.Close, "Close", tint = SdmMuted, modifier = Modifier.size(18.dp)) }
                        }
                        content()
                    }
                }
            }
        }
    }
}

@Composable
private fun KeepActiveSheet(enabled: Boolean, onEnabled: (Boolean) -> Unit, duration: String, onDuration: (String) -> Unit, onDismiss: () -> Unit, onToast: (String) -> Unit) {
    HomeSheet(SdmIcons.KeepActive, "POWER MANAGEMENT", "Keep downloads active", "Keep ongoing transfers reliable while SDM runs in the background.", onDismiss) {
        Column(Modifier.padding(top = 16.dp)) {
            SheetSetting("Keep SDM awake", "Use a lightweight wake lock only while transfers need it", enabled, onEnabled)
            Spacer(Modifier.height(10.dp))
            ChoiceRow("While downloading", "Release when active transfers finish", duration == "downloading") { onDuration("downloading") }
            Spacer(Modifier.height(7.dp)); ChoiceRow("Until queue completes", "Stay active while active or queued items remain", duration == "queue") { onDuration("queue") }
            Row(Modifier.fillMaxWidth().padding(top = 10.dp).background(sdmColor(0xFF111816, 0xFFEAF5EF), RoundedCornerShape(13.dp)).border(1.dp, SdmSuccess.copy(alpha = .22f), RoundedCornerShape(13.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(8.dp).background(SdmSuccess, CircleShape)); Spacer(Modifier.width(10.dp)); Column { Text("Managed automatically", color = sdmColor(0xFFA6DFC2, 0xFF236948), fontSize = 11.sp, fontWeight = FontWeight.Bold); Text(if (duration == "queue") "SDM stays awake only while active or queued items remain." else "Only active downloads keep the service awake.", color = SdmMuted, fontSize = 9.sp, lineHeight = 13.sp, modifier = Modifier.padding(top = 2.dp)) } }
            SheetActions(onDismiss) { onDismiss(); onToast(if (!enabled) "Keep active disabled" else "Keep active saved · ${if (duration == "queue") "Until queue completes" else "While downloading"}") }
        }
    }
}

@Composable
internal fun SpeedLimitSheet(unlimited: Boolean, onUnlimited: (Boolean) -> Unit, speed: Float, onSpeed: (Float) -> Unit, wifi: Boolean, onWifi: (Boolean) -> Unit, onDismiss: () -> Unit, onToast: (String) -> Unit) {
    HomeSheet(SdmIcons.Gauge, "BANDWIDTH CONTROL", "Global speed limit", "Cap total SDM traffic without changing individual downloads.", onDismiss) {
        Column(Modifier.padding(top = 16.dp)) {
            SheetSetting("Unlimited speed", "Use all available bandwidth", unlimited, onUnlimited)
            Text(if (unlimited) "Unlimited" else "${speed.toInt()} MB/s", color = SdmGoldHigh, fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 15.dp)); Text("Combined download limit", color = SdmMuted, fontSize = 10.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
            Column(Modifier.alpha(if (unlimited) .38f else 1f)) {
            SpeedRange(speed, !unlimited, onSpeed)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("1 MB/s", color = SdmMuted, fontSize = 9.sp); Text("30 MB/s", color = SdmMuted, fontSize = 9.sp) }
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(2, 5, 10, 20).forEach { preset -> PresetChip("$preset MB/s", speed.toInt() == preset && !unlimited, Modifier.weight(1f)) { if (!unlimited) onSpeed(preset.toFloat()) } } }
            }
            Spacer(Modifier.height(12.dp)); SheetSetting("Apply to Wi-Fi only", "Leave mobile-data traffic unrestricted", wifi, onWifi)
            SheetActions(onDismiss, primaryLabel = "Apply") { onDismiss(); onToast(if (unlimited) "Speed limit removed" else "Speed limited to ${speed.toInt()} MB/s") }
        }
    }
}

@Composable
private fun SpeedRange(value: Float, enabled: Boolean, onValueChange: (Float) -> Unit) {
    val gold = SdmGold
    val track = sdmColor(0xFFEFEFEF, 0xFFEFEFEF)
    val outline = sdmColor(0xFFB2B2B2, 0xFFB2B2B2)
    fun change(x: Float, width: Float, radius: Float) { if (enabled) onValueChange((1f + ((x - radius) / (width - radius * 2f)).coerceIn(0f, 1f) * 29f).roundToInt().toFloat()) }
    Canvas(Modifier.fillMaxWidth().padding(horizontal = 2.dp).height(34.dp)
        .semantics { contentDescription = "Global speed limit in megabytes per second"; progressBarRangeInfo = ProgressBarRangeInfo(value, 1f..30f, 28); setProgress { if (enabled) { onValueChange(it.roundToInt().coerceIn(1, 30).toFloat()); true } else false } }
        .pointerInput(enabled) { detectTapGestures { change(it.x, size.width.toFloat(), 8.dp.toPx()) } }
        .pointerInput(enabled) { detectDragGestures(onDragStart = { change(it.x, size.width.toFloat(), 8.dp.toPx()) }) { event, _ -> event.consume(); change(event.position.x, size.width.toFloat(), 8.dp.toPx()) } }) {
        val radius = 8.dp.toPx(); val thumbX = radius + (size.width - 2f * radius) * (value - 1f) / 29f
        drawLine(outline, Offset(radius, center.y), Offset(size.width - radius, center.y), 8.dp.toPx(), StrokeCap.Round)
        drawLine(track, Offset(radius, center.y), Offset(size.width - radius, center.y), 6.dp.toPx(), StrokeCap.Round)
        drawLine(gold, Offset(radius, center.y), Offset(thumbX, center.y), 8.dp.toPx(), StrokeCap.Round)
        drawCircle(gold, radius, Offset(thumbX, center.y))
    }
}

@Composable
private fun PreferencesSheet(onDismiss: () -> Unit, onToast: (String) -> Unit, onOpenSettings: () -> Unit) {
    val repository = SettingsRepository.get(LocalContext.current)
    val settings by repository.settings.collectAsState()
    var wifi by remember(settings.wifiOnly) { mutableStateOf(settings.wifiOnly) }
    var resume by remember(settings.autoResume) { mutableStateOf(settings.autoResume) }
    var notifications by remember(settings.downloadComplete) { mutableStateOf(settings.downloadComplete) }
    var connections by remember(settings.connections) { mutableIntStateOf(settings.connections) }
    var connectionsOpen by remember { mutableStateOf(false) }
    fun save() { repository.update { it.copy(wifiOnly = wifi, autoResume = resume, downloadComplete = notifications, connections = connections) } }
    val saveLocation = rememberSaveLocationActions(onToast)
    HomeSheet(SdmIcons.DownloadPreferences, "QUICK SETUP", "Preferences", "Adjust the download controls you use most.", onDismiss) {
        Column(Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SheetSetting("Wi-Fi only", "Pause downloads on mobile data", wifi) { wifi = it }; Spacer(Modifier.height(0.dp)); SheetSetting("Auto-resume", "Continue interrupted downloads", resume) { resume = it }; Spacer(Modifier.height(0.dp)); SheetSetting("Download notifications", "Alert when a transfer finishes", notifications) { notifications = it }; Spacer(Modifier.height(0.dp))
            Row(Modifier.fillMaxWidth().heightIn(min = 62.dp).background(sdmColor(0xFF111214, 0xFFFBFAF6), RoundedCornerShape(14.dp)).border(1.dp, SdmLine, RoundedCornerShape(14.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text("Connections", fontSize = 12.sp, fontWeight = FontWeight.Bold); Text("Parallel threads per download", color = SdmMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 3.dp)) }
                Box {
                    Surface(onClick = { connectionsOpen = true }, color = sdmColor(0xFF1B1C1F, 0xFFF6F3EC), contentColor = SdmGoldHigh, shape = RoundedCornerShape(10.dp), border = BorderStroke(1.dp, SdmLine), modifier = Modifier.size(70.dp, 38.dp)) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) { Text(connections.toString(), fontSize = 16.sp, fontWeight = FontWeight.Bold); Spacer(Modifier.width(8.dp)); Icon(SdmIcons.Chevron, null, modifier = Modifier.size(14.dp).rotate(90f)) } }
                    DropdownMenu(expanded = connectionsOpen, onDismissRequest = { connectionsOpen = false }, containerColor = sdmColor(0xFF1B1C1F, 0xFFFFFFFF), shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, SdmLine)) {
                        listOf(8, 16, 24, 32).forEach { value -> DropdownMenuItem(text = { Text(value.toString(), color = if (value == connections) SdmGoldHigh else SdmText, fontWeight = FontWeight.Bold) }, onClick = { connections = value; connectionsOpen = false }) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).background(sdmColor(0xFF111214, 0xFFFBFAF6), RoundedCornerShape(14.dp)).border(1.dp, SdmLine, RoundedCornerShape(14.dp)).clickable { saveLocation.openPicker() }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) { Icon(SdmIcons.FolderPlain, null, tint = SdmGoldHigh, modifier = Modifier.size(19.dp)); Spacer(Modifier.width(11.dp)); Column(Modifier.weight(1f)) { Text("Save location", fontSize = 12.sp, fontWeight = FontWeight.Bold); Text(saveLocation.label, color = SdmMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 3.dp)) }; Icon(SdmIcons.Chevron, null, tint = SdmMuted, modifier = Modifier.size(16.dp)) }
            Surface(onClick = { save(); onDismiss(); onOpenSettings() }, color = sdmColor(0xFF1E1C13, 0xFFF5EDD4), contentColor = SdmGoldHigh, shape = RoundedCornerShape(13.dp), border = BorderStroke(1.dp, SdmGold.copy(alpha = .46f)), modifier = Modifier.fillMaxWidth().height(48.dp)) { Box(contentAlignment = Alignment.Center) { Text("Open all settings", fontWeight = FontWeight.ExtraBold) } }
            Surface(onClick = { save(); onDismiss(); onToast("Preferences saved") }, color = sdmColor(0xFF191A1C, 0xFFECE8DF), contentColor = SdmText, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, SdmLine), modifier = Modifier.fillMaxWidth().height(50.dp)) { Box(contentAlignment = Alignment.Center) { Text("Done", fontSize = 13.sp, fontWeight = FontWeight.ExtraBold) } }
            Text("Changes here stay synchronized with the full Settings screen.", color = SdmMuted, fontSize = 9.sp, lineHeight = 13.sp, modifier = Modifier.padding(start = 2.dp, top = 1.dp, end = 2.dp))
        }
    }
}

@Composable
private fun SheetSetting(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 62.dp).background(sdmColor(0xFF111214, 0xFFFBFAF6), RoundedCornerShape(14.dp)).border(1.dp, SdmLine, RoundedCornerShape(14.dp)).padding(horizontal = 13.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Column(Modifier.weight(1f)) { Text(title, fontSize = 12.sp, fontWeight = FontWeight.Bold); Text(subtitle, color = SdmMuted, fontSize = 10.sp, lineHeight = 13.5.sp, modifier = Modifier.padding(top = 3.dp)) }; SdmSwitch(title, checked, onChange) }
}

@Composable
internal fun SdmSwitch(title: String, checked: Boolean, onChange: (Boolean) -> Unit) { Box(Modifier.size(width = 48.dp, height = 28.dp).semantics { contentDescription = title; stateDescription = if (checked) "On" else "Off" }.background(if (checked) sdmColor(0xFF332E15, 0xFFE8DCAE) else sdmColor(0xFF242528, 0xFFDED8CB), CircleShape).border(1.dp, if (checked) SdmGold.copy(alpha = .7f) else sdmColor(0xFF474641, 0xFFD8D2C4), CircleShape).clickable(role = Role.Switch) { onChange(!checked) }.padding(4.dp)) { Box(Modifier.align(if (checked) Alignment.CenterEnd else Alignment.CenterStart).size(20.dp).background(if (checked) SdmGoldHigh else SdmMuted, CircleShape)) } }

@Composable
private fun ChoiceRow(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) { Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).background(if (selected) sdmColor(0xFF211F16, 0xFFF5EDD4) else sdmColor(0xFF111214, 0xFFFBFAF6), RoundedCornerShape(13.dp)).border(1.dp, if (selected) SdmGold.copy(alpha = .55f) else SdmLine, RoundedCornerShape(13.dp)).clickable(onClick = onClick).padding(11.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(18.dp).border(2.dp, if (selected) SdmGold else SdmMuted, CircleShape), contentAlignment = Alignment.Center) { if (selected) Box(Modifier.size(8.dp).background(SdmGoldHigh, CircleShape)) }; Spacer(Modifier.width(10.dp)); Column { Text(title, fontSize = 12.sp, fontWeight = FontWeight.Bold); Text(subtitle, color = SdmMuted, fontSize = 9.sp, modifier = Modifier.padding(top = 2.dp)) } } }

@Composable
private fun PresetChip(label: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) { Surface(onClick = onClick, color = if (active) sdmColor(0xFF262317, 0xFFF5EDD4) else sdmColor(0xFF111214, 0xFFFBFAF6), contentColor = if (active) SdmGoldHigh else SdmMuted, shape = RoundedCornerShape(10.dp), border = BorderStroke(1.dp, if (active) SdmGold.copy(alpha = .55f) else SdmLine), modifier = modifier.height(38.dp)) { Box(contentAlignment = Alignment.Center) { Text(label, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold) } } }

@Composable
private fun SheetActions(onCancel: () -> Unit, primaryLabel: String = "Save", onApply: () -> Unit) { Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) { SheetActionButton("Cancel", false, Modifier.weight(1f), onCancel); SheetActionButton(primaryLabel, true, Modifier.weight(1.15f), onApply) } }

@Composable
private fun SheetActionButton(label: String, primary: Boolean, modifier: Modifier, onClick: () -> Unit) { Surface(onClick = onClick, color = if (primary) SdmGold else sdmColor(0xFF191A1C, 0xFFECE8DF), contentColor = if (primary) Color(0xFF080808) else SdmText, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, if (primary) SdmGold else SdmLine), modifier = modifier.height(50.dp)) { Box(contentAlignment = Alignment.Center) { Text(label, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold) } } }

@Composable
private fun DownloadDetailsScreen(
    download: Download,
    onBrowserSignIn: () -> Unit,
    nowEpochMillis: Long,
    priorityActive: Boolean,
    actionScope: CoroutineScope,
    onBack: () -> Unit,
    onToast: (String) -> Unit,
    onRename: suspend (String) -> DownloadRenameResult,
    onSchedule: suspend (com.espitman.sdm.domain.DownloadSchedule?) -> Boolean,
    onMoveToTop: () -> Unit,
    onPause: () -> Unit,
    onCancel: () -> Unit,
    onPriority: () -> Unit,
    onRevealFileInFiles: (String) -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var headersOpen by remember(download.id) { mutableStateOf(false) }
    var segmentsOpen by remember(download.id) { mutableStateOf(false) }
    var cancelOpen by remember { mutableStateOf(false) }
    var renameOpen by remember { mutableStateOf(false) }
    var torrentOpen by remember { mutableStateOf(false) }
    if (torrentOpen) TorrentDetailsSheet(download) { torrentOpen = false }
    var refreshOpen by remember { mutableStateOf(false) }
    if (refreshOpen) RefreshDownloadLinksSheet(listOf(download), { refreshOpen = false }, onToast)
    var scheduleOpen by remember { mutableStateOf(false) }
    var speedLimitOpen by remember(download.id) { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }
    val speedTracker = remember(download.id) { DownloadDetailsSpeedTracker() }
    val retryPreferences by SettingsRepository.get(LocalContext.current).settings.collectAsState()
    val retryAt = retryPreferences.automaticRetry().dueAt(download)
    val copyProgress by com.espitman.sdm.storage.CopyProgress.percentages.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val hero = mapDownloadToDetailsPresentation(download, nowEpochMillis).let {
        val label = publicationLabel(download, copyProgress[download.id])
        if (label != null) return@let it.copy(stateLabel = label.uppercase(), stateTone = DownloadDetailsStateTone.Muted)
        if(retryAt == null) it else it.copy(stateLabel = automaticRetryLabel(retryAt, nowEpochMillis).uppercase(), stateTone = DownloadDetailsStateTone.Muted)
    }
    val httpConnections by com.espitman.sdm.download.HttpConnectionTelemetry.active.collectAsState()
    val activeHttpConnections = httpConnections[download.id] ?: 0
    val copySamples by com.espitman.sdm.storage.CopyProgress.measurements.collectAsState()
    val copyStats = copyProgress[download.id]?.let { copyDetails(copySamples[download.id], it) }
    val telemetry = remember(download, nowEpochMillis, activeHttpConnections) {
        mapDownloadDetailsTelemetry(download, speedTracker.observe(download, nowEpochMillis), activeHttpConnections)
    }
    val nativeTorrentTelemetry by com.espitman.sdm.torrent.TorrentRuntime.telemetry.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val folderPicker = rememberFileManagerPickerController()
    BackHandler(onBack = onBack)
    val density = LocalDensity.current
    val menuOffsetY = with(density) { designHeaderTopSpace().roundToPx() + 58.dp.roundToPx() }
    Column(Modifier.fillMaxSize().background(SdmBackground)) {
        Box(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(top = designHeaderTopSpace()).height(63.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Box(Modifier.size(36.dp).clickable(remember { MutableInteractionSource() }, null, onClick = onBack), contentAlignment = Alignment.CenterStart) { Icon(SdmIcons.Back, "Back to downloads", tint = SdmText, modifier = Modifier.size(21.dp).offset(x = (-7).dp)) }; Text("Download details", fontSize = 18.sp, letterSpacing = (-.36).sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)); IconButton(onClick = { menuOpen = !menuOpen }, modifier = Modifier.size(42.dp)) { Icon(SdmIcons.More, "More download options", tint = SdmText, modifier = Modifier.size(21.dp)) } }
            if (menuOpen) Popup(alignment = Alignment.TopEnd, offset = IntOffset(with(density) { (-14).dp.roundToPx() }, menuOffsetY), onDismissRequest = { menuOpen = false }, properties = PopupProperties(focusable = true)) {
                Surface(color = sdmColor(0xFF1B1C1F, 0xFFFFFFFF), shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, SdmLine), shadowElevation = 18.dp, modifier = Modifier.width(232.dp)) {
                    Column(Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        ((if (download.isTorrent) listOf("Torrent info", "Move to top") else listOf("Rename", "Verify checksum", "Move to top")) +
                            (if (com.espitman.sdm.domain.DownloadFailure.classify(download.error) == com.espitman.sdm.domain.DownloadFailure.BROWSER_SESSION_EXPIRED) listOf("Sign in again") else if (!download.isTorrent && download.publication == null && download.state != DownloadState.COMPLETED) listOf("Refresh link") else emptyList()) +
                            if (download.state !in setOf(DownloadState.COMPLETED, DownloadState.CANCELLED)) listOf("Schedule") else emptyList()).forEach { label ->
                            Box(
                                Modifier.fillMaxWidth().height(54.dp).clickable {
                                    menuOpen = false
                                    when (label) {
                                        "Torrent info" -> torrentOpen = true
                                        "Sign in again" -> onBrowserSignIn()
                                        "Refresh link" -> if (com.espitman.sdm.domain.DownloadFailure.classify(download.error) == com.espitman.sdm.domain.DownloadFailure.BROWSER_SESSION_EXPIRED) onBrowserSignIn() else { refreshOpen = true }
                                        "Rename" -> renameOpen = true
                                        "Verify checksum" -> {
                                            if (verifying) return@clickable
                                            verifying = true
                                            val selected = download
                                            actionScope.launch {
                                                try {
                                                    val result = DownloadChecksumVerifier.verify(
                                                        selected,
                                                        openContentUri = { uriString ->
                                                            context.contentResolver.openInputStream(
                                                                android.net.Uri.parse(uriString),
                                                            ) ?: throw java.io.FileNotFoundException(uriString)
                                                        },
                                                    )
                                                    onToast(checksumVerificationMessage(result))
                                                } finally {
                                                    verifying = false
                                                }
                                            }
                                        }
                                        "Move to top" -> onMoveToTop()
                                        "Schedule" -> scheduleOpen = true
                                    }
                                }.padding(horizontal = 10.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) { Text(label, fontSize = 16.sp) }
                        }
                    }
                }
            }
        }
        HorizontalDivider(color = SdmGold.copy(alpha = .14f))
        Box(Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize().padding(bottom = 67.dp)) {
                item { DetailsHero(hero) }
                val after = com.espitman.sdm.data.AfterDownload.get(context)
                if(download.state==DownloadState.COMPLETED) item {
                    val revision by after.revision.collectAsState()
                    key(revision) {
                        val unavailable by com.espitman.sdm.storage.LibraryAvailability.messages.collectAsState()
                        val problem = unavailable[download.id]
                        (problem ?: after.summary(download))?.let { ArchiveNote(it) }
                        if(problem==null && after.suggest(download)) ArchiveButton("Open file",true,Modifier.fillMaxWidth().padding(horizontal=16.dp)) {
                            actionScope.launch {
                                val identity=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    com.espitman.sdm.data.CompletedFiles(context).identity(download,"main")
                                }
                                if(identity==null) onToast("File unavailable")
                                else com.espitman.sdm.storage.CompletedFileShareAccess(context)
                                    .perform(com.espitman.sdm.storage.CompletedFileAction.Open,identity).message?.let(onToast)
                            }
                        }
                    }
                }
                if (download.isTorrent) item {
                    Surface(onClick = { torrentOpen = true }, color = SdmSurface, shape = RoundedCornerShape(13.dp), border = BorderStroke(1.dp, SdmLine), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                        Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Torrent info & files", fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Icon(SdmIcons.Chevron, null, tint = SdmGoldHigh, modifier = Modifier.size(15.dp))
                        }
                    }
                }
                item {
                    Surface(
                        onClick = { scheduleOpen = true },
                        enabled = download.state !in setOf(DownloadState.COMPLETED, DownloadState.CANCELLED),
                        color = SdmSurface,
                        contentColor = SdmText,
                        shape = RoundedCornerShape(13.dp),
                        border = BorderStroke(1.dp, SdmLine),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    ) {
                        Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Schedule", fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text(
                                scheduleSummary(download.schedule, nowEpochMillis), fontSize = 11.sp,
                                color = SdmGoldHigh, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 176.dp),
                            )
                        }
                    }
                }
                item {
                    Surface(onClick = { speedLimitOpen = true }, color = SdmSurface,
                        shape = RoundedCornerShape(13.dp), border = BorderStroke(1.dp, SdmLine),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                        Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Speed limit", fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text(individualSpeedLimitLabel(download.speedLimitBytesPerSecond), color = SdmGoldHigh, fontSize = 11.sp)
                            Icon(SdmIcons.Chevron, null, tint = SdmMuted, modifier = Modifier.padding(start = 8.dp).size(15.dp))
                        }
                    }
                }
                item { MetricsGrid(copyStats?.let { telemetry.metrics.copy(
                    speedValue = it.speed, speedUnit = it.unit, remaining = it.remaining
                ) } ?: telemetry.metrics, if (download.isTorrent) (nativeTorrentTelemetry[download.id]?.peers ?: 0).toString() to "Peers" else null) }
                item { SpeedChart(telemetry) }
                item { DetailsActions(if(retryAt != null) TransferCardAction.Pause else detailsPrimaryAction(download.state), priorityActive, onPause = onPause, onCancel = { cancelOpen = true }, onPriority = onPriority, onCopy = { clipboard.setText(AnnotatedString(hero.sourceUrl)); onToast("Source URL copied") }) }
                item { DiagnosticsRow(download.id, onToast) }
                if (!download.isTorrent) item { TechnicalInfo(telemetry.technical) }
                if (!download.isTorrent) item {
                    DisclosureInfo(
                        headersOpen = headersOpen && telemetry.requestHeaders.available,
                        segmentsOpen = segmentsOpen && telemetry.segments.available,
                        headers = telemetry.requestHeaders,
                        segments = telemetry.segments,
                        onHeaders = { if (telemetry.requestHeaders.available) headersOpen = !headersOpen },
                        onSegments = { if (telemetry.segments.available) segmentsOpen = !segmentsOpen },
                    )
                }
            }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(sdmColor(0xFF0D0E0F, 0xFFFAF8F2))) { HorizontalDivider(color = SdmLine); Surface(onClick = {
                performDetailsOpenFolder(
                    download = download,
                    discover = { treeUri -> SaveLocationFileManagers.discover(context, treeUri) },
                    onToast = onToast,
                    onRevealFileInFiles = onRevealFileInFiles,
                    showPicker = folderPicker::show,
                )
            }, color = sdmColor(0xFF161612, 0xFFF5EDD4), contentColor = SdmGoldHigh, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, SdmGold.copy(alpha = .44f)), modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().height(50.dp)) { Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) { Icon(SdmIcons.FolderPlain, null, modifier = Modifier.size(21.dp)); Spacer(Modifier.width(8.dp)); Text("Open folder", fontSize = 13.sp, fontWeight = FontWeight.ExtraBold) } } }
        }
    }
    if (cancelOpen) CancelDownloadDialog({ cancelOpen = false }) {
        confirmCancelDownload(
            dispatchCancel = onCancel,
            closeDialog = { cancelOpen = false },
            returnToList = onBack,
        )
    }
    if (renameOpen) SdmRenameDialog(
        fileName = download.fileName,
        submitting = renaming,
        onDismiss = { if (!renaming) renameOpen = false },
        onConfirm = { submittedName ->
            if (renaming) return@SdmRenameDialog
            renaming = true
            actionScope.launch {
                try {
                    val result = onRename(submittedName)
                    onToast(downloadRenameActionMessage(result))
                    if (shouldCloseRenameDialog(result)) renameOpen = false
                } finally {
                    renaming = false
                }
            }
        },
    )
    if (scheduleOpen) DownloadScheduleSheet(download.schedule, true, { scheduleOpen = false }) { next ->
        actionScope.launch {
            if (onSchedule(next)) {
                onToast(if (next == null) "Schedule removed" else "Schedule saved")
                scheduleOpen = false
            } else {
                onToast("Could not update schedule")
            }
        }
    }
    if (speedLimitOpen) IndividualSpeedLimitSheet(download,
        "${telemetry.metrics.speedValue} ${telemetry.metrics.speedUnit}",
        { speedLimitOpen = false }, onToast)
    FileManagerPickerHost(folderPicker, onToast)
}

@Composable
internal fun DetailsHero(hero: DownloadDetailsPresentation) {
    val ringTrack = sdmColor(0xFF252622, 0xFFDED8CB)
    val ringProgress = SdmGold
    val stateColor = when (hero.stateTone) {
        DownloadDetailsStateTone.Success -> SdmSuccess
        DownloadDetailsStateTone.Danger -> SdmDanger
        DownloadDetailsStateTone.Muted -> SdmMuted
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 20.dp, bottom = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(178.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val stroke = 8.dp.toPx()
                val radius = size.minDimension * (70f / 180f)
                val topLeft = Offset(center.x - radius, center.y - radius)
                val diameter = radius * 2f
                drawCircle(ringTrack, radius = radius, style = Stroke(stroke))
                drawArc(ringProgress, -90f, hero.ringSweepDegrees, false, style = Stroke(stroke, cap = StrokeCap.Round), size = Size(diameter, diameter), topLeft = topLeft)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(hero.percentLabel, fontSize = 42.sp, fontWeight = FontWeight.Bold, letterSpacing = (-2.1).sp)
                Text(hero.stateLabel, color = stateColor, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.3.sp)
            }
        }
        Text(hero.fileName, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 18.dp).widthIn(max = 310.dp))
        Text(hero.destinationDisplay, color = SdmMuted, fontSize = 11.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
private fun MetricsGrid(metrics: DownloadDetailsMetricValues, lastMetric: Pair<String, String>? = null) {
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val valueStyle = LocalTextStyle.current.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 4.dp, bottom = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        listOf(
            metrics.speedValue to metrics.speedUnit,
            metrics.sizeValue to metrics.sizeUnit,
            metrics.remaining to "Remaining",
            lastMetric ?: (metrics.connections to "Connections"),
        ).forEach { (value, label) ->
            Column(
                Modifier.weight(1f).heightIn(min = 62.dp)
                    .background(SdmSurface, RoundedCornerShape(12.dp))
                    .border(1.dp, SdmLine, RoundedCornerShape(12.dp))
                    .padding(horizontal = 6.dp, vertical = 11.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val measuredWidth = textMeasurer.measure(value, valueStyle, softWrap = false).size.width
                    val availableWidth = with(density) { maxWidth.toPx() }
                    // Keep the reference size whenever it fits; real byte ratios can
                    // be longer than its sample and must remain completely readable.
                    val fit = if (measuredWidth > 0) (availableWidth / measuredWidth).coerceAtMost(1f) else 1f
                    Text(value, style = valueStyle.copy(fontSize = (14f * fit).sp), maxLines = 1, softWrap = false)
                }
                Text(label.uppercase(), color = SdmMuted, fontSize = 9.sp, letterSpacing = .54.sp,
                    maxLines = 1, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable private fun SpeedChart(telemetry: DownloadDetailsTelemetryPresentation) {
    val gridColor = SdmLine
    val chartColor = SdmGold
    val points = normalizeDownloadDetailsSpeedChartPoints(telemetry.speedSamples)
    val caption = downloadDetailsSpeedChartCaption(
        samples = telemetry.speedSamples,
        speedValue = telemetry.metrics.speedValue,
        speedUnit = telemetry.metrics.speedUnit,
    )
    Surface(color = SdmSurface, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, gridColor), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 20.dp)) {
        Column(Modifier.padding(15.dp)) {
            Row { Text("Speed history", fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)); Text(caption, color = SdmMuted, fontSize = 10.sp) }
            Canvas(Modifier.fillMaxWidth().padding(top = 10.dp).height(72.dp)) {
                listOf(12f, 36f, 60f).forEach { v -> val y = size.height * v / 72f; drawLine(gridColor, Offset(0f, y), Offset(size.width, y), 1.dp.toPx()) }
                if (points.isEmpty()) return@Canvas
                val mapped = points.map { Offset(it.x * size.width, it.y * size.height) }
                val path = Path()
                if (mapped.size == 1) {
                    path.moveTo(0f, mapped[0].y)
                    path.lineTo(size.width, mapped[0].y)
                } else {
                    mapped.forEachIndexed { i, point -> if (i == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y) }
                }
                val areaPath = Path().apply {
                    addPath(path)
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                    close()
                }
                drawPath(areaPath, chartColor.copy(alpha = .08f))
                drawPath(path, chartColor, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round))
            }
        }
    }
}

@Composable
private fun DetailsActions(
    primaryAction: TransferCardAction,
    priorityActive: Boolean,
    onPause: () -> Unit,
    onCancel: () -> Unit,
    onPriority: () -> Unit,
    onCopy: () -> Unit,
) {
    val primaryIcon = when (primaryAction) {
        TransferCardAction.Retry -> SdmIcons.Refresh
        TransferCardAction.Start, TransferCardAction.Resume -> SdmIcons.Play
        TransferCardAction.Pause -> SdmIcons.Pause
        TransferCardAction.None -> null
    }
    val actions = buildList {
        if (primaryIcon != null) {
            add(Triple(primaryIcon, detailsPrimaryActionLabel(primaryAction), onPause))
            add(Triple(SdmIcons.Close, "Cancel", onCancel))
            add(Triple(SdmIcons.Star, "Priority", onPriority))
        }
        add(Triple(SdmIcons.Copy, "Copy URL", onCopy))
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 22.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        actions.forEachIndexed { index, (icon, label, action) ->
            val danger = primaryIcon != null && index == 1
            val emphasized = primaryIcon != null && (index == 0 || (index == 2 && priorityActive))
            Column(
                Modifier.weight(1f).heightIn(min = 68.dp)
                    .background(SdmSurface, RoundedCornerShape(13.dp))
                    .border(1.dp, if (emphasized) SdmGold.copy(alpha = .38f) else SdmLine, RoundedCornerShape(13.dp))
                    .clickable(onClick = action),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val tint = if (danger) sdmColor(0xFFF39A92, 0xFFC2473E) else if (emphasized) SdmGoldHigh else SdmText
                Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
                Text(label, color = tint, fontSize = 10.sp, modifier = Modifier.padding(top = 7.dp))
            }
        }
    }
}

@Composable private fun TechnicalInfo(technical: DownloadDetailsTechnicalValues) {
    val rows = buildList {
        add("Source host" to technical.sourceHost)
        add("Save path" to technical.savePath)
        add("Security" to technical.security)
        add("Resume support" to technical.resumeSupport)
        add("Connection threads" to technical.connectionThreads)
        technical.lastError?.let { add("Last error" to it) }
    }
    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
        Text("TECHNICAL INFORMATION", color = SdmMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.43.sp, modifier = Modifier.padding(bottom = 12.dp))
        Surface(color = SdmSurface, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, SdmLine)) {
            Column {
                rows.forEachIndexed { i, (a, b) ->
                    if (i > 0) HorizontalDivider(color = SdmLine)
                    Row(Modifier.fillMaxWidth().heightIn(min = if (i == 0) 55.dp else 53.dp).padding(horizontal = 15.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(a, color = SdmMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Text(
                            b,
                            color = when {
                                a == "Resume support" && b == "Available" -> SdmSuccess
                                a == "Last error" -> SdmDanger
                                else -> SdmText
                            },
                            fontSize = 12.sp,
                            textAlign = TextAlign.Right,
                            modifier = Modifier.widthIn(max = 220.dp),
                            maxLines = if (a == "Last error") 1 else Int.MAX_VALUE,
                            overflow = if (a == "Last error") TextOverflow.Ellipsis else TextOverflow.Clip,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DisclosureInfo(
    headersOpen: Boolean,
    segmentsOpen: Boolean,
    headers: DownloadDetailsRequestHeaders,
    segments: DownloadDetailsSegmentBreakdown,
    onHeaders: () -> Unit,
    onSegments: () -> Unit,
) {
    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp).background(SdmSurface, RoundedCornerShape(16.dp)).border(1.dp, SdmLine, RoundedCornerShape(16.dp)).padding(1.dp)) {
        DisclosureRow("Request headers", headers.summary, headersOpen, onHeaders)
        if (headersOpen && headers.entries.isNotEmpty()) Text(
            headers.entries.joinToString("\n") { "${it.first}: ${it.second}" },
            color = SdmMuted,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            lineHeight = 15.5.sp,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 12.dp).background(sdmColor(0xFF0B0C0D, 0xFFECE8DF), RoundedCornerShape(10.dp)).padding(10.dp),
        )
        DisclosureRow("Segment breakdown", segments.summary, segmentsOpen, onSegments)
        if (segmentsOpen && segments.segments.isNotEmpty()) Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 12.dp)) {
            segments.segments.forEach { segment ->
                Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(segment.label, color = SdmMuted, fontSize = 10.sp, modifier = Modifier.width(44.dp))
                    Box(Modifier.weight(1f).height(3.dp).background(sdmColor(0xFF30302C, 0xFFDED8CB), CircleShape)) { Box(Modifier.fillMaxWidth(segment.fraction.coerceIn(0f, 1f)).height(3.dp).background(SdmGold, CircleShape)) }
                    Text(segment.percentLabel, color = SdmMuted, fontSize = 10.sp, modifier = Modifier.width(40.dp))
                }
            }
        }
    }
}
@Composable private fun DisclosureRow(title:String,value:String,open:Boolean,onClick:()->Unit){Row(Modifier.fillMaxWidth().heightIn(min=54.dp).clickable(onClick=onClick).padding(horizontal=14.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically){Text(title,fontSize=12.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f));Text(value,fontSize=12.sp);Icon(SdmIcons.Chevron,null,tint=SdmMuted,modifier=Modifier.padding(start=8.dp).size(16.dp).rotate(if(open)90f else 0f))}}

@Composable private fun CancelDownloadDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val sheetHost = rememberSdmSheetHost()
    val motion = rememberSdmSheetMotion(sheetHost.visible)
    var panelHeight by remember { mutableIntStateOf(0) }
    val extraTravel = with(LocalDensity.current) { 24.dp.toPx() }
    val dismiss = { sheetHost.dismissThen(onDismiss) }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        DisableDialogWindowDim()
        Box(Modifier.fillMaxSize().background(sdmSheetScrim(motion.scrim)).clickable(remember { MutableInteractionSource() }, null, onClick = dismiss)) {
            Box(Modifier.fillMaxSize().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = designOverlayBottomInset()), contentAlignment = Alignment.BottomCenter) {
                Surface(Modifier.fillMaxWidth().onSizeChanged { panelHeight = it.height }.sdmSheetPanel(motion, panelHeight, extraTravel).clickable(remember { MutableInteractionSource() }, null) {}, color = sdmColor(0xFF17181A, 0xFFFFFFFF), shape = RoundedCornerShape(20.dp), border = BorderStroke(1.dp, SdmLine)) {
                    Column(Modifier.padding(21.dp)) {
                        Text("Cancel download?", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text("The partial file will be kept so you can resume later.", color = SdmMuted, fontSize = 13.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 8.dp, bottom = 20.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SheetActionButton("Keep downloading", false, Modifier.weight(1f), dismiss)
                            Surface(onClick = onConfirm, color = sdmColor(0xFF191A1C, 0xFFECE8DF), contentColor = SdmDanger, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, SdmLine), modifier = Modifier.weight(1f).height(50.dp)) {
                                Box(contentAlignment = Alignment.Center) { Text("Cancel download", fontSize = 13.sp, fontWeight = FontWeight.ExtraBold) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticsRow(id: String, onToast: (String) -> Unit) {
    val context = LocalContext.current
    var open by rememberSaveable(id) { mutableStateOf(false) }
    Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        SettingsCard {
            ValueRow(SdmIcons.Speed, "Download diagnostics", "Timing and automatic retries", chevron = true) { open = true }
        }
    }
    if (!open) return
    val host = rememberSdmSheetHost()
    var report by remember(id) { mutableStateOf<String?>(null) }
    LaunchedEffect(id) {
        try {
            report = AppRepositories.downloads(context).diagnostics(id) ?: "Download no longer exists"
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            report = "Unable to load diagnostics"
        }
    }
    EdgeSheet(host.visible, { host.dismissThen { open = false } }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Download diagnostics", fontWeight = FontWeight.Bold, fontSize = 20.sp)
            val snapshot = report
            if (snapshot == null) Text("Loading…", color = SdmMuted)
            else {
                SettingsCard {
                    snapshot.lines().forEachIndexed { index, line ->
                        if (index > 0) SettingDivider()
                        Row(Modifier.fillMaxWidth().padding(16.dp)) {
                            Text(line.substringBefore(": "), modifier = Modifier.weight(1f), fontSize = 14.sp)
                            Text(line.substringAfter(": ", ""), color = SdmGoldHigh, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }
                    }
                }
                if (snapshot.contains(": ")) SheetActionButton("Share report", true, Modifier.fillMaxWidth()) {
                    val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(android.content.Intent.EXTRA_TEXT, snapshot)
                    }
                    try {
                        context.startActivity(android.content.Intent.createChooser(intent, "Share report"))
                    } catch (_: android.content.ActivityNotFoundException) {
                        onToast("No sharing app available")
                    }
                }
            }
        }
    }
}
