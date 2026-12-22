package com.espitman.sdm.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.draw.drawWithContent
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.espitman.sdm.ui.theme.SdmBackground
import com.espitman.sdm.ui.theme.SdmGold
import com.espitman.sdm.ui.theme.SdmGoldHigh
import com.espitman.sdm.ui.theme.SdmLine
import com.espitman.sdm.ui.theme.SdmMuted
import com.espitman.sdm.ui.theme.SdmSuccess
import com.espitman.sdm.ui.theme.SdmSurface
import com.espitman.sdm.ui.theme.SdmSurfaceAlt
import com.espitman.sdm.ui.theme.SdmText
import com.espitman.sdm.ui.theme.sdmColor
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.heightIn
import kotlinx.coroutines.delay

internal enum class Destination(val label: String, val icon: ImageVector) {
    Downloads("Downloads", SdmIcons.Download),
    Browser("Browser", SdmIcons.Browser),
    Add("Add", SdmIcons.Add),
    Files("Files", SdmIcons.Folder),
    Settings("Settings", SdmIcons.Settings),
}

@Composable
fun SdmApp(
    torrentRequest: String? = null,
    onTorrentConsumed: () -> Unit = {},
    openDownloads: Boolean = false,
    openDownloadId: String? = null,
    onConsumed: () -> Unit = {},
) {
    val tutorialContext = androidx.compose.ui.platform.LocalContext.current
    val tutorialStore = remember(tutorialContext) { com.espitman.sdm.ui.tutorial.TutorialStore(tutorialContext) }
    var tutorial by remember { mutableStateOf(tutorialStore.read()) }
    fun updateTutorial(value: com.espitman.sdm.ui.tutorial.TourState) { tutorialStore.save(value); tutorial = value }
    LaunchedEffect(torrentRequest, openDownloads, openDownloadId) {
        if (torrentRequest != null || openDownloads || openDownloadId != null) {
            if (tutorial.phase != com.espitman.sdm.ui.tutorial.TourPhase.Hidden) {
                tutorialStore.save(tutorial)
                tutorial = tutorial.close()
            }
        }
    }
    WebAccessApproval()
    BackupApprovalSheet()
    WebFolderAccessSheet()
    val downloadsStateHolder = rememberSaveableStateHolder()
    val downloadsUiState = rememberDownloadsUiState()
    val filesUiState = rememberFilesUiState()
    val settingsUiState = rememberSettingsUiState()
    var browserHeader by remember { mutableStateOf<BrowserHeader?>(null) }
    var destination by rememberSaveable { mutableStateOf(Destination.Downloads) }
    var showAddDownload by rememberSaveable { mutableStateOf(false) }
    var torrentLink by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(torrentRequest) {
        if (torrentRequest != null) { torrentLink = torrentRequest; showAddDownload = false; onTorrentConsumed() }
    }
    var browserDownloadRequest by remember { mutableStateOf<BrowserDownloadRequest?>(null) }
    var browserRepairTarget by remember { mutableStateOf<com.espitman.sdm.domain.Download?>(null) }
    var browserSignInUrl by remember { mutableStateOf<String?>(null) }
    var browserRepairRequest by remember { mutableStateOf<BrowserDownloadRequest?>(null) }
    var selectedDownloadId by rememberSaveable { mutableStateOf<String?>(null) }
    var toastMessage by remember { mutableStateOf("") }
    var toastVisible by remember { mutableStateOf(false) }
    var toastSequence by remember { mutableIntStateOf(0) }
    WebFileHandoffSheet { toastMessage = it; toastSequence++ }
    LaunchedEffect(toastSequence) {
        if (toastSequence > 0) {
            toastVisible = true
            delay(2200)
            toastVisible = false
        }
    }
    LaunchedEffect(openDownloads, openDownloadId) {
        if (!openDownloads && openDownloadId == null) return@LaunchedEffect
        destination = Destination.Downloads
        showAddDownload = false
        downloadsUiState.searchOpen = false
        downloadsUiState.menuOpen = false
        downloadsUiState.overlay = null
        filesUiState.searchOpen = false
        closeSettingsSearch(settingsUiState)
        selectedDownloadId = openDownloadId
        onConsumed()
    }
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = SdmBackground,
        contentColor = SdmText,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
            val layout = WindowLayout(maxWidth, maxHeight)
            val rail = layout.compactLandscape && selectedDownloadId == null &&
                (destination != Destination.Browser || browserHeader?.navigation?.expanded != false)
            val pageWidth = when {
                destination == Destination.Browser -> androidx.compose.ui.unit.Dp.Infinity
                layout.twoPanes && selectedDownloadId != null -> 1200.dp
                else -> 760.dp
            }
            CompositionLocalProvider(LocalWindowLayout provides layout) {
                Column(Modifier.align(Alignment.TopCenter).padding(start = if (rail) 68.dp else 0.dp)
                    .widthIn(max = pageWidth).fillMaxSize()) {
                    if (selectedDownloadId == null) {
                        Crossfade(
                            targetState = destination,
                            modifier = Modifier.fillMaxWidth(),
                            animationSpec = tween(120),
                            label = "mainHeaderTransition",
                        ) { targetDestination ->
                            when (targetDestination) {
                                Destination.Downloads, Destination.Add -> DownloadsTopBar(downloadsUiState)
                                Destination.Browser -> AppHeader(
                                    "Browser", privateMode = browserHeader?.privateMode == true,
                                    showSearch = false, showMore = false,
                                    trailing = {
                                        browserHeader?.let { BrowserControls(it.count, it.openTabs, it.openMenu) }
                                    },
                                )
                                Destination.Files -> FilesTopBar(
                                    uiState = filesUiState,
                                    onToast = { toastMessage = it; toastSequence++ },
                                )
                                Destination.Settings -> AppHeader("Settings", showMore = false, onSearch = { toggleSettingsSearch(settingsUiState) })
                            }
                        }
                    }
                    AnimatedContent(
                        targetState = destination,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        transitionSpec = {
                            fadeIn(tween(110)) togetherWith fadeOut(tween(90))
                        },
                        label = "mainBodyTransition",
                    ) { targetDestination ->
                        Box(Modifier.fillMaxSize().background(SdmBackground)) {
                            when (targetDestination) {
                                Destination.Downloads, Destination.Add -> downloadsStateHolder.SaveableStateProvider("downloads") { InteractiveDownloadsScreen(
                                    uiState = downloadsUiState,
                                    selectedDownloadId = selectedDownloadId,
                                    showHeader = false,
                                    onSelectedDownloadIdChange = { selectedDownloadId = it },
                                    onToast = { toastMessage = it; toastSequence++ },
                                    onBrowserSignIn = { record ->
                                        browserRepairTarget = record
                                        browserSignInUrl = com.espitman.sdm.network.BrowserRequestContextRegistry.get(record.id)?.referer ?: record.url
                                        selectedDownloadId = null
                                        destination = Destination.Browser
                                        toastMessage = "Sign in, then select the download again"; toastSequence++
                                    },
                                    onOpenSettings = { selectedDownloadId = null; destination = Destination.Settings },
                                    onRevealFileInFiles = { downloadId ->
                                        selectedDownloadId = null
                                        downloadsUiState.searchOpen = false
                                        downloadsUiState.menuOpen = false
                                        prepareFilesReveal(filesUiState, downloadId)
                                        destination = Destination.Files
                                    },
                                ) }
                                Destination.Browser -> BrowserScreen(
                                    onHeaderChange = { browserHeader = it },
                                    requestedUrl = browserSignInUrl,
                                    onDownloadRequested = { request ->
                                        if (browserRepairTarget != null) browserRepairRequest = request
                                        else if (request.url.startsWith("magnet:", true) || request.mimeType == "application/x-bittorrent" || android.net.Uri.parse(request.url).path?.endsWith(".torrent", true) == true) { browserDownloadRequest = request; torrentLink = request.url; showAddDownload = false }
                                        else { browserDownloadRequest = request; showAddDownload = true }
                                    },
                                    onOpenDownloads = { destination = Destination.Downloads },
                                    onToast = { toastMessage = it; toastSequence++ },
                                )
                                Destination.Files -> FilesScreen(
                                    uiState = filesUiState,
                                    showHeader = false,
                                    onToast = { toastMessage = it; toastSequence++ },
                                )
                                Destination.Settings -> SettingsScreen(
                                    showHeader = false,
                                    uiState = settingsUiState,
                                    onRestartTutorial = { updateTutorial(com.espitman.sdm.ui.tutorial.TourState()) },
                                ) { toastMessage = it; toastSequence++ }
                            }
                        }
                    }
                }
                if (selectedDownloadId == null) {
                    BottomNavigation(
                        selected = destination,
                        browserNavigation = browserHeader?.navigation?.takeIf { destination == Destination.Browser },
                        onSelect = {
                            if (it == Destination.Add) showAddDownload = true
                            else {
                                selectedDownloadId = null
                                downloadsUiState.searchOpen = false
                                downloadsUiState.menuOpen = false
                                if (it != Destination.Files) filesUiState.searchOpen = false
                                destination = it
                            }
                        },
                        modifier = if (rail) Modifier.align(Alignment.CenterStart) else Modifier.align(Alignment.BottomCenter).widthIn(max = 520.dp),
                    )
                }
                AnimatedVisibility(
                    visible = toastVisible,
                    modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = if (rail) 12.dp else 118.dp),
                    enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { 18 },
                    exit = fadeOut(tween(180)) + slideOutVertically(tween(180)) { 18 },
                ) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).background(sdmColor(0xFF20211F, 0xFFFFFFFF), RoundedCornerShape(14.dp)).border(1.dp, Color(0xFFD4AF37).copy(alpha = .35f), RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(24.dp).background(Color(0xFF373117), RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) { Text("✓", color = SdmGoldHigh, fontWeight = FontWeight.Black) }
                        Spacer(Modifier.width(10.dp))
                        Text(toastMessage, fontSize = 12.sp, lineHeight = 16.2.sp)
                    }
                }
            }
        }
    }
    val repairTarget = browserRepairTarget
    val repairRequest = browserRepairRequest
    if (repairTarget != null && repairRequest != null) {
        RefreshDownloadLinksSheet(listOf(repairTarget), { browserRepairRequest = null; browserRepairTarget = null; browserSignInUrl = null },
            { toastMessage = it; toastSequence++ }, initialUrl = repairRequest.url, browserContext = repairRequest.requestContext)
    }
    if (showAddDownload || torrentLink != null) {
        AddDownloadSheet(
            initialTorrent = torrentLink,
            onViewDownload = { id ->
                destination = Destination.Downloads
                selectedDownloadId = id
            },
            onDismiss = {
                showAddDownload = false
                torrentLink = null
                browserDownloadRequest = null
            },
            initialUrl = browserDownloadRequest?.url.orEmpty(),
            suggestedFileName = browserDownloadRequest?.suggestedFileName,
            requestContext = browserDownloadRequest?.requestContext,
            onToast = { toastMessage = it; toastSequence++ },
        )
    }
    if (LocalLaunchReady.current && tutorial.phase != com.espitman.sdm.ui.tutorial.TourPhase.Hidden) {
        com.espitman.sdm.ui.tutorial.TutorialHost(tutorial, ::updateTutorial)
    }

}

