package com.espitman.sdm.storage

import com.espitman.sdm.domain.Download
import com.espitman.sdm.download.DownloadQueuePolicy

internal const val PHONE_VOLUME = "primary"

internal data class QueueFile(
    val size: Long?,
    val existing: Long,
    val volume: String = PHONE_VOLUME,
    val folder: String? = null,
    val label: String = "Phone",
    val segmented: Boolean = false,
    val published: Long = 0,
)

internal data class QueueVolume(
    val volume: String,
    val free: Long?,
    val temporaryPeak: Long?,
    val finalSize: Long?,
    val additionalPeak: Long?,
    val folders: List<Pair<String, Long?>>,
)

internal fun queueMembers(records: List<Download>, now: Long) = records.filter {
    it.state in DownloadQueuePolicy.OCCUPYING_STATES || DownloadQueuePolicy.readyToStart(it, now)
}

private fun List<QueueFile>.totalSize(): Long? {
    var total = 0L
    for (file in this) total = Math.addExact(total, file.size ?: return null)
    return total
}

private fun List<Long>.largestSum(slots: Int) =
    sortedDescending().take(slots).fold(0L) { total, value -> Math.addExact(total, value) }

private fun checkedBytes(block: () -> Long?): Long? = try { block() } catch (_: ArithmeticException) { null }

/**
 * Conservative peak, independent of completion order. Already occupied bytes are reflected
 * in free space. Permanent growth accumulates, but only concurrent jobs need scratch space.
 * A local rename reuses the part; a document-provider copy coexists with the staged file.
 */
internal fun estimateQueueSpace(
    files: List<QueueFile>, slots: Int, available: Map<String, Long?>,
): List<QueueVolume> {
    val parallel = slots.coerceAtLeast(1)
    val temporary = checkedBytes {
        var occupied = 0L
        val increases = files.map { file ->
            val size = file.size ?: return@checkedBytes null
            val peak = if (file.segmented) Math.multiplyExact(size, 2L) else size
            val present = file.existing.coerceIn(0, peak)
            occupied = Math.addExact(occupied, present)
            peak - present
        }
        Math.addExact(occupied, increases.largestSum(parallel))
    }
    val phoneRequired = checkedBytes {
        var lasting = 0L
        val scratch = files.map { file ->
            val size = file.size ?: return@checkedBytes null
            val local = file.volume == PHONE_VOLUME
            val copy = local && file.folder != null
            val localOutput = if (copy) StorageBytes.remaining(size, file.published) else 0L
            // Segment assembly and publishing run sequentially, so their extra files never overlap.
            val overhead = if (file.segmented) size else localOutput
            val peak = StorageBytes.remaining(Math.addExact(size, overhead), file.existing)
            val growth = if (!local) 0L else StorageBytes.remaining(
                if (copy) localOutput else size, file.existing,
            )
            lasting = Math.addExact(lasting, growth)
            StorageBytes.remaining(peak, growth)
        }
        Math.addExact(lasting, scratch.largestSum(parallel))
    }
    val groups = files.groupBy { it.volume }
    return (listOf(PHONE_VOLUME) + groups.keys).distinct().map { key ->
        val targets = groups[key].orEmpty()
        val required = if (key == PHONE_VOLUME) phoneRequired else checkedBytes {
            var bytes = 0L
            for (file in targets) {
                val size = file.size ?: return@checkedBytes null
                bytes = Math.addExact(bytes, StorageBytes.remaining(size, file.published))
            }
            bytes
        }
        QueueVolume(key, available[key], if (key == PHONE_VOLUME) temporary else 0L,
            checkedBytes { targets.totalSize() }, required,
            targets.groupBy { it.folder }.values.map { group ->
                group.first().label to checkedBytes { group.totalSize() }
            })
    }
}
