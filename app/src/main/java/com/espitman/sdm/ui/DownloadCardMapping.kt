package com.espitman.sdm.ui

import com.espitman.sdm.domain.Download
import com.espitman.sdm.domain.DownloadState
import com.espitman.sdm.download.DownloadQueuePolicy
import com.espitman.sdm.domain.PublicationPhase
import java.util.Locale

internal enum class DownloadCategory(val label: String) {
    All("All"),
    Queued("Queue"),
    Active("Active"),
    Completed("Completed"),
}

internal val downloadStatusCategories: List<DownloadCategory> =
    DownloadCategory.entries.filter { it != DownloadCategory.All }

internal data class DownloadCardModel(
    val id: String,
    val type: String,
    val name: String,
    val size: String,
    val progress: Float,
    val metadataValue: String,
    val progressLabel: String,
    val trailing: String,
    val category: DownloadCategory,
    val showPlayAction: Boolean,
    val isQueued: Boolean,
    val readyToStart: Boolean,
    val speedLimitBytesPerSecond: Long? = null,
)

internal fun mapDownloadToCard(
    download: Download,
    nowEpochMillis: Long,
    recentBytesPerSecond: Long = 0L,
    retrySettings: com.espitman.sdm.domain.AutomaticRetrySettings? = null,
    copyPercent: Int? = null,
): DownloadCardModel {
    val retryAt = retrySettings?.dueAt(download)
    val metrics = calculateDownloadProgressMetrics(download, nowEpochMillis, recentBytesPerSecond)
    val category = when (download.state) {
        DownloadState.CONNECTING, DownloadState.DOWNLOADING -> DownloadCategory.Active
        DownloadState.COMPLETED -> DownloadCategory.Completed
        else -> DownloadCategory.Queued
    }
    val progressLabel = "${metrics.percentLabel} · ${formatBytes(download.downloadedBytes)}"

    val metadataValue: String
    val trailing: String
    when (download.state) {
        DownloadState.QUEUED -> {
            val waitingForTime = download.schedule?.isOpen(nowEpochMillis) == false
            metadataValue = if (waitingForTime) "Scheduled" else "Queued"
            trailing = if (waitingForTime) scheduleSummary(download.schedule, nowEpochMillis) else "Wi-Fi only"
        }
        DownloadState.CONNECTING -> {
            metadataValue = "Connecting…"
            trailing = "Calculating…"
        }
        DownloadState.DOWNLOADING -> {
            if (copyPercent != null) {
                metadataValue = "Download received"
                trailing = "Copying · $copyPercent%"
            } else if (download.finalizingFile()) {
                metadataValue = "Download received"
                trailing = "Finalizing file…"
            } else {
                metadataValue = formatCardSpeed(metrics.bytesPerSecond)
                    .takeUnless { it == "—" }
                    ?: "Calculating…"
                trailing = formatClockEta(metrics.etaSeconds)
            }
        }
        DownloadState.PAUSED -> {
            metadataValue = when (download.pauseCause) {
                com.espitman.sdm.domain.DownloadPauseCause.SCHEDULE -> "Scheduled"
                com.espitman.sdm.domain.DownloadPauseCause.BATTERY -> "Paused · Battery"
                com.espitman.sdm.domain.DownloadPauseCause.NETWORK_POLICY -> "Paused · Network"
                else -> "Paused"
            }
            trailing = if (download.pauseCause == com.espitman.sdm.domain.DownloadPauseCause.SCHEDULE)
                scheduleSummary(download.schedule, nowEpochMillis) else "Paused"
        }
        DownloadState.COMPLETED -> {
            metadataValue = "Completed"
            trailing = "Completed"
        }
        DownloadState.FAILED -> {
            metadataValue = if(retryAt != null) "Retry ${download.automaticRetryCount + 1}/${retrySettings.maxRetries}" else "Error · ${failedDownloadCardLabel(download.error)}"
            trailing = if(retryAt != null) automaticRetryLabel(retryAt, nowEpochMillis) else if (com.espitman.sdm.domain.DownloadFailure.classify(download.error) == com.espitman.sdm.domain.DownloadFailure.BROWSER_SESSION_EXPIRED) "Sign in again" else "Retry"
        }
        DownloadState.CANCELLED -> {
            metadataValue = "Cancelled"
            trailing = "Cancelled"
        }
    }

    val phase = publicationLabel(download, copyPercent)
    return DownloadCardModel(
        id = download.id,
        type = if (download.isTorrent) "TOR" else download.fileName.substringAfterLast('.', "FILE").uppercase().take(5),
        name = download.fileName,
        size = download.totalBytes?.let(::formatBytes) ?: "Unknown size",
        progress = metrics.fraction ?: 0f,
        metadataValue = if (phase != null) "Download received" else if (download.isTorrent) "TORRENT · $metadataValue" else metadataValue,
        progressLabel = when (download.state) {
            DownloadState.QUEUED -> if (download.schedule?.isOpen(nowEpochMillis) == false) "Waiting for schedule" else "Next in queue"
            else -> progressLabel
        },
        trailing = phase ?: trailing,
        category = category,
        showPlayAction = retryAt == null && (download.schedule?.isOpen(nowEpochMillis) != false) && download.state in setOf(
            DownloadState.QUEUED,
            DownloadState.PAUSED,
            DownloadState.FAILED,
            DownloadState.CANCELLED,
        ),
        isQueued = download.state == DownloadState.QUEUED,
        readyToStart = DownloadQueuePolicy.readyToStart(download, nowEpochMillis),
        speedLimitBytesPerSecond = download.speedLimitBytesPerSecond,
    )
}

