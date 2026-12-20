package com.espitman.sdm.data

internal const val GROUP_DEPTH = 3
internal const val GROUP_SEPARATOR = " › "

internal class GroupTree(val rows: List<DownloadGroup>) {
    private val byId = rows.associateBy { it.id }
    private val children = rows.groupBy { it.parent }
    fun get(id: String) = requireNotNull(byId[id]) { "Group no longer exists" }
    fun chain(g: DownloadGroup): List<DownloadGroup> {
        val path = mutableListOf(g)
        while (true) {
            val parent = path.last().parent ?: break
            require(path.size < GROUP_DEPTH) { "Groups can have up to three levels" }
            path += get(parent)
        }
        return path.asReversed()
    }
    fun path(g: DownloadGroup) = chain(g).joinToString(GROUP_SEPARATOR) { it.name }
    fun children(id: String?) = children[id].orEmpty()
    fun branch(g: DownloadGroup): List<DownloadGroup> = listOf(g) + children(g.id).flatMap(::branch)
    fun members(g: DownloadGroup) = branch(g).flatMap { it.members }
    fun ordered() = children(null).flatMap(::branch)
    fun recent() = rows.sortedByDescending { it.used }
    fun canMove(g: DownloadGroup, target: DownloadGroup?): Boolean {
        if (target?.id == g.parent) return false
        val path = target?.let(::chain).orEmpty()
        if (path.any { it.id == g.id }) return false
        if (children(target?.id).any { it.name.equals(g.name, true) }) return false
        return path.size + branch(g).maxOf { chain(it).size } - chain(g).size + 1 <= GROUP_DEPTH
    }
    fun speedOwner(g: DownloadGroup) = chain(g).lastOrNull { !it.inheritSpeed } ?: chain(g).first()
    fun resolved(g: DownloadGroup): DownloadGroup {
        val path = chain(g)
        val folder = path.lastOrNull { !it.inheritFolder } ?: path.first()
        return g.copy(folder = folder.folder, folderLabel = folder.folderLabel,
            schedule = (path.lastOrNull { !it.inheritSchedule } ?: path.first()).schedule,
            speed = speedOwner(g).speed, mirror = folderBranch(g).any { it.mirror })
    }
    private fun folderBranch(g: DownloadGroup): List<DownloadGroup> {
        val path = chain(g)
        return path.drop(path.indexOfLast { !it.inheritFolder }.coerceAtLeast(0))
    }
    fun folderOption(g: DownloadGroup, defaultLocation: String): Pair<String, String> {
        val source = get(requireNotNull(g.parent))
        val base = resolved(source).folderLabel.ifBlank { defaultLocation }
        val destination = (listOf(base) + directories(g.copy(inheritFolder = true))).joinToString(" / ")
        return "Use download location from “${source.name}”" to destination
    }

    fun directories(g: DownloadGroup): List<String> {
        val branch = folderBranch(g)
        return if (branch.any { it.mirror }) branch.map { it.name } else emptyList()
    }
}
