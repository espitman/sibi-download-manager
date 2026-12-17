package com.espitman.sdm.download

import com.espitman.sdm.domain.Download
import com.espitman.sdm.domain.DownloadState
import com.espitman.sdm.domain.SESSION_ONLY
import com.espitman.sdm.network.BrowserRequestContextRegistry
import com.espitman.sdm.network.DownloadMetadata
import com.espitman.sdm.network.DownloadMetadataResult
import com.espitman.sdm.network.DownloadMetadataRetriever
import com.espitman.sdm.storage.CompletedFileProbe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal enum class FileEvidence {
    ReferenceHash, NameAndSize
}

internal data class SimilarFile(val id: String, val name: String, val evidence: FileEvidence, val readable: Boolean) {
    val label: String get() {
        val reason = when (evidence) {
            FileEvidence.ReferenceHash -> "Matching SHA-256"
            FileEvidence.NameAndSize -> "Possible match · same name and size"
        }
        return if (readable) "$reason · $name" else "$reason in history · file unavailable"
    }
}

/** Server digests are evidence, not proof of local contents. Never skip or replace a file here. */
internal fun similarFile(
    metadata: DownloadMetadata,
    records: List<Download>,
    probe: CompletedFileProbe,
    hasSession: (String) -> Boolean = { BrowserRequestContextRegistry.get(it) != null },
): SimilarFile? {
    var best: SimilarFile? = null
    for (record in records) {
        if (record.state != DownloadState.COMPLETED || record.isTorrent || record.sourceKey == SESSION_ONLY) continue
        val size = record.totalBytes ?: record.downloadedBytes
        if (metadata.contentLength != null && metadata.contentLength != size) continue
        val evidence = when {
            metadata.referenceSha256 != null && record.referenceSha256 != null -> {
                if (metadata.referenceSha256 != record.referenceSha256) continue
                FileEvidence.ReferenceHash
            }
            metadata.contentLength != null && metadata.suggestedFilename.equals(record.fileName, ignoreCase = true) ->
                FileEvidence.NameAndSize
            else -> continue
        }
        if (hasSession(record.id)) continue
        val readable = try {
            record.destinationPath?.takeIf { it.isNotBlank() }?.let(probe::isReadableDocument) == true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        val match = SimilarFile(record.id, record.fileName, evidence, readable)
        if (readable && evidence == FileEvidence.ReferenceHash) return match
        if (best == null || (readable && !best.readable) ||
            (readable == best.readable && evidence == FileEvidence.ReferenceHash)) best = match
    }
    return best
}

internal data class SimilarityReview(val url: String, val match: SimilarFile?, val message: String?)

internal suspend fun reviewSimilarFiles(
    urls: List<String>, records: List<Download>, retriever: DownloadMetadataRetriever, probe: CompletedFileProbe,
): List<SimilarityReview> = coroutineScope {
    val slots = Semaphore(4)
    urls.mapIndexed { index, url ->
        async {
            slots.withPermit {
                var match: SimilarFile? = null
                val label = try {
                    when (val result = retriever.retrieve(url)) {
                        is DownloadMetadataResult.Success -> similarFile(result.metadata, records, probe).also { match = it }?.label
                        is DownloadMetadataResult.Failure -> "Could not check this link"
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    "Could not check this link"
                }
                SimilarityReview(url, match, if (label != null && urls.size > 1) "Link ${index + 1} · $label" else label)
            }
        }
    }.awaitAll()
}
