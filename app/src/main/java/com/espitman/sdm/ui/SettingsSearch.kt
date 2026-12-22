package com.espitman.sdm.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

@Stable
internal class SettingsUiState {
    var sites by mutableStateOf(false)
    var searchOpen by mutableStateOf(false)
    var query by mutableStateOf("")
}

internal enum class SettingsSearchRow {
    Connections,
    Simultaneous,
    AutoResume,
    AutomaticRetry,
    DailySchedule,
    Sites,
    Battery,
    WifiOnly,
    Roaming,
    SpeedLimit,
    WebPanel,
    SaveLocation,
    VerifyCopies,
    RenameFolder,
    AutomaticFolders,
    Backup,
    AppLock,
    DownloadComplete,
    SpeedAlerts,
    Theme,
    Language,
    Tutorial,
    Version,
    License,
    Reset,
}

internal enum class SettingsSearchTrailingAction {
    ClearQuery,
    CloseSearch,
}

internal data class SettingsSearchItem(
    val row: SettingsSearchRow,
    val groupTitle: String,
    val title: String,
    val subtitle: String,
    val synonyms: List<String> = emptyList(),
)

internal fun saveSettingsUiState(state: SettingsUiState): List<Any> = listOf(
    state.searchOpen,
    state.query,
)

internal fun restoreSettingsUiState(saved: List<*>): SettingsUiState {
    val restored = SettingsUiState()
    restored.searchOpen = saved.getOrNull(0) as? Boolean ?: false
    restored.query = saved.getOrNull(1) as? String ?: ""
    return restored
}

private val SettingsUiStateSaver = listSaver<SettingsUiState, Any>(
    save = { saveSettingsUiState(it) },
    restore = { restoreSettingsUiState(it) },
)

@Composable
internal fun rememberSettingsUiState(): SettingsUiState =
    rememberSaveable(saver = SettingsUiStateSaver) { SettingsUiState() }

internal fun toggleSettingsSearch(state: SettingsUiState) {
    state.searchOpen = !state.searchOpen
    if (!state.searchOpen) state.query = ""
}

internal fun closeSettingsSearch(state: SettingsUiState) {
    state.searchOpen = false
    state.query = ""
}

internal fun settingsSearchActiveQuery(searchOpen: Boolean, query: String): String =
    if (searchOpen) query else ""

internal fun settingsSearchTrailingAction(query: String): SettingsSearchTrailingAction =
    if (query.isNotEmpty()) SettingsSearchTrailingAction.ClearQuery else SettingsSearchTrailingAction.CloseSearch

internal fun applySettingsSearchTrailingAction(state: SettingsUiState) {
    when (settingsSearchTrailingAction(state.query)) {
        SettingsSearchTrailingAction.ClearQuery -> state.query = ""
        SettingsSearchTrailingAction.CloseSearch -> closeSettingsSearch(state)
    }
}

