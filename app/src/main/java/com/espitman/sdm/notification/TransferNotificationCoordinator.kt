package com.espitman.sdm.notification

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.view.View
import android.widget.RemoteViews
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.espitman.sdm.MainActivity
import com.espitman.sdm.R
import com.espitman.sdm.data.settings.SdmSettings
import com.espitman.sdm.domain.Download
import com.espitman.sdm.domain.DownloadState
import com.espitman.sdm.download.DownloadTransferCommand
import com.espitman.sdm.download.DownloadTransferService
import com.espitman.sdm.ui.RecentTransferSpeedTracker
import com.espitman.sdm.ui.formatEta

class TransferNotificationCoordinator(context: Context) {
    private val appContext = context.applicationContext
    private val completionAlerts = CompletionAlertTracker()
    private val stallAlerts = StallAlertTracker()
    private val stalledIds = linkedSetOf<String>()
    private val updates = TransferNotificationUpdates()
    private var latestAggregate: TransferNotificationAggregate? = null
    private val speedTracker = RecentTransferSpeedTracker()
    private var completedSinceStart = 0
    private var serviceTornDown = false
    private var serviceAlive = false
    private var legacyCleaned = false
    @Volatile private var controlFeedback: Pair<String, Long>? = null

    internal fun updatePanel(service: Service, status: PanelStatus?, downloads: List<Download>) {
        synchronized(notificationGuard) {
            if (panel == status) return
            val starting = panel == null
            val manager = appContext.getSystemService(NotificationManager::class.java)
            val id = TransferNotificationChannelSpec.ONGOING_NOTIFICATION_ID
            if (starting) ensureChannel()
            if (status == null) ServiceCompat.stopForeground(service, ServiceCompat.STOP_FOREGROUND_DETACH)
            panel = status
            val owner = transfer ?: this
            val aggregate = transfer?.latestAggregate ?: TransferNotificationAggregate.from(downloads)
            if (status == null && transfer == null && aggregate.pendingCount == 0) {
                manager.cancel(id)
                return
            }
            val notification = owner.aggregateNotification(aggregate, foreground = transfer != null)
            if (starting) {
                ServiceCompat.startForeground(service, id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            } else {
                manager.notify(id, notification)
            }
        }
    }

    internal fun leaveForeground(service: Service) {
        synchronized(notificationGuard) {
            ServiceCompat.stopForeground(service, if (panel == null) ServiceCompat.STOP_FOREGROUND_REMOVE
                else ServiceCompat.STOP_FOREGROUND_DETACH)
        }
    }

    fun showControlFeedback(message: String, downloads: List<Download>) {
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return
        synchronized(notificationGuard) {
            controlFeedback = message to (SystemClock.elapsedRealtime() + 10_000L)
            try {
                manager.notify(
                    TransferNotificationChannelSpec.ONGOING_NOTIFICATION_ID,
                    aggregateNotification(TransferNotificationAggregate.from(downloads), foreground = serviceAlive),
                )
            } catch (_: SecurityException) {
            }
        }
    }

    fun channelSpec(): TransferNotificationChannelSpec = TransferNotificationChannelSpec.create(
        name = appContext.getString(R.string.transfer_notification_channel_name),
        description = appContext.getString(R.string.transfer_notification_channel_description),
    )

    fun ensureChannel() {
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return
        val spec = channelSpec()
        val channel = NotificationChannel(spec.id, spec.name, spec.importance).apply {
            description = spec.description
            setShowBadge(spec.showBadge)
            enableLights(false)
            enableVibration(spec.enableVibration)
            if (!spec.enableVibration) {
                vibrationPattern = null
            }
            if (!spec.enableSound) {
                setSound(null, null)
            }
        }
        manager.createNotificationChannel(channel)
    }

    /** Reconcile a previous process's notification without creating per-download entries. */
    fun clearOrphanSummary(downloads: List<Download>): Unit = synchronized(notificationGuard) {
        if (transfer != null) return
        if (downloads.any { it.state == DownloadState.CONNECTING || it.state == DownloadState.DOWNLOADING }) return
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return
        try {
            cancelLegacyNotifications(manager, downloads)
            val aggregate = TransferNotificationAggregate.from(downloads, bytesPerSecond = 0L)
            if (aggregate.pendingCount > 0 || panel != null) {
                ensureChannel()
                manager.notify(TransferNotificationChannelSpec.ONGOING_NOTIFICATION_ID, aggregateNotification(aggregate, foreground = false))
            } else {
                manager.cancel(TransferNotificationChannelSpec.ONGOING_NOTIFICATION_ID)
            }
        } catch (_: SecurityException) {
        }
    }

    private fun ensureAlertChannel(manager: NotificationManager) {
        val spec = TransferAlertChannelSpec.create(
            name = appContext.getString(R.string.transfer_alert_channel_name),
            description = appContext.getString(R.string.transfer_alert_channel_description),
        )
        manager.createNotificationChannel(
            NotificationChannel(spec.id, spec.name, spec.importance).apply {
                description = spec.description
                setShowBadge(true)
                enableLights(true)
                enableVibration(true)
            },
        )
    }

    internal fun ongoingTransferNotification(aggregate: TransferNotificationAggregate? = null): Notification =
        aggregateNotification(aggregate, foreground = true)

    fun refreshPrivacy() = synchronized(notificationGuard) {
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return@synchronized
        if (com.espitman.sdm.data.AppLock.hidden(appContext)) {
            manager.cancel(COMPLETION_NOTIFICATION_ID)
            manager.cancel(STALL_NOTIFICATION_ID)
        }
        val id = TransferNotificationChannelSpec.ONGOING_NOTIFICATION_ID
        if (manager.activeNotifications.any { it.id == id }) {
            val rows = com.espitman.sdm.data.AppRepositories.downloads(appContext).downloads.value
            manager.notify(id, aggregateNotification(TransferNotificationAggregate.from(rows, 0L), transfer != null))
        }
    }

    private fun aggregateNotification(
        aggregate: TransferNotificationAggregate?,
        foreground: Boolean,
        alert: Boolean = false,
    ): Notification {
        val web = panel
        val onlyPanel = web != null && !foreground && aggregate?.pendingCount == 0 && completedSinceStart == 0
        val feedback = controlFeedback?.takeIf { SystemClock.elapsedRealtime() < it.second }?.first
        val summary = feedback
            ?: compactNotificationText(aggregate, completedSinceStart, stalledIds.size)
        val appName = appContext.getString(R.string.app_name)
        val builder = NotificationCompat.Builder(
            appContext,
            if (alert) TransferAlertChannelSpec.ID else if (onlyPanel) "sdm_web" else channelSpec().id,
        )
            .setSmallIcon(R.drawable.ic_transfer_status)
            .setColor(0xFFFFDA49.toInt())
            .setContentTitle(if (onlyPanel) web?.title else appName)
            .setContentText(if (onlyPanel) web?.notice else summary)
            .setContentIntent(listPendingIntent())
            .setOngoing(foreground || web != null)
            .setSilent(!alert)
            .setOnlyAlertOnce(!alert)
            .setCategory(if (aggregate?.visibleProgress == null) NotificationCompat.CATEGORY_STATUS else NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (com.espitman.sdm.data.AppLock.hidden(appContext)) {
            return builder.setContentTitle(appName).setContentText("Open SDM for details")
                .setVisibility(NotificationCompat.VISIBILITY_SECRET).build()
        }
        if (web != null && !onlyPanel) builder.setSubText(web.title.removePrefix("SDM "))
        val actions = notificationActions(aggregate, web)
        if (aggregate != null && aggregate.activeCount > 0) {
            val notice = listOfNotNull(
                feedback,
                web?.notice,
                completedSinceStart.takeIf { it > 0 }?.let { "$it completed" },
                stalledIds.size.takeIf { it > 0 }?.let { "$it stalled" },
            ).joinToString(" · ")
            // The custom layouts own the progress bar and action row, avoiding duplicate system controls.
            val expanded = transferView(aggregate, expanded = true, notice)
            bindActions(expanded, actions)
            builder.setStyle(NotificationCompat.DecoratedCustomViewStyle())
                .setCustomContentView(transferView(aggregate, expanded = false, notice))
                .setCustomBigContentView(expanded)
        } else if (actions.isNotEmpty()) {
            val expanded = RemoteViews(appContext.packageName, R.layout.notification_transfer).apply {
                setTextViewText(R.id.transfer_active, if (onlyPanel) web?.title else summary)
                setViewVisibility(R.id.transfer_secondary, View.GONE)
                setViewVisibility(R.id.transfer_percent, View.GONE)
                setViewVisibility(R.id.transfer_bar, View.GONE)
                setViewVisibility(R.id.transfer_details, View.GONE)
                setViewVisibility(R.id.transfer_notice, if (web?.notice.isNullOrBlank()) View.GONE else View.VISIBLE)
                setTextViewText(R.id.transfer_notice, web?.notice)
            }
            bindActions(expanded, actions)
            builder.setStyle(NotificationCompat.DecoratedCustomViewStyle()).setCustomBigContentView(expanded)
        }
        return builder.build()
    }

    private fun transferView(data: TransferNotificationAggregate, expanded: Boolean, notice: String) =
        RemoteViews(appContext.packageName, R.layout.notification_transfer).apply {
            val progress = data.progress
            val counts = buildList {
                if (data.queuedCount > 0) add("${data.queuedCount} queued")
                if (data.pausedCount > 0) add("${data.pausedCount} paused")
            }.joinToString(" · ")
            setTextViewText(R.id.transfer_active, "${data.activeCount} active")
            setTextViewText(R.id.transfer_secondary, if (expanded) counts else data.speedText)
            setTextViewText(R.id.transfer_percent, if (progress.indeterminate) "" else "${progress.percent}%")
            setProgressBar(R.id.transfer_bar, progress.max, progress.percent, progress.indeterminate)
            setViewVisibility(R.id.transfer_details, if (expanded) View.VISIBLE else View.GONE)
            setTextViewText(R.id.transfer_volume, progress.text.replace(".00 ", " "))
            val eta = data.etaSeconds?.let { " · ${formatEta(it)} left" }.orEmpty()
            setTextViewText(R.id.transfer_rate, data.speedText + eta)
            setViewVisibility(R.id.transfer_notice, if (expanded && notice.isNotBlank()) View.VISIBLE else View.GONE)
            setTextViewText(R.id.transfer_notice, notice)
        }

    fun tryEnterForeground(service: Service): Boolean {
        return try {
            ensureChannel()
            synchronized(notificationGuard) {
                if (serviceAlive) return true
                ServiceCompat.startForeground(
                    service,
                    TransferNotificationChannelSpec.ONGOING_NOTIFICATION_ID,
                    ongoingTransferNotification(latestAggregate),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
                serviceAlive = true
                transfer = this
            }
            true
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    fun updateActiveTransfers(downloads: List<Download>, settings: SdmSettings, nowElapsedMs: Long) {
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return
        synchronized(notificationGuard) {
            if (serviceTornDown) return
            try {
                cancelLegacyNotifications(manager, downloads)
                val change = observeAlertPlans(downloads, settings, nowElapsedMs)
                val aggregate = currentAggregate(downloads, nowElapsedMs)
                val expired = controlFeedback?.second?.let { nowElapsedMs >= it } == true
                if (expired) controlFeedback = null
                if (!updates.shouldPost(aggregate, nowElapsedMs, force = change.changed || expired)) return
                if (change.shouldAlert) ensureAlertChannel(manager)
                manager.notify(
                    TransferNotificationChannelSpec.ONGOING_NOTIFICATION_ID,
                    aggregateNotification(aggregate, foreground = serviceAlive, alert = change.shouldAlert),
                )
            } catch (_: SecurityException) {
            }
        }
    }

    private data class AlertChange(val changed: Boolean, val shouldAlert: Boolean)

    private fun observeAlertPlans(
        downloads: List<Download>,
        settings: SdmSettings,
        nowElapsedMs: Long,
    ): AlertChange {
        val completionPlan = completionAlerts.observe(downloads, settings.downloadComplete)
        val stallPlan = stallAlerts.observe(downloads, settings.speedAlerts, nowElapsedMs)
        completedSinceStart += completionPlan.toPost.size
        stalledIds.removeAll(stallPlan.idsToCancel)
        stalledIds.addAll(stallPlan.toPost.map { it.id })
        val shouldAlert = completionPlan.toPost.isNotEmpty() || stallPlan.toPost.isNotEmpty()
        return AlertChange(shouldAlert || stallPlan.idsToCancel.isNotEmpty(), shouldAlert)
    }

    fun onServiceTeardown(downloads: List<Download>, settings: SdmSettings) {
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return
        synchronized(notificationGuard) {
            serviceTornDown = true
            serviceAlive = false
            if (transfer === this) transfer = null
            completedSinceStart += completionAlerts.observe(downloads, settings.downloadComplete).toPost.size
            try {
                cancelLegacyNotifications(manager, downloads)
                val aggregate = TransferNotificationAggregate.from(downloads, bytesPerSecond = 0L)
                when {
                    aggregate.pendingCount > 0 -> manager.notify(
                        TransferNotificationChannelSpec.ONGOING_NOTIFICATION_ID,
                        aggregateNotification(aggregate, foreground = false),
                    )
                    panel != null -> {
                        val alert = settings.downloadComplete && completedSinceStart > 0
                        if (alert) ensureAlertChannel(manager)
                        else completedSinceStart = 0
                        manager.notify(TransferNotificationChannelSpec.ONGOING_NOTIFICATION_ID,
                            aggregateNotification(aggregate, foreground = false, alert = alert))
                    }
                    settings.downloadComplete && completedSinceStart > 0 -> {
                        ensureAlertChannel(manager)
                        manager.cancel(TransferNotificationChannelSpec.ONGOING_NOTIFICATION_ID)
                        manager.notify(
                            TransferNotificationChannelSpec.ONGOING_NOTIFICATION_ID,
                            completionNotification(completedSinceStart),
                        )
                    }
                    else -> manager.cancel(TransferNotificationChannelSpec.ONGOING_NOTIFICATION_ID)
                }
            } catch (_: SecurityException) {
            }
        }
    }

    private fun cancelLegacyNotifications(manager: NotificationManager, downloads: List<Download>) {
        if (legacyCleaned) return
        val legacy = manager.activeNotifications
            .filter { it.id == CHILD_NOTIFICATION_ID || it.id == COMPLETION_NOTIFICATION_ID || it.id == STALL_NOTIFICATION_ID }
        legacy.forEach { item ->
            if (item.tag == null) manager.cancel(item.id) else manager.cancel(item.tag, item.id)
        }
        downloads.forEach { download ->
            manager.cancel(download.id, CHILD_NOTIFICATION_ID)
            manager.cancel(download.id, COMPLETION_NOTIFICATION_ID)
            manager.cancel(download.id, STALL_NOTIFICATION_ID)
        }
        legacyCleaned = true
    }

    private fun completionNotification(count: Int): Notification =
        NotificationCompat.Builder(appContext, TransferAlertChannelSpec.ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(appContext.getString(R.string.app_name))
            .setContentText(if (com.espitman.sdm.data.AppLock.hidden(appContext)) "Open SDM for details" else if (count == 1) "1 download completed" else "$count downloads completed")
            .setContentIntent(listPendingIntent())
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setOngoing(false)
            .build()

    private fun compactNotificationText(
        aggregate: TransferNotificationAggregate?,
        completedSinceStart: Int,
        stalledCount: Int,
    ): String = when {
        aggregate == null -> "Preparing downloads"
        aggregate.pendingCount == 0 && completedSinceStart > 0 -> "$completedSinceStart completed"
        aggregate.pendingCount == 0 -> "Finishing downloads"
        else -> aggregate.compactText(completedSinceStart, stalledCount)
    }

    private fun currentAggregate(downloads: List<Download>, nowElapsedMs: Long): TransferNotificationAggregate {
        val bytesPerSecond = speedTracker.aggregateBytesPerSecond(downloads, nowElapsedMs)
        return TransferNotificationAggregate.from(downloads, bytesPerSecond).also { latestAggregate = it }
    }

    private fun bindActions(view: RemoteViews, actions: List<Pair<String, PendingIntent>>) {
        val ids = intArrayOf(R.id.transfer_action_0, R.id.transfer_action_1, R.id.transfer_action_2)
        view.setViewVisibility(R.id.transfer_actions, if (actions.isEmpty()) View.GONE else View.VISIBLE)
        // Use the leading slot for a single action and both edges for a pair.
        val slots = when (actions.size) {
            2 -> listOf(actions.first(), null, actions.last())
            else -> actions
        }
        ids.forEachIndexed { index, id ->
            val action = slots.getOrNull(index)
            view.setViewVisibility(id, if (action == null) View.GONE else View.VISIBLE)
            view.setTextViewText(id, action?.first)
            view.setOnClickPendingIntent(id, action?.second)
        }
    }

    internal fun notificationActions(aggregate: TransferNotificationAggregate?, web: PanelStatus?) = buildList {
        for (kind in aggregate?.let(TransferNotificationActions::forAggregate).orEmpty()) {
            val action = TransferNotificationActions.serviceAction(kind)
            val identity = TransferNotificationPendingIntentSpec.identity(
                DownloadTransferCommand.BULK_TARGET_ID,
                action,
            ) ?: continue
            val intent = DownloadTransferService.controlIntent(appContext, identity.downloadId, action) ?: continue
            val pendingIntent = bulkActionPendingIntent(identity.requestCode, intent)
            add(TransferNotificationActions.label(kind) to pendingIntent)
        }
        if (web != null) add("Stop panel" to web.stop)
    }

    private fun bulkActionPendingIntent(requestCode: Int, intent: Intent): PendingIntent {
        val flags = TransferNotificationPendingIntentSpec.flags()
        return if (TransferNotificationPendingIntentSpec.usesForegroundServicePendingIntent(Build.VERSION.SDK_INT)) {
            PendingIntent.getForegroundService(appContext, requestCode, intent, flags)
        } else {
            PendingIntent.getService(appContext, requestCode, intent, flags)
        }
    }

    private fun listPendingIntent(): PendingIntent {
        val intent = Intent(appContext, MainActivity::class.java).apply {
            action = ACTION_OPEN_DOWNLOADS
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            appContext,
            TransferNotificationChannelSpec.ONGOING_NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    internal data class PanelStatus(val title: String, val notice: String?, val stop: PendingIntent)

    // Both foreground services own the same Android notification ID. Serialize updates
    // so a panel request cannot overwrite a concurrent progress or teardown update.
    companion object {
        private val notificationGuard = Any()
        private var panel: PanelStatus? = null
        private var transfer: TransferNotificationCoordinator? = null
        const val GROUP_KEY = TransferNotificationChannelSpec.ID
        const val CHILD_NOTIFICATION_ID = 1002
        const val COMPLETION_NOTIFICATION_ID = 1003
        const val STALL_NOTIFICATION_ID = 1004
        const val ACTION_OPEN_DOWNLOAD = "com.espitman.sdm.action.OPEN_DOWNLOAD"
        const val ACTION_OPEN_DOWNLOADS = "com.espitman.sdm.action.OPEN_DOWNLOADS"
        const val EXTRA_DOWNLOAD_ID = "com.espitman.sdm.extra.DOWNLOAD_ID"
    }
}
