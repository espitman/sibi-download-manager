package com.espitman.sdm.storage

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.espitman.sdm.data.AppRepositories
import com.espitman.sdm.data.settings.SettingsRepository
import com.espitman.sdm.domain.Download
import com.espitman.sdm.download.DownloadPartFile
import com.espitman.sdm.download.DownloadQueuePolicy
import com.espitman.sdm.download.FolderSegmentCheckpoint
import com.espitman.sdm.download.SegmentedTransferPolicy
import com.espitman.sdm.torrent.TorrentStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal data class QueueSpaceSnapshot(val count: Int, val volumes: List<QueueVolume>, val capacities: Map<String, Long?> = emptyMap())

private fun volumeKey(tree: String): String {
    val uri = Uri.parse(tree)
    if (ExternalStorageVolume.isExternalStorageAuthority(uri.authority)) {
        val document = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
        ExternalStorageVolume.volumeIdFromDocumentId(document)?.let { return it.lowercase() }
    }
    // Providers without a known physical volume must not borrow phone capacity.
    return tree
}

internal fun httpQueueFile(record: Download, connections: Int, copying: Int?): QueueFile {
    val size = record.publication?.bytes ?: record.totalBytes
    val destination = record.destinationPath?.takeIf { !DownloadDestinationRef.isContentUri(it) }?.let(::File)
    val part = destination?.takeIf { it.parentFile != null }?.let(DownloadPartFile::forDestination)
    val contiguous = part?.length() ?: 0L
    val staged = record.publication != null || copying != null || (size != null && size > 0 && (contiguous == size ||
        (destination?.length() == size && record.downloadedBytes == size)))
    if (staged) {
        val percent = copying?.coerceIn(0, 100) ?: 0
        val written = size?.let { it / 100 * percent + it % 100 * percent / 100 } ?: 0L
        return QueueFile(size, size ?: record.downloadedBytes, published = written)
    }
    val ranges = part?.let {
        FolderSegmentCheckpoint.load(it, record) ?: FolderSegmentCheckpoint.legacyRanges(it, record)
    }
    val existing = if (ranges != null) {
        // The merge output may already contain part of the verified ranges.
        val segments = FolderSegmentCheckpoint.bytes(part, ranges)
        if (segments == size && Long.MAX_VALUE - segments >= contiguous) segments + contiguous else segments
    } else contiguous
    return QueueFile(size, existing, segmented = ranges != null ||
        SegmentedTransferPolicy.plan(record, contiguous, connections) != null)
}

private fun torrentQueueFile(record: Download, store: TorrentStore): QueueFile {
    val published = if (record.destinationTreeUri == null) 0L else runCatching {
        val indexes = store.selection(record.id).published.keys
        if (indexes.isEmpty()) 0L else TorrentStore.inspect(store.metadata(record.id)).files
            .filter { it.index in indexes }.sumOf { it.size }
    }.getOrDefault(0L)
    return QueueFile(record.totalBytes, record.downloadedBytes, published = published)
}

internal suspend fun readQueueSpace(context: Context): QueueSpaceSnapshot = withContext(Dispatchers.IO) {
    val repository = AppRepositories.downloads(context)
    repository.awaitInitialized()
    val members = queueMembers(repository.downloads.value, System.currentTimeMillis())
    val settings = SettingsRepository.get(context).settings.value
    val slots = maxOf(settings.simultaneous.coerceIn(1, 10), DownloadQueuePolicy.occupyingIds(members).size)
    val probe = AndroidStorageCapacityProbe(context)
    val capacities = mutableMapOf(PHONE_VOLUME to probe.queryLocalPath(AppSpecificDownloadsDirectory.from(context)))
    fun include(tree: String) {
        capacities.getOrPut(volumeKey(tree)) { runCatching { probe.queryTree(tree) }.getOrDefault(StorageCapacity.Unknown) }
    }
    PersistableTreeUriGrants(context.contentResolver).persistedReadWriteTrees().forEach(::include)
    val copying = CopyProgress.percentages.value
    val store by lazy { TorrentStore(context) }
    val files = members.map { record ->
        val item = if (record.isTorrent) torrentQueueFile(record, store)
            else httpQueueFile(record, settings.connections, copying[record.id])
        val tree = record.destinationTreeUri ?: return@map item
        val volume = volumeKey(tree)
        include(tree)
        item.copy(volume = volume, folder = record.destinationParentDocumentUri ?: tree,
            label = record.destinationDisplayLabel?.takeIf { it.isNotBlank() } ?: "Selected folder")
    }
    val free = capacities.mapValues { it.value.availableBytes }
    val estimates = estimateQueueSpace(files, slots, free)
    val idleVolumes = capacities.keys.filter { key ->
        estimates.none { it.volume == key }
    }.map { key ->
        val label = if (key.contains("://")) com.espitman.sdm.data.savedGroupFolders(context)
            .firstOrNull { it.second == key }?.third else null
        QueueVolume(key, free[key], 0L, 0L, 0L, label?.let { listOf(it to 0L) }.orEmpty())
    }
    QueueSpaceSnapshot(files.size, estimates + idleVolumes, capacities.mapValues { it.value.totalBytes })
}
