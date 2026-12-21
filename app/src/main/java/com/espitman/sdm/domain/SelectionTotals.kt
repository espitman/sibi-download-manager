package com.espitman.sdm.domain

import com.espitman.sdm.torrent.TorrentContents
import org.json.JSONObject

internal data class SelectionTotals(val count: Int, val bytes: Long, val canManage: Boolean) {
    fun json() = JSONObject().put("count", count).put("bytes", bytes).put("canManage", canManage)
}

internal fun TorrentContents.selectionTotals(selected: Set<Int>): SelectionTotals {
    val items = files.filter { it.index in selected }
    require(items.size == selected.size) { "Invalid file selection" }
    return SelectionTotals(items.size, items.sumOf { it.size }, items.isNotEmpty())
}

internal fun TorrentContents.selectionSummary(selected: Set<Int>): JSONObject =
    selectionTotals(selected).json().put("all", selected.size == files.size)
        .put("partial", selected.isNotEmpty() && selected.size < files.size)
        .put("folders", folderTotals(selected))

internal fun TorrentContents.folderTotals(selected: Set<Int>? = null): JSONObject {
    val root = if (files.all { it.path.startsWith("$name/") }) "$name/" else ""
    val sizes = mutableMapOf<String, Long>()
    val counts = mutableMapOf<String, Int>()
    val checked = mutableMapOf<String, Int>()
    for (file in files) {
        val path = file.path.removePrefix(root)
        path.forEachIndexed { index, c ->
            if (c == '/') {
                val key = path.take(index)
                counts[key] = counts.getOrDefault(key, 0) + 1
                if (selected == null || file.index in selected) checked[key] = checked.getOrDefault(key, 0) + 1
                sizes[key] = sizes.getOrDefault(key, 0) + file.size
            }
        }
    }
    return JSONObject().apply {
        sizes.forEach { (key, bytes) ->
            val count = counts.getValue(key)
            val chosen = checked.getOrDefault(key, 0)
            put(key, JSONObject().put("count", count).put("bytes", bytes)
                .put("all", chosen == count).put("partial", chosen in 1 until count))
        }
    }
}

internal fun torrentSelection(array: org.json.JSONArray, allowEmpty: Boolean): Set<Int> {
    require(array.length() <= 5000 && (allowEmpty || array.length() > 0)) { "Select between 1 and 5000 files" }
    val selected = (0 until array.length()).map { index ->
        val value = array.get(index)
        require(value is Number && value.toDouble() == value.toInt().toDouble()) { "Invalid file selection" }
        value.toInt()
    }.toSet()
    require(selected.size == array.length()) { "Duplicate file selection" }
    return selected
}
