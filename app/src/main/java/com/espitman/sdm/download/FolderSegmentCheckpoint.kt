package com.espitman.sdm.download

import com.espitman.sdm.domain.Download
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Retains verified ranges across pauses and folder migration without discarding non-contiguous bytes. */
internal object FolderSegmentCheckpoint {
    fun marker(part: File) = File(part.path + ".folder-segments")
    fun file(part: File, range: TransferByteRange) = File(part.path + ".segment-${range.start}-${range.endInclusive}")
    fun save(part: File, ranges: List<TransferByteRange>, download: Download) {
        val json = JSONObject().put("total", download.totalBytes).put("etag", download.etag ?: "")
            .put("modified", download.lastModified ?: "").put("ranges", JSONArray(ranges.map {
                JSONArray(listOf(it.start, it.endInclusive))
            }))
        val marker = marker(part)
        marker.parentFile?.mkdirs()
        val pending = File.createTempFile(marker.name, ".tmp", marker.parentFile)
        try {
            java.io.FileOutputStream(pending).use { out ->
                out.write(json.toString().toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            if (!pending.renameTo(marker)) throw java.io.IOException("Could not save segment checkpoint")
        } finally {
            pending.delete()
        }
    }
    fun load(part: File, download: Download): List<TransferByteRange>? = try {
        val json=JSONObject(marker(part).readText())
        val savedEtag = json.getString("etag")
        val sameStrongIdentity = HttpRangeResume.isStrongEtag(savedEtag) && savedEtag == download.etag
        if (json.getLong("total") != download.totalBytes || savedEtag != (download.etag ?: "") ||
            (!sameStrongIdentity && json.getString("modified") != (download.lastModified ?: ""))) null
        else {
            val array=json.getJSONArray("ranges")
            val ranges=(0 until array.length()).map { val r=array.getJSONArray(it);TransferByteRange(r.getLong(0),r.getLong(1)) }
            if (ranges.size !in 2..32 || ranges.first().start != 0L || ranges.last().endInclusive != download.totalBytes!!-1 ||
                ranges.zipWithNext().any { (a,b)->a.endInclusive+1 != b.start } ||
                ranges.any { file(part,it).length()>it.length }) null else ranges
        }
    } catch (_: Exception) { null }
    /** Older builds wrote range files before writing a checkpoint. */
    fun recoverLegacy(part: File, download: Download): List<TransferByteRange>? =
        legacyRanges(part, download)?.also { save(part, it, download) }

    fun legacyRanges(part: File, download: Download): List<TransferByteRange>? {
        if (download.downloadedBytes == 0L || part.length() > 0L || marker(part).exists()) return null
        val siblings = part.parentFile?.listFiles().orEmpty()
        val segmentFiles = siblings.filter { it.name.startsWith(part.name + ".segment-") }
        if (segmentFiles.size !in 2..SegmentedTransferPolicy.MAX_SEGMENT_COUNT) return null
        val ranges = SegmentedTransferPolicy.plan(download, 0L, segmentFiles.size) ?: return null
        if (ranges.size != segmentFiles.size || ranges.any { range ->
                val segment = file(part, range)
                !segment.isFile || segment.length() > range.length
            }
        ) return null
        return ranges
    }

    fun bytes(part: File, ranges: List<TransferByteRange>): Long = ranges.sumOf { file(part,it).length().coerceIn(0L,it.length) }
}
