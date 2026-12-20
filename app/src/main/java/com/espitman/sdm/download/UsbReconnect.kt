package com.espitman.sdm.download

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.espitman.sdm.data.AppRepositories
import com.espitman.sdm.data.SqliteDownloadRepository
import com.espitman.sdm.data.settings.SettingsRepository
import com.espitman.sdm.domain.*
import com.espitman.sdm.storage.UsbDestination
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal fun Download.recheckUsb(issue: PublicationPhase?, autoResume: Boolean, now: Long): Download {
    val step = publication ?: return this
    if (state != DownloadState.PAUSED || !step.phase.usbWait || pauseCause != null) return this
    if (issue != null || !autoResume) return copy(publication = step.copy(phase = issue ?: PublicationPhase.USB_READY))
    return DownloadResumeMutation.apply(this, now) ?: this
}

private val usbLock = Mutex()

internal suspend fun checkUsbDestinations(context: Context) = withContext(Dispatchers.IO) {
    usbLock.withLock {
        val repo = AppRepositories.downloads(context) as? SqliteDownloadRepository ?: return@withLock
        repo.awaitInitialized()
        val probe = UsbDestination.android(context)
        var queued = false
        for (row in repo.downloads.value) {
            if (row.state != DownloadState.PAUSED || row.publication?.phase?.usbWait != true) continue
            try {
                val issue = probe.issue(row)
                val resume = SettingsRepository.get(context).settings.value.autoResume
                val next = row.recheckUsb(issue, resume, System.currentTimeMillis())
                if (next != row && repo.replaceUsbWait(row, next).state == DownloadState.QUEUED) queued = true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A provider can disappear again while probing. Keep the durable checkpoint.
            }
        }
        if (queued) AppRepositories.queueScheduler(context).schedule()
    }
}

class UsbReconnectReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MEDIA_MOUNTED) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                checkUsbDestinations(context.applicationContext)
            } finally {
                pending.finish()
            }
        }
    }
}