internal data class AppHeaderActions(
    val search: Boolean,
    val more: Boolean,
    val sort: Boolean,
    val privateBadge: Boolean,
)

internal fun appHeaderActions(
    showSearch: Boolean = true,
    showMore: Boolean = true,
    showSort: Boolean = false,
    privateMode: Boolean = false,
): AppHeaderActions = if (privateMode) {
    AppHeaderActions(search = false, more = false, sort = false, privateBadge = true)
} else {
    AppHeaderActions(search = showSearch, more = showMore, sort = showSort, privateBadge = false)
}

internal val AppHeaderHeight @Composable get() = if (LocalWindowLayout.current.compactLandscape) 48.dp else 63.dp

@Composable
internal fun AppHeader(
    title: String,
    privateMode: Boolean = false,
    showSort: Boolean = false,
    showSearch: Boolean = true,
    showMore: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
    onSearch: () -> Unit = {},
) {
    val actions = appHeaderActions(
        showSearch = showSearch,
        showMore = showMore,
        showSort = showSort,
        privateMode = privateMode,
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(SdmBackground),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = designHeaderTopSpace())
                .height(AppHeaderHeight)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .background(sdmColor(0xFF171712, 0xFFF2EAD2), RoundedCornerShape(11.dp))
                    .border(1.dp, SdmGold.copy(alpha = .5f), RoundedCornerShape(11.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text("SD", color = SdmGoldHigh, fontSize = 13.sp, fontWeight = FontWeight.Black)
            }
            Spacer(Modifier.width(10.dp))
            Text(title, color = SdmText, fontSize = 18.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.36).sp, modifier = Modifier.weight(1f))
            if (actions.privateBadge) {
                Row(Modifier.height(30.dp).border(1.dp, SdmGold.copy(alpha = .3f), CircleShape).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).background(SdmGold, CircleShape))
                    Spacer(Modifier.width(6.dp))
                    Text("Private", color = SdmGoldHigh, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                }
            } else {
                if (actions.search) HeaderAction(SdmIcons.Search, "Search", onSearch)
                if (actions.sort) {
                    if (actions.search) Spacer(Modifier.width(6.dp))
                    HeaderAction(SdmIcons.Sort, "Sort files")
                }
                if (actions.more) {
                    if (actions.search || actions.sort) Spacer(Modifier.width(6.dp))
                    HeaderAction(SdmIcons.More, "More options")
                }
            }
            trailing?.invoke()
        }
        HorizontalDivider(thickness = 1.dp, color = SdmGold.copy(alpha = .14f))
    }
}

