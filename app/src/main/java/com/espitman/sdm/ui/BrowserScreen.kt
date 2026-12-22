package com.espitman.sdm.ui

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebChromeClient
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import com.espitman.sdm.data.AppRepositories
import com.espitman.sdm.network.ScopedRequestContext
import com.espitman.sdm.notification.TransferNotificationAggregate
import com.espitman.sdm.ui.theme.SdmBackground
import com.espitman.sdm.ui.theme.SdmGold
import com.espitman.sdm.ui.theme.SdmGoldHigh
import com.espitman.sdm.ui.theme.SdmLine
import com.espitman.sdm.ui.theme.SdmMuted
import com.espitman.sdm.ui.theme.SdmSurface
import com.espitman.sdm.ui.theme.SdmText
import com.espitman.sdm.ui.theme.sdmColor
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal class BrowserNavigationState {
    var expanded by mutableStateOf(false)
}

internal class BrowserHeader(
    val navigation: BrowserNavigationState?,
    val count: Int,
    val privateMode: Boolean,
    val openTabs: () -> Unit,
    val openMenu: () -> Unit,
)

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun BrowserScreen(
    onHeaderChange: (BrowserHeader?) -> Unit,
    requestedUrl: String? = null,
    onDownloadRequested: (BrowserDownloadRequest) -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    onToast: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val preferencesStore = remember(context) { BrowserPreferencesStore.get(context) }
    var preferences by remember { mutableStateOf(preferencesStore.read()) }
    val startup = remember {
        resolveStartupBrowserSession(
            firstLaunch = !preferencesStore.hasPersistedSession(),
            persisted = preferencesStore.readSession(),
            privateByDefault = preferences.privateByDefault,
        )
    }
    var tabs by remember { mutableStateOf(BrowserTabsSnapshot(startup.tabs, startup.activeId)) }
    var nextTabOrdinal by remember { mutableIntStateOf(startup.nextTabOrdinal) }
    var tabsOpen by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }
    var historyOpen by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(preferencesStore.readHistory()) }
    var findOpen by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var sessionReady by remember { mutableStateOf(false) }
    var address by remember { mutableStateOf(TextFieldValue(tabs.active.url.orEmpty())) }
    var addressFocused by remember { mutableStateOf(false) }
    var currentUrl by remember { mutableStateOf(tabs.active.url) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var pageProgress by remember { mutableIntStateOf(100) }
    val webViews = remember { mutableMapOf<String, WebView>() }
    val navigation = remember { BrowserNavigationState() }
    val pullRefresh = remember { BrowserPullRefresh() }
    LaunchedEffect(tabs.activeId, currentUrl == null) {
        navigation.expanded = false
        pullRefresh.refreshing = false
        pullRefresh.progress = 0f
    }
    var loadFailure by remember { mutableStateOf<BrowserLoadFailure?>(null) }
    var submittedAddress by remember { mutableIntStateOf(0) }
    var pendingNavigation by remember { mutableStateOf<BrowserPendingNavigation?>(null) }
    val focusManager = LocalFocusManager.current
    val addressFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val addressScope = rememberCoroutineScope()
    val blurHideJob = remember { arrayOf<Job?>(null) }
    val blockTrackers = remember { AtomicBoolean(preferences.blockTrackers) }
    val tabsRef = remember { arrayOf(tabs) }
    val ordinalRef = remember { intArrayOf(nextTabOrdinal) }
    val historyRef = remember { arrayOf(history) }
    tabsRef[0] = tabs
    ordinalRef[0] = nextTabOrdinal
    historyRef[0] = history
    blockTrackers.set(preferences.blockTrackers)
    var bookmarks by remember { mutableStateOf(preferencesStore.readBookmarks()) }
    var libraryOpen by remember { mutableStateOf(false) }
    var addFavorite by remember { mutableStateOf(false) }
    var linkTarget by remember { mutableStateOf<String?>(null) }
    var canForward by remember { mutableStateOf(false) }
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    val records by AppRepositories.downloads(context).downloads.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val speeds = remember { RecentTransferSpeedTracker() }
    val transfers = remember(records) {
        TransferNotificationAggregate.from(records, speeds.aggregateBytesPerSecond(records, android.os.SystemClock.elapsedRealtime()))
    }
    val starred = bookmarks.any { it.url == currentUrl }
    fun saveBookmarks(items: List<BrowserBookmark>) {
        preferencesStore.writeBookmarks(items)
        bookmarks = items
    }
    fun toggleBookmark() {
        val url = currentUrl ?: return
        if (bookmarkUrl(url) == null) { onToast("This address can’t be bookmarked"); return }
        if (starred) saveBookmarks(bookmarks.filterNot { it.url == url })
        else saveBookmarks(bookmarks.saveBookmark(BrowserBookmark(url, webView?.title.orEmpty())))
        onToast(if (starred) "Bookmark removed" else "Bookmark saved")
    }
    fun share(url: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
        context.startActivity(Intent.createChooser(send, "Share link"))
    }

    fun persistPreferences(next: BrowserPreferences) {
        preferences = next
        preferencesStore.write(next)
        blockTrackers.set(next.blockTrackers)
    }

    fun persistHistory(next: List<BrowserHistoryEntry>) {
        history = next
        historyRef[0] = next
        preferencesStore.writeHistory(next)
    }

    fun hideAddressChrome() {
        blurHideJob[0]?.cancel()
        blurHideJob[0] = null
        addressFocused = false
        address = TextFieldValue(currentUrl.orEmpty())
        focusManager.clearFocus()
        keyboardController?.hide()
    }

    fun recordVisit(url: String, title: String, isPrivate: Boolean) {
        if (!BrowserWebViewCallbackPolicy.shouldRecordFinishedVisit(isPrivate)) return
        val next = recordBrowserHistoryVisit(
            entries = historyRef[0],
            url = url,
            title = title,
            isPrivate = isPrivate,
            persistHistory = BrowserPrivacyPolicy.forTab(isPrivate).persistHistory,
            visitedAt = System.currentTimeMillis(),
        )
        if (next != historyRef[0]) persistHistory(next)
    }

    fun replaceTabs(next: BrowserTabsSnapshot) {
        tabs = next
        tabsRef[0] = next
    }

    fun navigate(input: String, exactUrl: Boolean = false) {
        if (input.trim().startsWith("magnet:", true)) {
            hideAddressChrome()
            onDownloadRequested(BrowserDownloadRequest(input.trim(), "Torrent", "application/x-bittorrent", null, null))
            return
        }
        val resolved = if (exactUrl && isRecordableBrowserHistoryUrl(input.trim())) {
            input.trim()
        } else {
            normalizeBrowserInput(input, preferences.searchEngine)
        }
        if (resolved == null) onToast("Enter a web address or search term")
        resolved?.let { url ->
            submittedAddress++
            pageProgress = 0
            loadFailure = null
            currentUrl = url
            address = TextFieldValue(url)
            val tabId = tabs.activeId
            replaceTabs(tabs.update(tabId, url, tabs.active.title))
            val target = webViews[tabId] ?: webView
            if (target != null) {
                target.loadUrl(url)
                pendingNavigation = null
            } else {
                pendingNavigation = BrowserPendingNavigation(tabId, url)
            }
        }
        hideAddressChrome()
    }
    LaunchedEffect(submittedAddress) {
        if (submittedAddress == 0) return@LaunchedEffect
        // Hardware Enter can restore focus to the first field as the home header leaves.
        withFrameNanos { }
        hideAddressChrome()
        webViews[tabs.activeId]?.requestFocus()
    }
    LaunchedEffect(requestedUrl, sessionReady) {
        if (sessionReady && requestedUrl != null) navigate(requestedUrl, exactUrl = true)
    }


    fun selectAddressSuggestion(entry: BrowserHistoryEntry) {
        val url = browserAddressSuggestionDestination(entry)
        address = TextFieldValue(url, TextRange(url.length))
        navigate(url, exactUrl = true)
    }

    fun home() {
        hideAddressChrome()
        val id = tabs.activeId
        webViews.remove(id)?.let { view ->
            view.webChromeClient = null
            view.webViewClient = WebViewClient()
            view.stopLoading()
            view.destroy()
        }
        webView = null
        pendingNavigation = null
        findOpen = false
        currentUrl = null
        address = TextFieldValue("")
        replaceTabs(tabs.update(id, null, if (tabs.active.isPrivate) "Private tab" else "New tab"))
        loadFailure = null
    }

    fun goBack() {
        hideAddressChrome()
        if (webView?.canGoBack() == true) {
            loadFailure = null
            webView?.goBack()
        } else {
            home()
        }
    }

    fun selectTab(id: String) {
        hideAddressChrome()
        replaceTabs(tabs.select(id))
        val active = tabs.active
        currentUrl = active.url
        address = TextFieldValue(active.url.orEmpty())
        webView = webViews[id]
        pageProgress = webView?.progress ?: 100
        canForward = webView?.canGoForward() == true
        loadFailure = null
        tabsOpen = false
    }

    fun addTab(explicitPrivate: Boolean) {
        hideAddressChrome()
        val id = "tab-${nextTabOrdinal++}"
        replaceTabs(tabs.add(createBrowserTab(id, explicitPrivate)))
        currentUrl = null
        address = TextFieldValue("")
        webView = null
        loadFailure = null
        tabsOpen = false
    }

    fun closeTab(id: String) {
        if (tabs.tabs.size == 1) { home(); tabsOpen = false; return }
        hideAddressChrome()
        webViews.remove(id)?.let { it.webChromeClient = null; it.webViewClient = WebViewClient(); it.destroy() }
        replaceTabs(tabs.close(id))
        val active = tabs.active
        currentUrl = active.url
        address = TextFieldValue(active.url.orEmpty())
        webView = webViews[active.id]
        pageProgress = webView?.progress ?: 100
        loadFailure = null
    }

    LaunchedEffect(tabs.activeId) {
        findOpen = false
        findQuery = ""
        canForward = webViews[tabs.activeId]?.canGoForward() == true
    }
    val addressSuggestions = remember(history, address.text, tabs.active.isPrivate, addressFocused) {
        suggestBrowserHistory(
            entries = history,
            query = address.text,
            isPrivate = tabs.active.isPrivate,
            focused = addressFocused,
        )
    }

    val suggestionQuery = if (addressFocused && address.text != currentUrl) {
        googleSuggestionQuery(address.text, tabs.active.isPrivate, preferences.searchEngine)
    } else null
    var searchSuggestions by remember(suggestionQuery, tabs.activeId) { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(suggestionQuery, tabs.activeId) {
        if (suggestionQuery != null) {
            delay(300)
            searchSuggestions = fetchGoogleSuggestions(suggestionQuery)
        }
    }

    BackHandler(enabled = addressFocused || currentUrl != null) {
        if (addressFocused) {
            hideAddressChrome()
        } else {
            goBack()
        }
    }

    Column(Modifier.fillMaxSize().background(SdmBackground)) {
        val landing = currentUrl == null
        DisposableEffect(tabs.tabs.size, tabs.active.isPrivate, landing) {
            onHeaderChange(BrowserHeader(
                navigation = if (landing) null else navigation,
                count = tabs.tabs.size,
                privateMode = tabs.active.isPrivate,
                openTabs = { hideAddressChrome(); tabsOpen = true },
                openMenu = { hideAddressChrome(); menuOpen = true },
            ))
            onDispose { onHeaderChange(null) }
        }
        BrowserOptionsMenu(
            expanded = menuOpen,
            hasPage = !landing,
            onBack = { menuOpen = false; goBack() },
            onForward = { menuOpen = false; webView?.goForward() },
            canForward = canForward,
            onReload = { menuOpen = false; loadFailure = null; webView?.reload() },
            bookmarked = starred,
            active = transfers.activeCount,
            onShare = { menuOpen = false; currentUrl?.let(::share) },
            onBookmark = { menuOpen = false; toggleBookmark() },
            onBookmarks = { menuOpen = false; libraryOpen = true },
            onDismiss = { menuOpen = false },
            desktopSite = tabs.active.desktopSite,
            privateSession = tabs.active.isPrivate,
            onNewTab = { menuOpen = false; addTab(false) },
            onPrivateTab = { menuOpen = false; addTab(true) },
            onDownloads = { menuOpen = false; onOpenDownloads() },
            onHistory = {
                menuOpen = false
                if (browserHistoryMenuOpensSheet(tabs.active.isPrivate)) {
                    historyOpen = true
                } else {
                    onToast("Private browsing does not save history")
                }
            },
            onFind = { menuOpen = false; findOpen = true },
            onDesktopSite = {
                menuOpen = false
                val id = tabs.activeId
                val next = !tabs.active.desktopSite
                replaceTabs(tabs.setDesktopSite(id, next))
                val target = webViews[id] ?: webView
                if (target != null) {
                    applyBrowserWebViewDisplayMode(target, next)
                    target.reload()
                }
            },
            onSettings = { menuOpen = false; settingsOpen = true },
        )
        val compact = !landing && !addressFocused
        Row(Modifier.fillMaxWidth()
            .padding(horizontal = if (compact) 2.dp else if (addressFocused) 8.dp else 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (compact) IconButton(onClick = ::home, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Outlined.Home, "Home", Modifier.size(22.dp), tint = SdmText)
            }
            val shape = RoundedCornerShape(if (compact) 24.dp else 14.dp)
            Row(Modifier.weight(1f).height(48.dp).background(SdmSurface, shape)
                .clickable(remember { MutableInteractionSource() }, indication = null) {
                    addressFocusRequester.requestFocus()
                    keyboardController?.show()
                }
                .border(1.dp, if (addressFocused) SdmGold else SdmLine, shape).padding(start = 13.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                val leading = when {
                    tabs.active.isPrivate -> SdmIcons.Lock
                    landing || addressFocused -> SdmIcons.Search
                    else -> SdmIcons.Browser
                }
                Icon(leading, if (tabs.active.isPrivate) "Private" else null, tint = if (tabs.active.isPrivate) SdmGoldHigh else SdmMuted, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                BasicTextField(
                    // Keep the displayed URL outside the editor so the first tap cannot
                    // reinsert it when the text field updates its cursor position.
                    value = if (addressFocused) address else TextFieldValue(""),
                    onValueChange = { address = it },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { navigate(address.text) }),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = SdmText, fontSize = 12.sp),
                    cursorBrush = SolidColor(SdmGold),
                    decorationBox = { inner ->
                        Box {
                            if (!addressFocused && currentUrl != null) {
                                Text(currentUrl.orEmpty().removePrefix("https://").removeSuffix("/"), color = SdmText, fontSize = 14.sp, maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            } else if (!addressFocused || address.text.isEmpty()) {
                                Text("Search or enter address", color = SdmMuted, fontSize = 12.sp, maxLines = 1)
                            }
                            inner()
                        }
                    },
                    modifier = Modifier.weight(1f)
                        .onPreviewKeyEvent { event ->
                            if (event.key != Key.Enter && event.key != Key.NumPadEnter) false
                            else {
                                if (event.type == KeyEventType.KeyUp) navigate(address.text)
                                true
                            }
                        }
                        .focusRequester(addressFocusRequester)
                        .onFocusChanged { focusState ->
                            if (focusState.isFocused) {
                                blurHideJob[0]?.cancel()
                                blurHideJob[0] = null
                                if (!addressFocused) address = TextFieldValue("")
                                addressFocused = true
                            } else {
                                blurHideJob[0]?.cancel()
                                blurHideJob[0] = addressScope.launch {
                                    delay(160)
                                    if (addressFocused) address = TextFieldValue(currentUrl.orEmpty())
                                    addressFocused = false
                                }
                            }
                        },
                )
                if (addressFocused && address.text.isNotEmpty()) IconButton(onClick = {
                    address = TextFieldValue("")
                }) { Icon(SdmIcons.Close, "Clear address", Modifier.size(18.dp), tint = SdmMuted) }
                else if (landing || addressFocused) IconButton(onClick = {
                    val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
                    if (text.isNullOrBlank()) onToast("Clipboard is empty") else navigate(text)
                }) { Icon(SdmIcons.Paste, "Paste and go", Modifier.size(18.dp), tint = SdmGoldHigh) }
            }
            if (compact) {
                IconButton(onClick = { addTab(tabs.active.isPrivate) }, modifier = Modifier.size(42.dp)) {
                    Icon(SdmIcons.Add, "New tab", Modifier.size(22.dp), tint = SdmText)
                }
            }
        }
        if (!landing) key(tabs.activeId) {
            BrowserLoadingBar(if (loadFailure == null) pageProgress else 100)
        }

        if (findOpen) {
            Row(
                Modifier.fillMaxWidth().background(sdmColor(0xFF191A1D, 0xFFF6F3EC))
                    .padding(horizontal = 16.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(SdmIcons.Search, null, tint = SdmGoldHigh, modifier = Modifier.size(18.dp))
                BasicTextField(
                    value = findQuery,
                    onValueChange = {
                        findQuery = it
                        webView?.findAllAsync(it)
                    },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = SdmText, fontSize = 12.sp),
                    cursorBrush = SolidColor(SdmGold),
                    decorationBox = { inner ->
                        Box(Modifier.padding(start = 10.dp)) {
                            if (findQuery.isEmpty()) Text("Find in page", color = SdmMuted, fontSize = 12.sp)
                            inner()
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { webView?.findNext(false) }, modifier = Modifier.size(32.dp)) {
                    Icon(SdmIcons.Back, "Previous match", tint = SdmMuted, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = { webView?.findNext(true) }, modifier = Modifier.size(32.dp)) {
                    Icon(SdmIcons.Chevron, "Next match", tint = SdmMuted, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = {
                    findOpen = false
                    findQuery = ""
                    webView?.clearMatches()
                }, modifier = Modifier.size(32.dp)) {
                    Icon(SdmIcons.Close, "Close find", tint = SdmMuted, modifier = Modifier.size(18.dp))
                }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (currentUrl == null || !sessionReady) {
                BrowserHome(tabs.active.isPrivate, history, bookmarks, transfers,
                    open = { navigate(it, true) }, edit = { libraryOpen = true },
                    add = { addFavorite = true; libraryOpen = true },
                    seeHistory = { historyOpen = true }, downloads = onOpenDownloads)
            } else {
                Box(Modifier.fillMaxSize().browserPullRefresh(
                    pullRefresh,
                    atTop = { !addressFocused && webView?.canScrollVertically(-1) == false },
                    reload = { navigation.expanded = false; loadFailure = null; webView?.reload() },
                )) {
                    key(tabs.activeId) { AndroidView(
                        factory = { context ->
                            val tabId = tabs.activeId
                            val tabIsPrivate = tabs.active.isPrivate
                            val hosted = webViews[tabId] ?: WebView(context).apply {
                                val tabDesktop = tabs.tabs.firstOrNull { it.id == tabId }?.desktopSite == true
                                configureBrowserWebView(this, tabIsPrivate, tabDesktop)
                                setOnScrollChangeListener { _, _, y, _, previousY ->
                                    if (y != previousY && tabsRef[0].activeId == tabId) navigation.expanded = false
                                }
                                setOnLongClickListener {
                                    val hit = hitTestResult
                                    val target = hit.extra
                                    if (hit.type in setOf(WebView.HitTestResult.SRC_ANCHOR_TYPE, WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) &&
                                        target != null && isRecordableBrowserHistoryUrl(target)) {
                                        linkTarget = target
                                        true
                                    } else false
                                }
                                setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
                                    val sourceUrl = this.url ?: url
                                    onDownloadRequested(
                                        BrowserDownloadHandoffPolicy.fromUserSelectedWebViewDownload(
                                            url = url,
                                            userAgent = userAgent,
                                            contentDisposition = contentDisposition,
                                            mimeType = mimeType,
                                            contentLength = contentLength,
                                        ).copy(
                                            requestContext = ScopedRequestContext(
                                                originUrl = url,
                                                cookie = CookieManager.getInstance().getCookie(url),
                                                userAgent = userAgent,
                                                referer = sourceUrl,
                                                isPrivate = tabIsPrivate,
                                            ),
                                        ),
                                    )
                                }
                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView, newProgress: Int) {
                                        if (view === webView && tabId == tabsRef[0].activeId) {
                                            pageProgress = newProgress
                                        }
                                    }
                                }
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                        val link = request.url.toString()
                                        if (request.isForMainFrame && link.startsWith("magnet:", true)) {
                                            onDownloadRequested(BrowserDownloadRequest(link, "Torrent", "application/x-bittorrent", null, null))
                                            return true
                                        }
                                        return false
                                    }

                                    override fun shouldInterceptRequest(
                                        view: WebView,
                                        request: WebResourceRequest,
                                    ): WebResourceResponse? {
                                        if (!shouldBlockBrowserTracker(request.url.toString(), blockTrackers.get())) {
                                            return null
                                        }
                                        return WebResourceResponse(
                                            "text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)),
                                        )
                                    }

                                    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                        val snapshot = tabsRef[0]
                                        if (BrowserWebViewCallbackPolicy.appliesToActiveChrome(tabId, snapshot.activeId)) {
                                            navigation.expanded = false
                                            loadFailure = null
                                            canForward = view.canGoForward()
                                            currentUrl = url
                                            if (!addressFocused) address = TextFieldValue(url)
                                        }
                                        val existingTitle = snapshot.tabs.firstOrNull { it.id == tabId }?.title
                                        replaceTabs(
                                            snapshot.update(
                                                tabId,
                                                url,
                                                BrowserWebViewCallbackPolicy.resolvedTabTitle(view.title, existingTitle, url),
                                            ),
                                        )
                                    }

                                    override fun onPageFinished(view: WebView, url: String) {
                                        if (view === webView) pullRefresh.refreshing = false
                                        val snapshot = tabsRef[0]
                                        if (BrowserWebViewCallbackPolicy.appliesToActiveChrome(tabId, snapshot.activeId)) {
                                            canForward = view.canGoForward()
                                            currentUrl = url
                                            if (!addressFocused) address = TextFieldValue(url)
                                        }
                                        val existingTitle = snapshot.tabs.firstOrNull { it.id == tabId }?.title
                                        val title = BrowserWebViewCallbackPolicy.resolvedTabTitle(
                                            view.title,
                                            existingTitle,
                                            url,
                                        )
                                        replaceTabs(snapshot.update(tabId, url, title))
                                        if (snapshot.tabs.any { it.id == tabId }) {
                                            recordVisit(url, title, tabIsPrivate)
                                        }
                                    }

                                    override fun onReceivedError(
                                        view: WebView,
                                        request: WebResourceRequest,
                                        error: WebResourceError,
                                    ) {
                                        if (!BrowserWebViewCallbackPolicy.appliesToActiveLoadFailure(
                                                tabId,
                                                tabsRef[0].activeId,
                                                request.isForMainFrame,
                                            )
                                        ) return
                                        pullRefresh.refreshing = false
                                        loadFailure = BrowserLoadFailure(
                                            request.url.toString(),
                                            browserFailureMessage(error.errorCode, error.description?.toString()),
                                        )
                                    }

                                    override fun onReceivedHttpError(
                                        view: WebView,
                                        request: WebResourceRequest,
                                        errorResponse: WebResourceResponse,
                                    ) {
                                        if (errorResponse.statusCode < 400) {
                                            return
                                        }
                                        if (!BrowserWebViewCallbackPolicy.appliesToActiveLoadFailure(
                                                tabId,
                                                tabsRef[0].activeId,
                                                request.isForMainFrame,
                                            )
                                        ) return
                                        pullRefresh.refreshing = false
                                        loadFailure = BrowserLoadFailure(
                                            request.url.toString(),
                                            "The page returned error ${errorResponse.statusCode}.",
                                        )
                                    }
                                }
                                webView = this
                                webViews[tabId] = this
                                pageProgress = 0
                                loadUrl(currentUrl!!)
                                if (BrowserWebViewCallbackPolicy.shouldConsumePendingNavigation(pendingNavigation, tabId)) {
                                    pendingNavigation = null
                                }
                            }
                            hostPrivateBrowserWebView(context, hosted)
                        },
                        update = { host ->
                            val view = host.getChildAt(0) as WebView
                            webView = view
                            val visibleId = tabs.activeId
                            applyBrowserWebViewDisplayMode(view, tabs.active.desktopSite)
                            val pending = pendingNavigation
                            BrowserWebViewCallbackPolicy.urlToLoadOnComposeUpdate(pending, visibleId, view.url)
                                ?.let(view::loadUrl)
                            if (BrowserWebViewCallbackPolicy.shouldConsumePendingNavigation(pending, visibleId)) {
                                pendingNavigation = null
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    ) }
                    BrowserRefreshIndicator(pullRefresh)
                    loadFailure?.let { failure ->
                        BrowserFailureCard(failure.message) {
                            loadFailure = null
                            webView?.reload()
                        }
                    }
                }
            }
            if (addressFocused) {
                Box(Modifier.fillMaxSize().background(SdmBackground).zIndex(1f).clickable(
                    remember { MutableInteractionSource() }, indication = null, onClick = ::hideAddressChrome
                ))
            }
            val page = currentUrl?.takeIf { addressFocused && address.text.isEmpty() }
            if (addressFocused) {
                BrowserAddressSuggestionSurface(
                    input = address.text,
                    onSubmit = { navigate(address.text) },
                    onFill = { value -> address = TextFieldValue(value, TextRange(value.length)) },
                    favorites = if (tabs.active.isPrivate) emptyList() else bookmarks.filter { it.favorite },
                    open = { navigate(it, exactUrl = true) },
                    currentPage = {
                        page?.let { url ->
                            CurrentPageActions(tabs.active.title, url,
                                share = { share(url) },
                                copy = { clipboard.setPrimaryClip(ClipData.newPlainText("Link", url)) },
                                edit = {
                                    addressFocusRequester.requestFocus()
                                    address = TextFieldValue(url, TextRange(url.length))
                                    keyboardController?.show()
                                })
                        }
                    },
                    entries = addressSuggestions.filterNot { it.url == page },
                    searches = searchSuggestions,
                    onSearch = { navigate(BrowserSearchEngine.Google.searchUrl(it), exactUrl = true) },
                    onSelect = ::selectAddressSuggestion,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .navigationBarsPadding()
                        .padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = BottomNavigationHeight)
                        .zIndex(2f),
                )
            }
        }

    }

    DisposableEffect(Unit) {
        if (shouldClearBrowserDataOnStart(preferences, tabs.tabs)) {
            BrowserPrivacySession.begin { sessionReady = true }
        } else {
            sessionReady = true
        }
        onDispose {
            val latestTabs = tabsRef[0]
            val latestPrefs = preferencesStore.read()
            val clearData = shouldClearBrowserDataOnExit(latestPrefs, latestTabs.tabs)
            BrowserPrivacySession.end(webViews.values, clearData = clearData)
            if (shouldClearBrowserHistoryOnExit(latestPrefs)) {
                preferencesStore.writeHistory(emptyList())
            }
            preferencesStore.writeSession(
                sessionToPersistOnExit(latestPrefs, latestTabs, ordinalRef[0]),
            )
            webViews.clear()
            webView = null
        }
    }

    if (tabsOpen) BrowserTabOverview(tabs, webViews, ::selectTab, ::closeTab, ::addTab) { tabsOpen = false }
    fun closeLibrary() { libraryOpen = false; addFavorite = false }
    if (libraryOpen) BookmarkSheet(bookmarks, addFavorite, ::closeLibrary, ::saveBookmarks) {
        closeLibrary()
        navigate(it, true)
    }
    linkTarget?.let { link ->
        BrowserLinkSheet(link, close = { linkTarget = null }, download = {
            linkTarget = null
            val ua = webView?.settings?.userAgentString
            val request = BrowserDownloadHandoffPolicy.fromUserSelectedWebViewDownload(link, ua, null, null, -1L)
            onDownloadRequested(request.copy(requestContext = ScopedRequestContext(
                originUrl = link, cookie = CookieManager.getInstance().getCookie(link),
                userAgent = ua, referer = currentUrl, isPrivate = tabs.active.isPrivate,
            )))
        }, openTab = { privateTab ->
            linkTarget = null
            addTab(privateTab)
            navigate(link, true)
        }, copy = {
            linkTarget = null
            clipboard.setPrimaryClip(ClipData.newPlainText("Link", link))
            onToast("Link copied")
        }, share = { linkTarget = null; share(link) })
    }
    if (settingsOpen) {
        BrowserSettingsSheet(
            preferences = preferences,
            onDismiss = { settingsOpen = false },
            onClearData = {
                webViews.values.forEach { it.clearHistory(); it.clearCache(true); it.clearFormData() }
                CookieManager.getInstance().removeAllCookies(null)
                WebStorage.getInstance().deleteAllData()
                persistHistory(emptyList())
                onToast("Browsing data cleared")
                settingsOpen = false
            },
            onPreferencesChange = ::persistPreferences,
            onToast = onToast,
        )
    }
    if (historyOpen) {
        BrowserHistorySheet(
            entries = history,
            onDismiss = { historyOpen = false },
            onOpen = { url ->
                historyOpen = false
                navigate(url)
            },
            onClear = {
                persistHistory(emptyList())
                onToast("Browsing history cleared")
            },
        )
    }
}

@Composable
private fun BrowserFailureCard(message: String, retry: () -> Unit) {
    Box(Modifier.fillMaxSize().background(SdmBackground), contentAlignment = Alignment.Center) {
        Column(Modifier.padding(horizontal = 34.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(58.dp)
                    .background(sdmColor(0xFF211F16, 0xFFF2EAD2), CircleShape)
                    .border(1.dp, SdmGold.copy(alpha = .48f), CircleShape),
                contentAlignment = Alignment.Center,
            ) { Text("!", color = SdmGoldHigh, fontSize = 24.sp, fontWeight = FontWeight.Black) }
            Spacer(Modifier.height(14.dp))
            Text("Page unavailable", color = SdmText, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Text(message, color = SdmMuted, fontSize = 11.sp, modifier = Modifier.padding(top = 7.dp))
            Button(
                onClick = retry,
                colors = ButtonDefaults.buttonColors(containerColor = SdmGold, contentColor = Color.Black),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.padding(top = 18.dp).height(38.dp),
            ) { Text("Try again", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
        }
    }
}
