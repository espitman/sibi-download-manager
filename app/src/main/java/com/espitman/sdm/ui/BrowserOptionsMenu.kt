package com.espitman.sdm.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.window.Popup
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.PopupProperties
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.espitman.sdm.ui.theme.*

@Composable
internal fun BrowserSheet(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val host = rememberSdmSheetHost()
    EdgeSheet(host.visible, { host.dismissThen(close) }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 22.dp)) {
            if (title.isNotBlank()) Text(title, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 14.dp))
            content()
        }
    }
}

@Composable
internal fun BrowserAction(icon: ImageVector, label: String, secondary: String? = null,
    checked: Boolean? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick)
        .padding(horizontal = 10.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).background(SdmSurfaceAlt, RoundedCornerShape(11.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(19.dp), tint = SdmGoldHigh)
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(label, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (secondary != null) Text(secondary, fontSize = 11.sp, color = SdmMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (checked != null) SdmSwitch(label, checked) { onClick() }
        else Icon(SdmIcons.Chevron, null, Modifier.size(16.dp), tint = SdmMuted)
    }
}

@Composable
internal fun BrowserPrimary(label: String, icon: ImageVector, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp),
        colors = ButtonDefaults.buttonColors(containerColor = SdmGold, contentColor = Color(0xFF080808))) {
        Icon(icon, null, Modifier.size(19.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun BrowserOptionsMenu(
    expanded: Boolean, onDismiss: () -> Unit, desktopSite: Boolean, privateSession: Boolean,
    onNewTab: () -> Unit, onPrivateTab: () -> Unit, onDownloads: () -> Unit, onHistory: () -> Unit,
    onFind: () -> Unit, onDesktopSite: () -> Unit, onSettings: () -> Unit,
    onBookmarks: () -> Unit, onBookmark: () -> Unit, onShare: () -> Unit,
    onBack: () -> Unit, onForward: () -> Unit, canForward: Boolean, onReload: () -> Unit,
    hasPage: Boolean, bookmarked: Boolean, active: Int,
) {
    if (!expanded) return
    val menuTop = with(LocalDensity.current) { designHeaderTopSpace().roundToPx() }
    Box(Modifier.fillMaxWidth().padding(end = 6.dp)) {
        Popup(Alignment.TopEnd, offset = IntOffset(0, menuTop), onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
            Surface(Modifier.width(268.dp), shape = RoundedCornerShape(20.dp),
                color = SdmSurfaceAlt, contentColor = SdmText, shadowElevation = 12.dp) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                    if (hasPage) {
                        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Shortcut(SdmIcons.Back, "Back", onBack)
                            Shortcut(SdmIcons.Chevron, "Forward", onForward, enabled = canForward)
                            Shortcut(SdmIcons.Star, if (bookmarked) "Remove bookmark" else "Bookmark", onBookmark, selected = bookmarked)
                            Shortcut(SdmIcons.Download, "Downloads", onDownloads)
                            Shortcut(SdmIcons.Refresh, "Reload", onReload)
                        }
                    }
                    MenuItem(SdmIcons.Add, "New tab", onNewTab)
                    MenuItem(SdmIcons.Lock, "New private tab", onPrivateTab)
                    MenuDivider()
                    if (!privateSession) MenuItem(SdmIcons.Schedule, "History", onHistory)
                    MenuItem(SdmIcons.Download, if (active > 0) "Downloads ($active)" else "Downloads", onDownloads)
                    MenuItem(SdmIcons.Star, "Bookmarks", onBookmarks)
                    MenuDivider()
                    if (hasPage) {
                        MenuItem(SdmIcons.Share, "Share…", onShare)
                        MenuItem(SdmIcons.Search, "Find in page", onFind)
                    }
                    MenuItem(SdmIcons.Browser, "Desktop site", onDesktopSite, desktopSite)
                    MenuDivider()
                    MenuItem(SdmIcons.Settings, "Browser settings", onSettings)
                }
            }
        }
    }
}

@Composable
private fun MenuDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = SdmLine)
}

@Composable
private fun MenuItem(icon: ImageVector, label: String, click: () -> Unit, checked: Boolean? = null) {
    Row(Modifier.fillMaxWidth().clickable(onClick = click).heightIn(min = 48.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(21.dp), tint = SdmGoldHigh)
        Text(label, Modifier.weight(1f).padding(start = 14.dp), fontSize = 15.sp)
        if (checked != null) SdmSwitch(label, checked) { click() }
    }
}

@Composable
private fun Shortcut(icon: ImageVector, label: String, click: () -> Unit,
    enabled: Boolean = true, selected: Boolean = false) {
    IconButton(onClick = click, enabled = enabled, modifier = Modifier.size(48.dp)
        .background(if (enabled) SdmBackground else SdmSurface, CircleShape)) {
        Icon(icon, label, Modifier.size(22.dp), tint = when {
            !enabled -> SdmMuted.copy(alpha = .45f)
            selected -> SdmGoldHigh
            else -> SdmText
        })
    }
}

@Composable
internal fun BrowserLinkSheet(link: String, close: () -> Unit, download: () -> Unit,
    openTab: (Boolean) -> Unit, copy: () -> Unit, share: () -> Unit) {
    val name = android.net.Uri.parse(link).lastPathSegment?.takeIf { it.isNotBlank() } ?: browserHistoryDisplayHost(link)
    BrowserSheet("", close) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(SdmIcons.Link, null, tint = SdmGoldHigh, modifier = Modifier.size(26.dp))
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(name, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(link, fontSize = 12.sp, color = SdmMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(18.dp))
        BrowserPrimary("Download link", SdmIcons.Download, download)
        Spacer(Modifier.height(8.dp))
        BrowserAction(SdmIcons.Add, "Open in new tab") { openTab(false) }
        BrowserAction(SdmIcons.Lock, "Open in private tab") { openTab(true) }
        BrowserAction(SdmIcons.Copy, "Copy link", onClick = copy)
        BrowserAction(SdmIcons.Share, "Share link", onClick = share)
    }
}
