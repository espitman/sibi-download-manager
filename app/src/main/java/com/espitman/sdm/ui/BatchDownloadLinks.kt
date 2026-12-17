package com.espitman.sdm.ui

import com.espitman.sdm.domain.classifyDownloadLinks
import com.espitman.sdm.download.SubmissionResult

internal data class ParsedDownloadLinks(
    val urls: List<String>,
    val invalidLines: List<String>,
    val duplicates: Int = 0,
)

/** Keep the first occurrence of each valid URL in input order. */
internal fun parseDownloadLinks(raw: String, keepDuplicates: Boolean = false): ParsedDownloadLinks {
    val lines = raw.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
    val entries = classifyDownloadLinks(lines)
    return ParsedDownloadLinks(
        urls = entries.filterNot { it.duplicate && !keepDuplicates }.mapNotNull { it.url },
        invalidLines = lines.filterIndexed { index, _ -> entries[index].url == null },
        duplicates = entries.count { it.duplicate },
    )
}

internal data class BatchSubmissionOutcome(
    val added: Int,
    val failedUrls: List<String>,
    val firstFailure: String?,
)

internal suspend fun submitDownloadLinks(
    urls: List<String>,
    onProgress: (Int, Int) -> Unit = { _, _ -> },
    submit: suspend (String) -> SubmissionResult,
): BatchSubmissionOutcome {
    var added = 0
    val failed = mutableListOf<String>()
    var firstFailure: String? = null
    urls.forEachIndexed { index, url ->
        val result = try {
            submit(url)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            SubmissionResult.Failure("Failed to submit download")
        }
        when (result) {
            is SubmissionResult.Success -> added++
            is SubmissionResult.Failure -> {
                failed += url
                if (firstFailure == null) firstFailure = result.message
            }
        }
        onProgress(index + 1, urls.size)
    }
    return BatchSubmissionOutcome(added, failed, firstFailure)
}
