package com.espitman.sdm.domain

/** One result per line so web responses can retain their original line numbers. */
internal data class DownloadLinkInput(val url: String?, val duplicate: Boolean)

internal fun classifyDownloadLinks(lines: List<String>): List<DownloadLinkInput> {
    val seen = hashSetOf<String>()
    return lines.map { raw ->
        val line = raw.trim()
        val markdownTarget = if (line.startsWith('[') && line.endsWith(')')) {
            val divider = line.lastIndexOf("](")
            if (divider > 0) line.substring(divider + 2, line.length - 1) else line
        } else line
        val candidate = markdownTarget.removeSurrounding("<", ">")
            .replace("\\&", "&")
            .replace("\\_", "_")
        // Compare validated strings verbatim. Rebuilding the query can invalidate signatures.
        val url = (DownloadUrl.validate(candidate) as? DownloadUrlResult.Valid)?.url
        DownloadLinkInput(url, url != null && !seen.add(url))
    }
}

/** One shared preview for the add sheet and the web form. Invalid lines stay editable. */
internal data class DuplicateSkipPlan(
    val keep: List<Int>,
    val skipped: Int,
    val remaining: Int,
    val invalid: Int,
) {
    val preview: String get() = "$skipped to skip · $remaining remaining · $invalid invalid"
    val summary: String get() = "$skipped skipped · $remaining remaining · $invalid invalid"
}

internal fun duplicateSkipPlan(
    entries: List<DownloadLinkInput>,
    history: Map<String, List<HistoryMatch>>,
): DuplicateSkipPlan? {
    if (entries.size < 2) return null
    val keep = entries.indices.filter { index ->
        val entry = entries[index]
        entry.url == null || (!entry.duplicate && history[entry.url].isNullOrEmpty())
    }
    val skipped = entries.size - keep.size
    if (skipped == 0) return null
    val invalid = entries.count { it.url == null }
    return DuplicateSkipPlan(keep, skipped, keep.size - invalid, invalid)
}
