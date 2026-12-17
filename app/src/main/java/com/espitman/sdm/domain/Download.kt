package com.espitman.sdm.domain

import java.util.UUID

enum class DownloadState {
    QUEUED,
    CONNECTING,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED,
}

data class Download(
    val id: String = UUID.randomUUID().toString(),
    val url: String,
    val fileName: String,
    val mimeType: String? = null,
    val etag: String? = null,
    val lastModified: String? = null,
    val destinationPath: String? = null,
    val totalBytes: Long? = null,
    val downloadedBytes: Long = 0,
    val state: DownloadState = DownloadState.QUEUED,
    val error: String? = null,
    val priority: Int = 0,
    val sortOrder: Long = 0,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long = createdAtEpochMillis,
    val startedAtEpochMillis: Long? = null,
    val completedAtEpochMillis: Long? = null,
    /**
     * Resume-capability evidence from the origin server.
     * `null` means unavailable (legacy rows or unknown), `false` means the server did not
     * advertise byte ranges, and `true` means it did.
     */
    val acceptsRanges: Boolean? = null,
    /**
     * Origin-advertised SHA-256 of the complete object, normalized to 64 lowercase hex.
     * `null` means unavailable (legacy rows or no valid checksum header).
     */
    val referenceSha256: String? = null,
    /** Consecutive automatic requeues after failure; manual retry resets this to 0. */
    val automaticRetryCount: Int = 0,
    /** Stable failure timestamp for retry deadlines, independent of later edits. */
    val failedAtEpochMillis: Long? = null,
    /**
     * OpenDocumentTree URI captured at submission when the active save location is a
     * user-selected folder. `null` means the destination is an app-private file path.
     */
    val destinationTreeUri: String? = null,
    /** Stable user-facing folder label for a user-selected tree; `null` for app-private files. */
    val destinationDisplayLabel: String? = null,
    /**
     * Why a PAUSED record was paused. `null` is a manual or legacy pause.
     * Only [DownloadPauseCause.NETWORK_POLICY] is auto-requeued when transfers
     * become allowed again.
     */
    val pauseCause: DownloadPauseCause? = null,
    /** Optional user-selected time window; null means the download can run at any time. */
    val schedule: DownloadSchedule? = null,
    val speedLimitBytesPerSecond: Long? = null,
    /** Selected provider directory within destinationTreeUri; null means the granted root. */
    val destinationParentDocumentUri: String? = null,
    val sourceKey: String? = null,
    val publication: Publication? = null,
) {
    val isTorrent: Boolean get() = url.startsWith("magnet:", ignoreCase = true)

    init {
        require(speedLimitBytesPerSecond == null || speedLimitBytesPerSecond > 0) { "Speed limit must be positive" }
        require(id.isNotBlank()) { "Download ID cannot be blank" }
        require(url.isNotBlank()) { "Download URL cannot be blank" }
        require(DownloadUrl.validate(url) is DownloadUrlResult.Valid || com.espitman.sdm.torrent.TorrentMagnet.isValid(url)) {
            "Download URL must use HTTP, HTTPS or a valid magnet link"
        }
        require(fileName.isNotBlank()) { "Filename cannot be blank" }
        require('/' !in fileName && '\\' !in fileName) { "Filename cannot contain path separators" }
        require(mimeType == null || mimeType.isNotBlank()) { "MIME type cannot be blank" }
        require(etag == null || etag.isNotBlank()) { "ETag cannot be blank" }
        require(lastModified == null || lastModified.isNotBlank()) { "Last-Modified cannot be blank" }
        require(destinationPath == null || destinationPath.isNotBlank()) { "Destination path cannot be blank" }
        require(totalBytes == null || totalBytes >= 0) { "Total bytes cannot be negative" }
        require(downloadedBytes >= 0) { "Downloaded bytes cannot be negative" }
        require(priority >= 0) { "Priority cannot be negative" }
        require(totalBytes == null || downloadedBytes <= totalBytes) {
            "Downloaded bytes cannot exceed total bytes"
        }
        require(updatedAtEpochMillis >= createdAtEpochMillis) {
            "Updated time cannot precede creation time"
        }
        require(state != DownloadState.COMPLETED || totalBytes == null || downloadedBytes == totalBytes) {
            "A completed download must contain all known bytes"
        }
        require(state != DownloadState.FAILED || !error.isNullOrBlank()) {
            "A failed download must include an error"
        }
        require(state == DownloadState.FAILED || error == null) {
            "Only failed downloads may contain an error"
        }
        require(state != DownloadState.COMPLETED || completedAtEpochMillis != null) {
            "A completed download must include its completion time"
        }
        require(referenceSha256 == null || isNormalizedReferenceSha256(referenceSha256)) {
            "Reference SHA-256 must be 64 lowercase hexadecimal characters"
        }
        require(automaticRetryCount >= 0) { "Automatic retry count cannot be negative" }
        require(destinationTreeUri == null || destinationTreeUri.isNotBlank()) {
            "Destination tree URI cannot be blank"
        }
        require(destinationDisplayLabel == null || destinationDisplayLabel.isNotBlank()) {
            "Destination display label cannot be blank"
        }
        require(pauseCause == null || state == DownloadState.PAUSED) {
            "Only paused downloads may record a pause cause"
        }
    }
}

private fun isNormalizedReferenceSha256(value: String): Boolean {
    if (value.length != 64) return false
    return value.all { ch -> ch in '0'..'9' || ch in 'a'..'f' }
}
