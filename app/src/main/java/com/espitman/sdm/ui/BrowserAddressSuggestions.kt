package com.espitman.sdm.ui

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.NorthWest
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.espitman.sdm.ui.theme.*

internal const val BROWSER_ADDRESS_SUGGESTION_LIMIT = 6

internal fun shouldOfferBrowserAddressSuggestions(isPrivate: Boolean, focused: Boolean): Boolean =
    focused && !isPrivate

internal fun shouldDismissBrowserAddressSuggestionsOnBack(visible: Boolean): Boolean = visible

internal fun browserAddressSuggestionDestination(entry: BrowserHistoryEntry): String = entry.url

internal fun suggestBrowserHistory(
    entries: List<BrowserHistoryEntry>,
    query: String,
    isPrivate: Boolean,
    focused: Boolean,
    limit: Int = BROWSER_ADDRESS_SUGGESTION_LIMIT,
): List<BrowserHistoryEntry> {
    if (!shouldOfferBrowserAddressSuggestions(isPrivate, focused)) return emptyList()
    if (entries.isEmpty() || limit <= 0) return emptyList()
    val needle = query.trim()
    if (needle.isEmpty()) return entries.take(limit)
    return entries
        .mapNotNull { entry ->
            val rank = browserAddressSuggestionRank(entry, needle) ?: return@mapNotNull null
            rank to entry
        }
        .sortedWith(
            compareBy<Pair<Int, BrowserHistoryEntry>> { it.first }
                .thenByDescending { it.second.visitedAt },
        )
        .map { it.second }
        .take(limit)
}

internal fun browserAddressSuggestionRank(entry: BrowserHistoryEntry, rawQuery: String): Int? {
    val query = rawQuery.trim()
    if (query.isEmpty()) return 0
    val url = entry.url
    val host = browserHistoryDisplayHost(url)
    val title = entry.title
    val urlNoScheme = url.substringAfter("://", url)
    return when {
        url.equals(query, ignoreCase = true) || urlNoScheme.equals(query, ignoreCase = true) -> 0
        host.equals(query, ignoreCase = true) || urlNoScheme.startsWith(query, ignoreCase = true) -> 1
        host.startsWith(query, ignoreCase = true) -> 2
        title.startsWith(query, ignoreCase = true) -> 3
        host.contains(query, ignoreCase = true) -> 4
        url.contains(query, ignoreCase = true) || urlNoScheme.contains(query, ignoreCase = true) -> 5
        title.contains(query, ignoreCase = true) -> 6
        else -> null
    }
}

@Composable
internal fun BrowserAddressSuggestionSurface(
    entries: List<BrowserHistoryEntry>,
    input: String, onSubmit: () -> Unit, onFill: (String) -> Unit,
    favorites: List<BrowserBookmark>, open: (String) -> Unit,
    currentPage: @Composable () -> Unit,
    searches: List<String>,
    onSearch: (String) -> Unit,
    onSelect: (BrowserHistoryEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        currentPage()
        if (input.isEmpty() && favorites.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                favorites.forEach { item ->
                    Column(Modifier.width(80.dp).clickable { open(item.url) }.padding(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(44.dp).background(SdmSurfaceAlt, CircleShape), contentAlignment = Alignment.Center) {
                            Text(item.title.take(1).uppercase(), color = SdmGoldHigh, fontWeight = FontWeight.Bold)
                        }
                        Text(item.title, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(SdmSurface)) {
            if (input.isNotBlank()) {
                SuggestionRow(SdmIcons.Search, input, onClick = onSubmit)
            }
            searches.forEach { term ->
                SuggestionRow(SdmIcons.Search, term, onClick = { onSearch(term) }, fill = { onFill(term) })
            }
            val seen = (searches + input.trim()).map { it.lowercase() }.toMutableSet()
            entries.forEach { entry ->
                val query = googleHistoryQuery(entry.url)
                if (query == null) {
                    SuggestionRow(SdmIcons.Schedule, entry.title.ifBlank { browserHistoryDisplayHost(entry.url) },
                        entry.url, { onSelect(entry) }, { onFill(entry.url) })
                } else if (seen.add(query.lowercase())) {
                    SuggestionRow(SdmIcons.Schedule, query, onClick = { onSearch(query) }, fill = { onFill(query) })
                }
            }
        }
    }
}

internal fun googleHistoryQuery(url: String): String? {
    val parsed = url.toHttpUrlOrNull() ?: return null
    if (parsed.host !in setOf("www.google.com", "google.com") || parsed.encodedPath != "/search") return null
    return parsed.queryParameter("q")?.takeIf { it.isNotBlank() }
}

@Composable
private fun SuggestionRow(icon: ImageVector, label: String, url: String? = null,
    onClick: () -> Unit, fill: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 54.dp).padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint = SdmMuted)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 7.dp)) {
            Text(label, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (url != null) Text(url, fontSize = 12.sp, color = SdmGoldHigh, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (fill != null) IconButton(onClick = fill) {
            Icon(Icons.Outlined.NorthWest, "Fill address bar", Modifier.size(20.dp), tint = SdmMuted)
        }
    }
    HorizontalDivider(color = SdmLine)
}

@Composable
internal fun CurrentPageActions(
    title: String, url: String, share: () -> Unit, copy: () -> Unit, edit: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(SdmSurface).padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(SdmIcons.Browser, null, Modifier.size(20.dp), tint = SdmMuted)
        Column(Modifier.weight(1f).clickable(onClick = edit).padding(10.dp)) {
            Text(title.ifBlank { browserHistoryDisplayHost(url) }, fontWeight = FontWeight.Bold,
                fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(url, fontSize = 12.sp, color = SdmMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = share) { Icon(SdmIcons.Share, "Share address", Modifier.size(20.dp), tint = SdmGoldHigh) }
        IconButton(onClick = copy) { Icon(SdmIcons.Copy, "Copy address", Modifier.size(20.dp), tint = SdmGoldHigh) }
        IconButton(onClick = edit) { Icon(Icons.Outlined.Edit, "Edit address", Modifier.size(20.dp), tint = SdmGoldHigh) }
    }
}
