package com.espitman.sdm.ui

import com.espitman.sdm.data.DownloadGroup
import com.espitman.sdm.data.GroupTree
import com.espitman.sdm.domain.Download
import com.espitman.sdm.domain.DownloadState

internal data class GroupHeader(val id: String, val name: String, val summary: String, val progress: Int?, val ancestors: List<String>)
internal data class GroupLayout(val ids: List<String>, val headers: Map<String, GroupHeader>, val owners: Map<String,List<String>>,
    val banners: Map<String,List<GroupHeader>> = emptyMap()) {
    fun visibleHeaders(id: String, folded: Set<String>) = banners[id].orEmpty().filter { it.ancestors.none(folded::contains) }
    fun hidden(id: String, folded: Set<String>) = owners[id].orEmpty().any(folded::contains)
}

internal fun groupLayout(ids: List<String>, groups: List<DownloadGroup>, records: List<Download>): GroupLayout {
    if (groups.isEmpty()) return GroupLayout(ids, emptyMap(), emptyMap())
    val visible = ids.toHashSet()
    val byId = records.associateBy { it.id }
    val memberGroups = groups.flatMap { g -> g.members.map { it to g } }.toMap()
    val emitted = hashSetOf<String>()
    val ordered = mutableListOf<String>()
    val tree = GroupTree(groups)
    val banners = mutableMapOf<String,MutableList<GroupHeader>>()
    val owners = mutableMapOf<String,List<String>>()
    fun emit(group: DownloadGroup) {
        val files = tree.members(group).filter(visible::contains).mapNotNull(byId::get)
        if (files.isEmpty()) return
        val chain = tree.chain(group).map { it.id }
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

        }
        val percent = when {
            done == files.size -> 100
            unknown || total == 0L -> null
            else -> (received.toDouble() / total * 100).toInt()
        }
        val size = if (unknown) "Unknown size" else formatBytes(total)
        val header = GroupHeader(group.id, group.name, "$done of ${files.size} complete · $size", percent, chain.dropLast(1))
        banners.getOrPut(files.first().id) { mutableListOf() } += header
        for (member in group.members) if (member in visible && member in byId) {
            ordered += member
            owners[member] = chain
        }
        tree.children(group.id).forEach(::emit)
    }
    for (id in ids) {
        val group = memberGroups[id]
        if (group == null) { ordered += id; continue }
        val root = tree.chain(group).first()
        if (emitted.add(root.id)) emit(root)
    }
    return GroupLayout(ordered, banners.mapValues { it.value.last() }, owners, banners)
}
