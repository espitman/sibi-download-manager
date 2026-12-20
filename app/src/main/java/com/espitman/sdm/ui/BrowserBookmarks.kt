package com.espitman.sdm.ui

import java.net.URI

internal data class BrowserBookmark(val url: String, val title: String, val favorite: Boolean = false)

internal fun bookmarkUrl(input: String): String? {
    val value = input.trim().let { if ("://" in it) it else "https://$it" }
    val uri = runCatching { URI(value) }.getOrNull() ?: return null
    if (!isRecordableBrowserHistoryUrl(value) || uri.host.isNullOrBlank() || uri.userInfo != null) return null
    return value
}

internal fun List<BrowserBookmark>.saveBookmark(item: BrowserBookmark, previousUrl: String? = null): List<BrowserBookmark> {
    val url = bookmarkUrl(item.url) ?: return this
    val updated = item.copy(url = url, title = item.title.trim().ifBlank { browserHistoryDisplayHost(url) })
    val index = indexOfFirst { it.url == previousUrl || it.url == url }
    val remaining = filterNot { it.url == previousUrl || it.url == url }.toMutableList()
    remaining.add(index.coerceAtLeast(0), updated)
    return remaining
}
