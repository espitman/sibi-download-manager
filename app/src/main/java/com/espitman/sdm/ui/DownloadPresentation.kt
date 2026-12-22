package com.espitman.sdm.ui

import com.espitman.sdm.domain.AutomaticRetrySettings
import com.espitman.sdm.domain.Download
import com.espitman.sdm.domain.DownloadFailure
import com.espitman.sdm.domain.DownloadQueueOrder
import com.espitman.sdm.domain.DownloadState

internal fun orderedDownloads(records: List<Download>, category: DownloadCategory) =
    if (category == DownloadCategory.Queued) records.sortedWith(DownloadQueueOrder.comparator) else records

internal data class DownloadTabs(
    val ids: Map<DownloadCategory, List<String>>,
    val counts: Map<DownloadCategory, Int>,
)

internal fun downloadTabs(records: List<Download>, cards: List<DownloadCardModel>, query: String = ""): DownloadTabs {
    val matching = if (query.isEmpty()) cards else cards.filter { it.name.contains(query, ignoreCase = true) }
    val byId = matching.associateBy { it.id }
    val ordered = orderDownloadCards(matching)
    val ids = DownloadCategory.entries.associateWith { category ->
        val source = if (category == DownloadCategory.Queued)
            orderedDownloads(records, category).mapNotNull { byId[it.id] }
        else ordered
        filterDownloadCards(source, category, "").map { it.id }
    }
    return DownloadTabs(ids, downloadTabCounts(cards))
}

internal fun resumeBlockReason(record: Download, now: Long, allowed: Boolean): String? = when {
    downloadsSelectionResumeKind(record.state) == DownloadsSelectionResumeKind.None -> "Download is already active or complete"
    record.schedule?.isOpen(now) == false -> "Waiting for scheduled time"
    !allowed -> "Reconnect the phone to an allowed network before resuming"
    DownloadFailure.classify(record.error) == DownloadFailure.BROWSER_SESSION_EXPIRED ->
        "Sign in using the SDM Browser session before retrying this protected link"
    else -> null
}

internal data class DownloadPresentation(
    val card: DownloadCardModel,
    val status: String,
    val command: String?,
    val label: String,
    val eta: String,
    val canRefresh: Boolean,
    val movable: Boolean,
)

internal fun downloadPresentation(
    record: Download, now: Long, rate: Long, retry: AutomaticRetrySettings,
    copying: Int?, seeding: Boolean,
): DownloadPresentation {
    val card = mapDownloadToCard(record, now, rate, retry, copying)
    val pending = retry.dueAt(record)
    val metrics = calculateDownloadProgressMetrics(record, now, rate)
    val action = availableTransferAction(record, retry, now, seeding)
    val command = when (action) {
        TransferCardAction.Pause -> "pause"
        TransferCardAction.Start, TransferCardAction.Resume -> "resume"
        TransferCardAction.Retry -> "retry"
        TransferCardAction.None -> null
    }
    val label = if (seeding) "Stop seeding" else detailsPrimaryActionLabel(action)
    val status = when {
        record.publication != null && record.state != DownloadState.CANCELLED -> card.trailing
        seeding -> "Seeding"
        pending != null -> card.trailing
        copying != null || record.finalizingFile() -> card.trailing
        card.isQueued || record.state == DownloadState.PAUSED -> card.metadataValue.removePrefix("TORRENT · ")
        else -> record.state.name.lowercase().replaceFirstChar { it.uppercase() }
    }
    return DownloadPresentation(card, status, command, label,
        metrics.etaSeconds?.let { formatClockEta(it).removeSuffix(" left") } ?: "—",
        com.espitman.sdm.domain.DownloadLinkRefresh.eligible(record),
        canReorderDownload(record))
}

internal data class DownloadSelectionPresentation(
    val action: String, val ids: List<String>, val refresh: Boolean, val top: Boolean,
    val completed: Int, val incomplete: Int,
)

internal fun downloadSelectionPresentation(
    records: List<Download>, ids: Set<String>, retry: AutomaticRetrySettings, now: Long, seeding: Set<String>,
): DownloadSelectionPresentation {
    val selected = records.filter { it.id in ids }
    val pauses = (downloadsSelectionPauseIds(selected, ids, retry) + seeding.intersect(ids)).distinct()
    val targets = downloadsSelectionDeleteTargets(selected, ids)
    val resume = selected.filter { downloadsSelectionResumeKind(it.state) != DownloadsSelectionResumeKind.None &&
        it.schedule?.isOpen(now) != false }.map { it.id }
    return DownloadSelectionPresentation(
        if (pauses.isNotEmpty()) "pause" else "resume", pauses.ifEmpty { resume },
        selected.isNotEmpty() && selected.all { it.publication == null && !it.isTorrent && it.state != DownloadState.COMPLETED },
        targets.incompleteIds.isNotEmpty(), targets.completedIds.size, targets.incompleteIds.size,
    )
}

internal fun torrentFilePercent(state: DownloadState, selected: Boolean, size: Long, bytes: Long?): Double? =
    when {
        state == DownloadState.COMPLETED && selected -> 100.0
        bytes == null -> null
        size == 0L -> 100.0
        else -> (bytes * 100.0 / size).coerceIn(0.0, 100.0)
    }

internal fun availableTransferAction(record: Download, retry: AutomaticRetrySettings, now: Long, seeding: Boolean) = when {
    seeding || retry.dueAt(record) != null -> TransferCardAction.Pause
    record.schedule?.isOpen(now) == false && !downloadsSelectionPauseEligible(record.state) -> TransferCardAction.None
    else -> transferCardAction(record.state)
}

internal fun canReorderDownload(record: Download) = record.state != DownloadState.COMPLETED
