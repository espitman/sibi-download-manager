package com.espitman.sdm

import android.content.Intent
import com.espitman.sdm.data.AppLock
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.SideEffect
import android.os.Bundle
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.espitman.sdm.data.AppRepositories
import com.espitman.sdm.download.DownloadInterruptionTrigger
import com.espitman.sdm.notification.TransferNotificationCoordinator
import com.espitman.sdm.ui.SdmApp
import com.espitman.sdm.ui.SdmLaunchLayer
import com.espitman.sdm.ui.SplashLaunchPolicy
import com.espitman.sdm.ui.theme.SdmTheme
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val pendingTorrent = mutableStateOf<String?>(null)
    private val pendingRequest = mutableStateOf<TransferNotificationRequest?>(null)

    companion object {
        private val splashLaunchPolicy = SplashLaunchPolicy()
    }

    override fun onStart() {
        val alreadyLocked = AppLock.locked.value
        AppLock.enter()
        if (alreadyLocked || !AppLock.locked.value) window.decorView.alpha = 1f
        super.onStart()
    }

    override fun onStop() {
        if (AppLock.options.value.enabled) window.decorView.alpha = 0f
        AppLock.leave()
        super.onStop()
    }

    private var previewProtected = false

    private fun protectPreview(enabled: Boolean) {
        if (previewProtected == enabled) return
        previewProtected = enabled
        if (!enabled) window.decorView.alpha = 1f
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!enabled)
        else {
            val flag = android.view.WindowManager.LayoutParams.FLAG_SECURE
            if (enabled) window.addFlags(flag) else window.clearFlags(flag)
        }
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch { com.espitman.sdm.download.checkUsbDestinations(applicationContext) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLock.init(this)
        lifecycleScope.launch {
            AppLock.options.collect { protectPreview(it.enabled) }
        }
        if (savedInstanceState == null) com.espitman.sdm.download.DailyBulkSchedule.arm(applicationContext)
        val showSplash = splashLaunchPolicy.shouldShow(restoredActivity = savedInstanceState != null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            splashScreen.setOnExitAnimationListener { splashView -> splashView.remove() }
        }
        enableEdgeToEdge()
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        com.espitman.sdm.web.WebPanelRuntime.initialize(this)
        if (com.espitman.sdm.web.WebPanelRuntime.enabled(this)) {
            com.espitman.sdm.web.WebPanelRuntime.start(this)
        }
        pendingTorrent.value = parseTorrentIntent(intent)
        pendingRequest.value = if (savedInstanceState == null) parseTransferNotificationIntent(intent) else null
        runBlocking {
            AppRepositories.recoverInterruptedDownloads(
                context = this@MainActivity,
                trigger = DownloadInterruptionTrigger.PROCESS_RESTART,
            )
            val repository = AppRepositories.downloads(this@MainActivity)
            repository.awaitInitialized()
            TransferNotificationCoordinator(this@MainActivity).clearOrphanSummary(repository.downloads.value)
        }
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            com.espitman.sdm.data.LibraryCommands(applicationContext).initialize()
        }
        setContent {
            val request by pendingRequest
            SdmTheme {
                val locked by AppLock.locked.collectAsState()
                SideEffect {
                    if (locked || AppLock.canApprove()) window.decorView.alpha = 1f
                }
                val content = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                if (locked) com.espitman.sdm.ui.PinScreen()
                else content.SaveableStateProvider("unlocked") { SdmLaunchLayer(showSplash = showSplash) {
                    SdmApp(
                        torrentRequest = pendingTorrent.value,
                        onTorrentConsumed = { pendingTorrent.value = null },
                        openDownloads = request?.openDownloads == true,
                        openDownloadId = request?.openDownloadId,
                        onConsumed = { pendingRequest.value = null },
                    )
                } }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingRequest.value = parseTransferNotificationIntent(intent)
        pendingTorrent.value = parseTorrentIntent(intent)
    }
}

private data class TransferNotificationRequest(
    val openDownloads: Boolean,
    val openDownloadId: String?,
)

private fun parseTransferNotificationIntent(intent: Intent?): TransferNotificationRequest? {
    return when (intent?.action) {
        TransferNotificationCoordinator.ACTION_OPEN_DOWNLOADS -> TransferNotificationRequest(
            openDownloads = true,
            openDownloadId = null,
        )
        TransferNotificationCoordinator.ACTION_OPEN_DOWNLOAD -> {
            val downloadId = intent.getStringExtra(TransferNotificationCoordinator.EXTRA_DOWNLOAD_ID)
                ?.takeIf { it.isNotBlank() }
                ?: return null
            TransferNotificationRequest(
                openDownloads = false,
                openDownloadId = downloadId,
            )
        }
        else -> null
    }
}

private fun parseTorrentIntent(intent: Intent?): String? {
    if (intent?.action != Intent.ACTION_VIEW) return null
    val uri = intent.data ?: return null
    return when {
        uri.scheme.equals("magnet", true) -> uri.toString()
        uri.scheme in setOf("http", "https") && (intent.type == "application/x-bittorrent" || uri.lastPathSegment?.endsWith(".torrent", true) == true) -> uri.toString()
        uri.scheme == "content" && (intent.type == "application/x-bittorrent" || uri.lastPathSegment?.endsWith(".torrent", true) == true) -> uri.toString()
        else -> null
    }
}
