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
