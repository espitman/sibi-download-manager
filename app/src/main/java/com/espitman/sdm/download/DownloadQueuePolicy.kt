package com.espitman.sdm.download

import com.espitman.sdm.domain.Download
import com.espitman.sdm.domain.DownloadQueueOrder
import com.espitman.sdm.domain.DownloadState

object DownloadQueuePolicy {
    val OCCUPYING_STATES = setOf(DownloadState.CONNECTING, DownloadState.DOWNLOADING)

    fun occupyingIds(
        downloads: List<Download>,
        extraOccupiedIds: Set<String> = emptySet(),
    ): Set<String> {
        val byId = downloads.associateBy { it.id }
        return buildSet {
            downloads.forEach { download ->
                if (download.state in OCCUPYING_STATES) add(download.id)
            }
            extraOccupiedIds.forEach { id ->
                val state = byId[id]?.state ?: return@forEach
                if (state == DownloadState.QUEUED || state in OCCUPYING_STATES) add(id)
            }
        }
    }

    fun readyToStart(download: Download, nowEpochMillis: Long): Boolean =
        download.state == DownloadState.QUEUED && download.schedule?.isOpen(nowEpochMillis) != false

    fun select(
        downloads: List<Download>,
        maxConcurrent: Int,
        extraOccupiedIds: Set<String> = emptySet(),
        excludeIds: Set<String> = emptySet(),
        nowEpochMillis: Long = System.currentTimeMillis(),
    ): List<Download> {
        val limit = maxConcurrent.coerceAtLeast(0)
        val occupying = occupyingIds(downloads, extraOccupiedIds)
        if (limit == 0) return emptyList()
        val busy = downloads.filter { it.id in occupying }
        var freeSlots = (limit - busy.count { it.publication == null }).coerceAtLeast(0)
        val copying = busy.mapNotNull { item ->
            item.destinationTreeUri?.takeIf { item.publication != null }?.let(CopyLanes::key)
        }.toMutableSet()
        return downloads.asSequence()
            .filter { readyToStart(it, nowEpochMillis) && it.id !in occupying && it.id !in excludeIds }
            .sortedWith(queueOrder)
            .filter { candidate ->
                val tree = candidate.destinationTreeUri
                when {
                    candidate.publication != null && tree != null -> copying.add(CopyLanes.key(tree))
                    freeSlots <= 0 -> false
                    else -> { freeSlots--; true }
                }
            }.toList()
    }

    val queueOrder: Comparator<Download> = DownloadQueueOrder.comparator
}
