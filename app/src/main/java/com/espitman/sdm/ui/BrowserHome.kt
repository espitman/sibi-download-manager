package com.espitman.sdm.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.espitman.sdm.ui.theme.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import com.espitman.sdm.notification.TransferNotificationAggregate

@Composable
internal fun BrowserHome(
    privateMode: Boolean, history: List<BrowserHistoryEntry>, bookmarks: List<BrowserBookmark>,
    transfers: TransferNotificationAggregate, open: (String) -> Unit, edit: () -> Unit,
    add: () -> Unit, seeHistory: () -> Unit, downloads: () -> Unit,
) {
    val favorites = bookmarks.filter { it.favorite }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 118.dp)) {
        if (privateMode) {
            Spacer(Modifier.height(40.dp))
            Icon(SdmIcons.Lock, null, Modifier.size(36.dp).align(Alignment.CenterHorizontally), tint = SdmGoldHigh)
            Text("Private tab", Modifier.align(Alignment.CenterHorizontally).padding(top = 12.dp), fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Pages you visit here won’t appear in history.", Modifier.align(Alignment.CenterHorizontally), color = SdmMuted, fontSize = 12.sp)
        } else {
            BrowserSection("Favorites", if (favorites.isEmpty()) "Bookmarks" else "Edit", edit)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                favorites.forEach { item ->
                    FavoriteTile(item.title, item.title.take(1).uppercase()) { open(item.url) }
                }
                FavoriteTile("Add", null, add)
            }
            BrowserSection("Recent visits", if (history.isNotEmpty()) "See all" else "", seeHistory)
            Column(Modifier.fillMaxWidth().background(SdmSurface, RoundedCornerShape(16.dp))
                .border(1.dp, SdmLine, RoundedCornerShape(16.dp)).padding(4.dp)) {
                if (history.isEmpty()) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(SdmIcons.Schedule, null, Modifier.size(22.dp), tint = SdmMuted)
                        Text("Recent pages will appear here.", Modifier.padding(start = 12.dp), color = SdmMuted, fontSize = 12.sp)
                    }
                }
                history.take(4).forEachIndexed { index, item ->
                    if (index > 0) HorizontalDivider(Modifier.padding(start = 58.dp), color = SdmLine)
                    BrowserAction(SdmIcons.Browser, item.title, browserHistoryDisplayHost(item.url)) { open(item.url) }
                }
            }
        }
        transfers.visibleProgress?.let { progress ->
            Spacer(Modifier.height(18.dp))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(SdmSurface)
                .border(1.dp, SdmLine, RoundedCornerShape(16.dp)).clickable(onClick = downloads).padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(SdmIcons.Download, null, Modifier.size(22.dp), tint = SdmGoldHigh)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text("Downloads", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text("${transfers.activeCount} active", fontSize = 12.sp, color = SdmMuted)
                    }
                    Text(transfers.speedText, color = SdmGoldHigh, fontSize = 12.sp)
                    Icon(SdmIcons.Chevron, null, Modifier.size(18.dp), tint = SdmMuted)
                }
                Spacer(Modifier.height(12.dp))
                val bar = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(4.dp))
                if (progress.indeterminate) LinearProgressIndicator(modifier = bar, color = SdmGold, trackColor = SdmLine)
                else LinearProgressIndicator(progress = { progress.percent / 100f }, modifier = bar, color = SdmGold, trackColor = SdmLine)
            }
        }
    }
}

@Composable
private fun BrowserSection(title: String, action: String, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp).height(46.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.Bold)
        if (action.isNotEmpty()) Text(action, Modifier.clickable(onClick = click).padding(vertical = 10.dp), fontSize = 12.sp, color = SdmGoldHigh, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun FavoriteTile(title: String, initial: String?, click: () -> Unit) {
    Column(Modifier.width(72.dp).clip(RoundedCornerShape(16.dp)).clickable(onClick = click), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(62.dp).background(SdmSurface, RoundedCornerShape(16.dp))
            .border(1.dp, SdmLine, RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
            if (initial == null) Icon(SdmIcons.Add, null, Modifier.size(24.dp), tint = SdmGoldHigh)
            else Text(initial, color = SdmGoldHigh, fontWeight = FontWeight.Black, fontSize = 22.sp)
        }
        Text(title, Modifier.padding(top = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.sp)
    }
}

@Composable
internal fun BookmarkSheet(bookmarks: List<BrowserBookmark>, addFavorite: Boolean, close: () -> Unit,
    save: (List<BrowserBookmark>) -> Unit, open: (String) -> Unit) {
    var editing by remember { mutableStateOf(if (addFavorite) BrowserBookmark("", "", true) else null) }
    var error by remember { mutableStateOf(false) }
    val item = editing
    BrowserSheet(if (item == null) "Bookmarks" else if (item.url.isBlank()) "New bookmark" else "Edit bookmark", close) {
        if (item == null) {
            if (bookmarks.isEmpty()) Text("Save pages here using the star in the browser.", color = SdmMuted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 16.dp))
            bookmarks.forEach { entry ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        BrowserAction(if (entry.favorite) SdmIcons.Star else SdmIcons.Browser, entry.title, browserHistoryDisplayHost(entry.url)) { open(entry.url) }
                    }
                    IconButton(onClick = { editing = entry }) { Icon(SdmIcons.Rename, "Edit ${entry.title}", Modifier.size(19.dp), tint = SdmGoldHigh) }
                }
            }
            Spacer(Modifier.height(12.dp))
            BrowserPrimary("Add bookmark", SdmIcons.Add) { editing = BrowserBookmark("", "") }
        } else {
            var title by remember(item) { mutableStateOf(item.title) }
            var url by remember(item) { mutableStateOf(item.url) }
            var favorite by remember(item) { mutableStateOf(item.favorite) }
            BookmarkField("Address", url) { url = it; error = false }
            if (error) Text("Enter a valid website address", color = SdmDanger, fontSize = 12.sp)
            BookmarkField("Name", title) { title = it }
            BrowserAction(SdmIcons.Star, "Show in Favorites", checked = favorite) { favorite = !favorite }
            if (item.url.isNotEmpty()) BrowserAction(SdmIcons.Delete, "Remove bookmark") {
                save(bookmarks - item); editing = null
            }
            Spacer(Modifier.height(12.dp))
            BrowserPrimary("Save", SdmIcons.Check) {
                if (bookmarkUrl(url) == null) error = true
                else {
                    save(bookmarks.saveBookmark(BrowserBookmark(url, title, favorite), item.url))
                    if (addFavorite) close() else editing = null
                }
            }
        }
    }
}

@Composable
private fun BookmarkField(label: String, value: String, change: (String) -> Unit) {
    Text(label, fontSize = 12.sp, color = SdmMuted, modifier = Modifier.padding(vertical = 6.dp))
    BasicTextField(value, change, singleLine = true, cursorBrush = SolidColor(SdmGold),
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = SdmText),
        modifier = Modifier.fillMaxWidth().background(SdmSurface, RoundedCornerShape(14.dp))
            .border(1.dp, SdmLine, RoundedCornerShape(14.dp)).padding(14.dp))
}