@Composable
private fun HeaderAction(icon: ImageVector, description: String, onClick: () -> Unit = {}) {
    IconButton(onClick = onClick, modifier = Modifier.size(42.dp)) {
        Icon(icon, description, tint = SdmText, modifier = Modifier.size(21.dp))
    }
}

private val BottomNavigationGap = 12.dp
internal val BottomNavigationHeight = 98.dp + BottomNavigationGap

@Composable
internal fun BottomNavigation(
    selected: Destination,
    onSelect: (Destination) -> Unit,
    modifier: Modifier = Modifier,
    browserNavigation: BrowserNavigationState? = null,
) {
    val collapsed = browserNavigation?.expanded == false
    if (LocalWindowLayout.current.compactLandscape && !collapsed) {
        Column(
            modifier.statusBarsPadding().navigationBarsPadding().padding(6.dp)
                .width(56.dp).heightIn(max = 320.dp).fillMaxHeight()
                .clip(RoundedCornerShape(22.dp)).background(SdmSurface)
                .border(1.dp, SdmGold.copy(alpha = .32f), RoundedCornerShape(22.dp)),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Destination.entries.forEach { item ->
                Box(Modifier.weight(1f).fillMaxWidth().clickable { onSelect(item) }, contentAlignment = Alignment.Center) {
                    val add = item == Destination.Add
                    if (add) Box(Modifier.size(40.dp).background(SdmGold, CircleShape))
                    Icon(item.icon, item.label, Modifier.size(23.dp),
                        tint = if (add) Color.Black else if (item == selected) SdmGoldHigh else SdmMuted)
                }
            }
        }
        return
    }
    val expansion by animateFloatAsState(
        targetValue = if (collapsed) 0f else 1f,
        animationSpec = tween(240),
        label = "Browser navigation",
    )
    val inactive = sdmColor(0xFF898C8F, 0xFF77736A)
    val background = SdmSurface
    val edge = sdmColor(0x72D4AF37, 0x304B4431)
    val bottomInset = with(LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val density = LocalDensity.current
    val addOffset = 5.dp + 33.dp * (1f - expansion)
    val glow = SdmGold.copy(alpha = .23f)
    val barPaint = remember(density, background, glow) {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = background.toArgb()
            with(density) { setShadowLayer(7.dp.toPx(), 0f, 0f, glow.toArgb()) }
        }
    }
    BoxWithConstraints(modifier.fillMaxWidth().height(BottomNavigationHeight + bottomInset)
        .padding(start = 8.dp, end = 8.dp, bottom = bottomInset + BottomNavigationGap)) {
        val buttonX = (maxWidth / 2 - 34.dp) * (1f - expansion)
        if (expansion > 0f) Box(Modifier.fillMaxSize().graphicsLayer {
            translationX = buttonX.toPx()
            scaleX = .14f + .86f * expansion
            scaleY = .65f + .35f * expansion
            translationY = 12.dp.toPx() * (1f - expansion)
            alpha = (expansion * 1.5f).coerceAtMost(1f)
        }) {
            Canvas(Modifier.fillMaxSize()) {
                val top = 26.dp.toPx()
                val corner = 27.dp.toPx()
                val center = size.width / 2f
                val halfNotch = 68.dp.toPx()
                val depth = 34.dp.toPx()
                val path = Path().apply {
                    val lowerCorner = 16.dp.toPx()
                    moveTo(0f, size.height - lowerCorner)
                    lineTo(0f, top + corner)
                    quadraticTo(0f, top, corner, top)
                    lineTo(center - halfNotch, top)
                    cubicTo(center - 46.dp.toPx(), top, center - 40.dp.toPx(), top + depth, center, top + depth)
                    cubicTo(center + 40.dp.toPx(), top + depth, center + 46.dp.toPx(), top, center + halfNotch, top)
                    lineTo(size.width - corner, top)
                    quadraticTo(size.width, top, size.width, top + corner)
                    lineTo(size.width, size.height - lowerCorner)
                    quadraticTo(size.width, size.height, size.width - lowerCorner, size.height)
                    lineTo(lowerCorner, size.height)
                    quadraticTo(0f, size.height, 0f, size.height - lowerCorner)
                    close()
                }
                drawContext.canvas.nativeCanvas.drawPath(path.asAndroidPath(), barPaint)
                drawPath(path, edge, style = Stroke(width = 1.dp.toPx()))
            }
            Row(
                Modifier.fillMaxWidth().align(Alignment.BottomCenter).height(64.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Destination.entries.forEach { item ->
                    if (item == Destination.Add) {
                        Spacer(Modifier.weight(1f))
                    } else {
                        val active = selected == item
                        Column(
                            Modifier.weight(1f).height(60.dp).clip(RoundedCornerShape(20.dp))
                                .clickable { onSelect(item) },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            val gold = SdmGoldHigh
                            val iconSize = Modifier.size(23.dp)
                            Icon(
                                item.icon, contentDescription = item.label, tint = if (active) gold else inactive,
                                modifier = if (!active) iconSize else iconSize.drawWithCache {
                                    val radius = 19.dp.toPx()
                                    val halo = Brush.radialGradient(
                                        listOf(gold.copy(alpha = .22f), gold.copy(alpha = .12f), gold.copy(alpha = 0f)),
                                        radius = radius,
                                    )
                                    onDrawBehind { drawCircle(halo, radius) }
                                },
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(item.label, color = if (active) SdmGoldHigh else inactive, fontSize = 9.sp, lineHeight = 11.sp, fontWeight = if (active) FontWeight.ExtraBold else FontWeight.Medium)
                        }
                    }
                }
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            drawContext.canvas.nativeCanvas.drawCircle(size.width / 2f + buttonX.toPx(), (addOffset + 30.dp).toPx(), 26.dp.toPx(), barPaint)
        }
        val addPress = remember { MutableInteractionSource() }
        val wave = remember { Animatable(0f) }
        LaunchedEffect(addPress) {
            addPress.interactions.collectLatest { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        wave.snapTo(.12f)
                        wave.animateTo(1f, tween(190))
                    }
                    is PressInteraction.Release -> {
                        if (wave.value < 1f) wave.animateTo(1f, tween(110))
                        wave.animateTo(2f, tween(210))
                    }
                    is PressInteraction.Cancel -> wave.snapTo(0f)
                }
            }
        }
        Column(
            Modifier.align(Alignment.TopCenter).absoluteOffset(x = buttonX, y = addOffset).width(if (collapsed) 60.dp else 84.dp)
                .clickable(interactionSource = addPress, indication = null) {
                    if (collapsed) browserNavigation?.expanded = true else onSelect(Destination.Add)
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(60.dp).padding(4.dp).clip(CircleShape).background(SdmGold)
                .drawWithContent {
                    val t = wave.value
                    if (t > 0f && t < 2f) {
                        val radius = size.minDimension / 2 * t.coerceAtMost(1f)
                        val opacity = (2f - t).coerceAtMost(1f)
                        drawCircle(Color.Black.copy(alpha = .30f * opacity), radius)
                    }
                    drawContent()
                },
                contentAlignment = Alignment.Center) {
                Crossfade(collapsed, animationSpec = tween(150), label = "Navigation icon") { menu ->
                    Icon(if (menu) Icons.Rounded.GridView else SdmIcons.Add,
                        contentDescription = if (menu) "Show navigation" else "Add download",
                        tint = Color(0xFF080808), modifier = Modifier.size(27.dp))
                }
            }
            if (expansion > 0f) Text("Add", color = SdmGoldHigh.copy(alpha = expansion), fontSize = 9.sp, lineHeight = 11.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(top = 5.dp))
        }
    }
}