internal fun settingsSearchCatalog(
    saveLocationLabel: String,
    themeLabel: String,
    versionName: String,
): List<SettingsSearchItem> = listOf(
    SettingsSearchItem(
        row = SettingsSearchRow.Connections,
        groupTitle = "DOWNLOAD BEHAVIOR",
        title = "Connections",
        subtitle = "Parallel threads per download",
        synonyms = listOf("threads", "parallel", "segment", "adaptive connections"),
    ),
    SettingsSearchItem(
        row = SettingsSearchRow.Simultaneous,
        groupTitle = "DOWNLOAD BEHAVIOR",
        title = "Simultaneous downloads",
        subtitle = "Maximum active downloads",
        synonyms = listOf("concurrent", "slots", "queue"),
    ),
    SettingsSearchItem(
        row = SettingsSearchRow.AutoResume,
        groupTitle = "DOWNLOAD BEHAVIOR",
        title = "Auto-resume",
        subtitle = "Continue interrupted downloads",
        synonyms = listOf("resume", "interrupted", "auto resume"),
    ),
    SettingsSearchItem(SettingsSearchRow.AutomaticRetry, "DOWNLOAD BEHAVIOR", "Automatic retry", "Retry temporary download failures", listOf("attempts", "delay", "connection", "server")),
    SettingsSearchItem(
        row = SettingsSearchRow.DailySchedule,
        groupTitle = "DOWNLOAD BEHAVIOR",
        title = "Scheduled downloads",
        subtitle = "Resume and pause all by day and time",
        synonyms = listOf("schedule", "timer", "daily", "weekly", "pause all", "resume all"),
    ),
    SettingsSearchItem(SettingsSearchRow.Sites, "DOWNLOAD BEHAVIOR", "Site profiles", "Download rules by domain", listOf("host", "headers", "referer", "user agent")),
    SettingsSearchItem(SettingsSearchRow.Battery, "DOWNLOAD BEHAVIOR", "Battery management", "Charging and low battery limits", listOf("power", "charger", "threshold")),
    SettingsSearchItem(
        row = SettingsSearchRow.WifiOnly,
        groupTitle = "NETWORK",
        title = "Wi-Fi only",
        subtitle = "Pause downloads on mobile data",
        synonyms = listOf("wifi", "wireless", "cellular", "mobile data"),
    ),
    SettingsSearchItem(SettingsSearchRow.Roaming, "NETWORK", "Allow roaming", "Download while roaming on mobile data", listOf("roaming")),
    SettingsSearchItem(
        row = SettingsSearchRow.SpeedLimit,
        groupTitle = "NETWORK",
        title = "Speed limit",
        subtitle = "Combined download speed",
        synonyms = listOf("throttle", "bandwidth", "unlimited", "mb/s"),
    ),
    SettingsSearchItem(
        row = SettingsSearchRow.WebPanel,
        groupTitle = "NETWORK",
        title = "Web panel",
        subtitle = "Control SDM over your local network",
        synonyms = listOf("LAN", "port", "pairing", "remote", "connected devices", "revoke"),
    ),
    SettingsSearchItem(
        row = SettingsSearchRow.SaveLocation,
        groupTitle = "STORAGE",
        title = "Save location",
        subtitle = saveLocationLabel,
        synonyms = listOf("folder", "directory", "destination", "path", "storage"),
    ),
    SettingsSearchItem(SettingsSearchRow.VerifyCopies, "STORAGE", "Verify copies", "Compare SHA-256 after copying", listOf("hash", "checksum")),
    SettingsSearchItem(SettingsSearchRow.RenameFolder, "STORAGE", "Rename save folder", "Keep files, queue and download progress", listOf("rename", "folder", "destination")),
    SettingsSearchItem(SettingsSearchRow.AutomaticFolders, "STORAGE", "Automatic folders", "Save each file type in its own folder", listOf("category", "video", "audio", "documents", "archives", "images", "folders")),
    SettingsSearchItem(SettingsSearchRow.Backup, "STORAGE", "Backup & restore", "Download list and app settings", listOf("backup", "restore", "export", "import")),
    SettingsSearchItem(SettingsSearchRow.AppLock, "PRIVACY & SECURITY", "App lock", "Fingerprint and PIN", listOf("auto-lock", "hide notification details")),
    SettingsSearchItem(
        row = SettingsSearchRow.DownloadComplete,
        groupTitle = "NOTIFICATIONS",
        title = "Download complete",
        subtitle = "Notify when a transfer finishes",
        synonyms = listOf("completion", "finished", "notify"),
    ),
    SettingsSearchItem(
        row = SettingsSearchRow.SpeedAlerts,
        groupTitle = "NOTIFICATIONS",
        title = "Speed alerts",
        subtitle = "Warn when transfers stall",
        synonyms = listOf("stall", "slow", "alert"),
    ),
    SettingsSearchItem(
        row = SettingsSearchRow.Theme,
        groupTitle = "APPEARANCE",
        title = "Theme",
        subtitle = themeLabel,
        synonyms = listOf("appearance", "dark", "light", "black", "gold"),
    ),
    SettingsSearchItem(
        row = SettingsSearchRow.Language,
        groupTitle = "APPEARANCE",
        title = "Language",
        subtitle = "English only",
        synonyms = listOf("english", "locale"),
    ),
    SettingsSearchItem(SettingsSearchRow.Tutorial, "ABOUT", "Restart tutorial", "Explore SDM with safe sample downloads", listOf("tour", "help", "guide", "learn")),
    SettingsSearchItem(
        row = SettingsSearchRow.Version,
        groupTitle = "ABOUT",
        title = "SDM version",
        subtitle = "Sibi Download Manager",
        synonyms = listOfNotNull("about", "version", "release", versionName.takeIf { it.isNotBlank() }),
    ),
    SettingsSearchItem(SettingsSearchRow.License, "ABOUT", "License", com.espitman.sdm.data.SdmLicense.id, listOf("GPL", "copyright", "open source")),
    SettingsSearchItem(
        row = SettingsSearchRow.Reset,
        groupTitle = "",
        title = "Reset settings",
        subtitle = "",
        synonyms = listOf("defaults", "restore"),
    ),
)

internal fun filterSettingsRows(
    items: List<SettingsSearchItem>,
    query: String,
): List<SettingsSearchRow> = items.filter { settingsRowMatches(it, query) }.map { it.row }

internal fun settingsRowMatches(item: SettingsSearchItem, rawQuery: String): Boolean {
    val query = rawQuery.trim()
    if (query.isEmpty()) return true
    return item.searchableText.any { settingsSearchHaystackContains(it, query) }
}

private val SettingsSearchItem.searchableText: List<String>
    get() = listOf(groupTitle, title, subtitle) + synonyms

internal fun settingsSearchHaystackContains(haystack: String, needle: String): Boolean {
    if (haystack.contains(needle, ignoreCase = true)) return true
    val normalizedHaystack = settingsSearchNormalized(haystack)
    val normalizedNeedle = settingsSearchNormalized(needle)
    return normalizedNeedle.isNotEmpty() && normalizedHaystack.contains(normalizedNeedle)
}

internal fun settingsSearchNormalized(text: String): String =
    buildString(text.length) {
        var previousSpace = false
        text.forEach { char ->
            val mapped = when {
                char == '-' || char.isWhitespace() -> ' '
                else -> char.lowercaseChar()
            }
            if (mapped == ' ') {
                if (!previousSpace && isNotEmpty()) {
                    append(' ')
                    previousSpace = true
                }
            } else {
                append(mapped)
                previousSpace = false
            }
        }
    }.trim()
