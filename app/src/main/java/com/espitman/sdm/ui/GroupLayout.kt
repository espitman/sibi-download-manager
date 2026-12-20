package com.espitman.sdm.ui

import com.espitman.sdm.data.DownloadGroup
import com.espitman.sdm.domain.Download
import com.espitman.sdm.domain.DownloadState

internal data class GroupHeader(val id: String, val name: String, val summary: String, val progress: Int?)
internal data class GroupLayout(val ids: List<String>, val headers: Map<String, GroupHeader>, val owners: Map<String,String>)

internal fun groupLayout(ids: List<String>, groups: List<DownloadGroup>, records: List<Download>): GroupLayout {
    if (groups.isEmpty()) return GroupLayout(ids, emptyMap(), emptyMap())
    val visible = ids.toHashSet()
    val byId = records.associateBy { it.id }
    val memberGroups = groups.flatMap { g -> g.members.map { it to g } }.toMap()
    val emitted = hashSetOf<String>()
    val ordered = mutableListOf<String>()
    val headers = mutableMapOf<String,GroupHeader>()
    val owners = mutableMapOf<String,String>()
    for (id in ids) {
        val group = memberGroups[id]
        if (group == null) { ordered += id; continue }
        if (!emitted.add(group.id)) continue
        val files = group.members.filter(visible::contains).mapNotNull(byId::get)
        if (files.isEmpty()) continue
        val done = files.count { it.state == DownloadState.COMPLETED }
        var total = 0L
        var received = 0L
        var unknown = false
        for (file in files) {
            val complete = file.state == DownloadState.COMPLETED
            val size = file.totalBytes ?: if (complete) file.downloadedBytes else null
            if (size == null || Long.MAX_VALUE - total < size) unknown = true else {
                total += size
                received += if (complete) size else file.downloadedBytes.coerceIn(0L, size)
            }
            ordered += file.id
            owners[file.id] = group.id
        }
        val percent = when {
            done == files.size -> 100
            unknown || total == 0L -> null
            else -> (received.toDouble() / total * 100).toInt()
        }
        val size = if (unknown) "Unknown size" else formatBytes(total)
        headers[files.first().id] = GroupHeader(group.id, group.name, "$done of ${files.size} complete · $size", percent)
    }
    return GroupLayout(ordered, headers, owners)
}