internal fun filterDownloadCards(
    cards: List<DownloadCardModel>,
    category: DownloadCategory,
    query: String,
): List<DownloadCardModel> {
    val matches = cards.filter { card ->
        matchesDownloadCategory(card, category) && (query.isEmpty() || card.name.contains(query, ignoreCase = true))
    }
    return if (category == DownloadCategory.Queued) matches.sortedBy { it.readyToStart } else matches
}

internal fun orderDownloadCards(cards: List<DownloadCardModel>): List<DownloadCardModel> =
    cards.filter { it.category != DownloadCategory.Completed } +
        cards.filter { it.category == DownloadCategory.Completed }

internal fun canReorderDownloadCard(
    card: DownloadCardModel,
    category: DownloadCategory,
    query: String,
    selectionMode: Boolean,
    reorderMode: Boolean,
): Boolean = reorderMode && !selectionMode && query.isBlank() &&
    card.category == DownloadCategory.Queued && matchesDownloadCategory(card, category)

internal fun matchesDownloadCategory(
    card: DownloadCardModel,
    category: DownloadCategory,
): Boolean = when (category) {
    DownloadCategory.All -> true
    DownloadCategory.Queued -> card.category == DownloadCategory.Active || card.readyToStart
    else -> card.category == category
}

internal fun downloadTabCounts(cards: List<DownloadCardModel>): Map<DownloadCategory, Int> {
    return buildMap {
        put(DownloadCategory.All, cards.size)
        downloadStatusCategories.forEach { category ->
            put(category, cards.count { matchesDownloadCategory(it, category) })
        }
    }
}

internal fun downloadTabTitle(category: DownloadCategory, count: Int): String =
    "${category.label} $count"

internal fun emptyDownloadsTitle(category: DownloadCategory): String = when (category) {
    DownloadCategory.All -> "No downloads"
    DownloadCategory.Completed -> "No completed downloads"
    else -> "No ${category.label.lowercase()} downloads"
}

internal fun emptyDownloadsDescription(category: DownloadCategory): String =
    when (category) {
        DownloadCategory.All -> "Downloads you add will appear here."
        DownloadCategory.Queued -> "Running downloads and those waiting for a slot will appear here."
        DownloadCategory.Active -> "Downloads in progress will appear here."
        DownloadCategory.Completed -> "Finished files will appear here."
    }

internal fun formatClockEta(seconds: Long?): String {
    if (seconds == null || seconds < 0L) return "Calculating…"
    val hours = seconds / 3600L
    val minutes = (seconds % 3600L) / 60L
    val remainingSeconds = seconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%02d:%02d:%02d left", hours, minutes, remainingSeconds)
    } else {
        String.format(Locale.US, "%02d:%02d left", minutes, remainingSeconds)
    }
}

internal fun formatCardSpeed(bytesPerSecond: Long): String {
    if (bytesPerSecond <= 0L) return "—"
    return decimalSpeedDisplay(bytesPerSecond).formatted
}

internal fun automaticRetryLabel(retryAt: Long, now: Long): String {
    val seconds = ((retryAt - now).coerceAtLeast(0L) + 999L) / 1_000L
    return if(seconds == 0L) "Waiting to retry" else "Retry in ${seconds}s"
}

internal fun Download.finalizingFile() = state == DownloadState.DOWNLOADING &&
    downloadedBytes > 0 && downloadedBytes == totalBytes && !isTorrent && !destinationTreeUri.isNullOrBlank()

internal fun publicationLabel(download: Download, percent: Int?): String? {
    val active = download.state == DownloadState.DOWNLOADING
    if (download.state == DownloadState.CANCELLED) return null
    return when (download.publication?.phase) {
        null -> null
        PublicationPhase.RECEIVED -> "Ready to save"
        PublicationPhase.USB_ACCESS -> "Regrant USB folder access"
        PublicationPhase.USB_READ_ONLY -> "USB read-only · Enable writing"
        PublicationPhase.USB_SPACE -> "USB full · Free up space"
        PublicationPhase.USB_FOLDER -> "Restore USB folder"
        PublicationPhase.USB_READY -> "USB ready · Resume"
        PublicationPhase.WAITING_USB -> "Waiting for USB"
        PublicationPhase.WAITING -> "Waiting for destination"
        PublicationPhase.COPYING -> when {
            !active -> "Copy interrupted"
            percent != null -> "Copying · $percent%"
            else -> "Copying…"
        }
        PublicationPhase.VERIFYING -> if (active) "Verifying file…" else "Verification pending"
    }
}
