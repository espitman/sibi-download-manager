package com.espitman.sdm.domain

import java.security.MessageDigest

// Keep the submitted URL comparable after a redirect without retaining another signed URL.
internal const val SESSION_ONLY = "scoped"

internal fun sourceKey(url: String): String =
    MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") {
        (it.toInt() and 255).toString(16).padStart(2, '0')
    }

internal data class HistoryMatch(val id: String, val state: DownloadState) {
    val label get() = state.name.lowercase().replaceFirstChar { it.uppercase() }
}

/** Read-only. A missing or expired browser grant never makes a scoped record public. */
internal fun matchDownloadHistory(
    urls: List<String>,
    records: List<Download>,
    scoped: Boolean,
    hasSession: (String) -> Boolean,
): Map<String, List<HistoryMatch>> {
    if (scoped || urls.isEmpty()) return emptyMap()
    val originals = urls.distinct().associateBy(::sourceKey)
    val exact = originals.values.toSet()
    val matches = mutableMapOf<String, MutableList<HistoryMatch>>()
    for (record in records) {
        if (record.isTorrent || record.sourceKey == SESSION_ONLY) continue
        val candidates = setOfNotNull(record.url.takeIf { it in exact }, originals[record.sourceKey])
        if (candidates.isEmpty() || hasSession(record.id)) continue
        for (url in candidates) {
            matches.getOrPut(url) { mutableListOf() }.add(HistoryMatch(record.id, record.state))
        }
    }
    return matches
}

internal fun List<HistoryMatch>.historyLabel() =
    if (isEmpty()) "" else joinToString(prefix = "In history · ") { it.label }

internal fun requiresCopyDecision(history: List<HistoryMatch>, approved: Set<String>): Boolean =
    history.any { it.id !in approved }
