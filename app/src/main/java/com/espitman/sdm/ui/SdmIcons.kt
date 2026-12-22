package com.espitman.sdm.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** The same 24-unit outline artwork used by the approved design. */
internal object SdmIcons {
    val Battery = outline("Battery", "M4 6h13a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2M22 10v4M6 10v4M10 10v4")
    val Peers = outline("Peers", "M9 3a4 4 0 1 1 0 8a4 4 0 1 1 0-8M2 21v-3a4 4 0 0 1 4-4h6a4 4 0 0 1 4 4v3H2M16 4a4 4 0 0 1 0 7M18 14a5 5 0 0 1 4 5v2h-3")
    val Upload = outline("Upload", "M12 17V3m0 0 5 5m-5-5-5 5M5 20h14")
    val Download = outline("Download", "M12 3v12m0 0 5-5m-5 5-5-5M5 20h14")
    val Browser = outline("Browser", "M20 12a8 8 0 1 1-16 0a8 8 0 1 1 16 0M15 9l-2 4-4 2 2-4z")
    val Video = outline("Video", "M3 5h18v14H3zM10 8l6 4-6 4z")
    val Audio = outline("Audio", "M9 18V5l10-2v13M9 18a3 3 0 1 1-3-3h3M19 16a3 3 0 1 1-3-3h3M9 8l10-2")
    val Image = outline("Image", "M3 3h18v18H3zM3 17l5-5 4 4 4-6 5 7M9 7h.01")
    val Archive = outline("Archive", "M4 3h16v18H4zM11 3v3h2v3h-2v3h2v3h-2M10 16h4v3h-4z")
    val File = outline("File", "M6 3h8l4 4v14H6zM14 3v5h4")
    val Layers = outline("Layers", "M12 3L22 8L12 13L2 8ZM2 12L12 17L22 12M2 16L12 21L22 16", 1.9f)
    val Folder = outline("Folder", "M3 7h7l2 2h9v10H3zM3 7V5h7l2 2")
    val Settings = outline("Settings", "M15 12a3 3 0 1 1-6 0a3 3 0 1 1 6 0M5 12a7 7 0 1 1 14 0a7 7 0 1 1-14 0M12 2v3M12 19v3M2 12h3M19 12h3")
    val Add = outline("Add", "M12 5v14M5 12h14")
    val Search = outline("Search", "M17.5 11a6.5 6.5 0 1 1-13 0a6.5 6.5 0 1 1 13 0M16 16l4 4")
    val More = ImageVector.Builder("More", 24.dp, 24.dp, 24f, 24f).apply {
        addPath(PathParser().parsePathString("M13 5a1 1 0 1 1-2 0a1 1 0 1 1 2 0M13 12a1 1 0 1 1-2 0a1 1 0 1 1 2 0M13 19a1 1 0 1 1-2 0a1 1 0 1 1 2 0").toNodes(), fill = SolidColor(Color.Black))
    }.build()
    val Pause = outline("Pause", "M8 6v12M16 6v12", 2f)
    val Play = outline("Play", "M8 5l10 7-10 7z", 2f)
    val Check = outline("Check", "M5 12l4 4L19 6", 2f)
    val DownloadAll = outline("DownloadAll", "M7 4v10m0 0-3-3m3 3 3-3M17 4v10m0 0-3-3m3 3 3-3M4 20h16")
    val Sort = outline("Sort", "M7 5v14m0 0-3-3m3 3 3-3M13 7h7M13 12h5M13 17h3")
    val Reorder = outline("Reorder", "M3 5h10M3 12h10M3 19h10M19 2v20M16 5l3-3 3 3M16 19l3 3 3-3")
    val SortAscending = outline("SortAscending", "M7 19V5m0 0-3 3m3-3 3 3M13 7h7M13 12h5M13 17h3")
    val Back = outline("Back", "M15 18l-6-6 6-6")
    val Chevron = outline("Chevron", "M9 6l6 6-6 6")
    val Finger = outline("Fingerprint","M3 11a9 9 0 0 1 18 0M6 17c0-2 0-3 0-6a6 6 0 0 1 12 0c0 3 0 5 2 7M8 20c1-3 1-5 1-9a3 3 0 0 1 6 0c0 4 0 6 2 9M12 11c0 4 0 7 1 10")
    val Keypad = outline("Keypad","M6 5h1M12 5h1M18 5h1M6 12h1M12 12h1M18 12h1M6 19h1M12 19h1M18 19h1", 3f)
    val Erase = outline("Erase","M2 12l6-8h14v16H8zM11 9l6 6m0-6-6 6")
    val Lock = outline("Lock", "M7 11h10v8H7zM9 11V8a3 3 0 0 1 6 0v3")
    val Link = outline("Link", "M10 13a5 5 0 0 0 7 0l3-3a5 5 0 0 0-7-7l-2 2M14 11a5 5 0 0 0-7 0l-3 3a5 5 0 0 0 7 7l2-2")
    val Refresh = outline("Refresh", "M5 12a7 7 0 1 0 2-5M5 4v5h5")
    val Schedule = outline("Schedule", "M20 12a8 8 0 1 1-16 0a8 8 0 1 1 16 0M12 7v5l3 2")
    val Connections = outline("Connections", "M6 5v14M12 5v14M18 5v14")
    val Simultaneous = outline("Simultaneous", "M8 4v10m0 0-3-3m3 3 3-3M16 4v10m0 0-3-3m3 3 3-3M5 19h14")
    val Wifi = outline("Wifi", "M5 12.5a10 10 0 0 1 14 0M8 16a6 6 0 0 1 8 0M11 19.5a2 2 0 0 1 2 0")
    val Notifications = outline("Notifications", "M6 16h12l-2-3V9a4 4 0 0 0-8 0v4zM10 19h4")
    val Speed = outline("Speed", "M4 12h3l2-5 4 10 2-5h5")
    val Theme = outline("Theme", "M12 3a9 9 0 1 0 9 9c-5 2-9-2-9-9z")
    val Language = outline("Language", "M20 12a8 8 0 1 1-16 0a8 8 0 1 1 16 0M4 12h16M12 4c3 3 3 13 0 16M12 4c-3 3-3 13 0 16")
    val Info = outline("Info", "M20 12a8 8 0 1 1-16 0a8 8 0 1 1 16 0M12 11v5M12 8h.01")
    val Close = outline("Close", "M7 7l10 10M17 7L7 17", 2f)
    val Paste = outline("Paste", "M9 5h6v3H9zM7 6H5v15h14V6h-2", 2f)
    val KeepActive = outline("KeepActive", "M7 13a5 5 0 1 1 10 0v3H7zM9 19h6M12 3v3")
    val Gauge = outline("Gauge", "M4 15a8 8 0 1 1 16 0M12 15l4-5M7 18h10")
    val Star = outline("Star", "M12 4l3 6 6 .8-4.5 4.3 1.2 6-5.7-3-5.7 3 1.2-6L3 10.8 9 10z")
    val Copy = outline("Copy", "M10 8h7a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2h-7a2 2 0 0 1-2-2v-7a2 2 0 0 1 2-2zM16 8V5H5v11h3")
    val PrivateTab = outline("PrivateTab", "M5 10h14l-2 7H7zM9 10l1-4h4l1 4M9 14h.1M15 14h.1")
    val FolderPlain = outline("FolderPlain", "M3 7h7l2 2h9v10H3z", 1.9f)
    val DownloadPreferences = outline("DownloadPreferences", "M15 12a3 3 0 1 1-6 0a3 3 0 1 1 6 0M5 12a7 7 0 1 1 14 0a7 7 0 1 1-14 0M12 2v3M12 19v3", 1.9f)
    val Open = outline("Open", "M14 4h6v6M20 4l-8 8M10 5H5v14h14v-5", 1.9f)
    val Share = outline("Share", "M18 5a2.5 2.5 0 1 1 0 .01M6 12a2.5 2.5 0 1 1 0 .01M18 19a2.5 2.5 0 1 1 0 .01M8.6 13.5l6.8 4M8.6 10.5l6.8-4", 1.9f)
    val Rename = outline("Rename", "M4 20h4l11-11-4-4L4 16zM14 6l4 4", 1.9f)
    val Delete = outline("Delete", "M5 7h14M9 7V5h6v2M8 10v7M12 10v7M16 10v7M6 7l1 13h10l1-13", 1.9f)

    private fun outline(name: String, path: String, width: Float = 1.8f) =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            addPath(
                pathData = PathParser().parsePathString(path).toNodes(),
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }.build()
}
