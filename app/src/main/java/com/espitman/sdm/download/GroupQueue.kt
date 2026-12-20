package com.espitman.sdm.download

import com.espitman.sdm.data.DownloadGroup
import com.espitman.sdm.domain.Download

/** The scheduler owns one instance and calls it under its claim mutex. */
internal class GroupQueue {
    private val credits = mutableMapOf<String, Long>()

    fun select(rows: List<Download>, groups: List<DownloadGroup>, limit: Int, launching: Set<String>,
        excluded: Set<String>, now: Long): List<Download> {
        if (groups.isEmpty()) {
            credits.clear()
            return DownloadQueuePolicy.select(rows, limit, launching, excluded, now)
        }
        if (limit <= 0) return emptyList()
        val byGroup = groups.associateBy { it.id }
        val owners = mutableMapOf<String, String>()
        val rank = mutableMapOf<String, Int>()
        groups.forEach { group -> group.members.forEachIndexed { index, id ->
            owners[id] = group.id
            rank[id] = index
        } }
        fun owner(row: Download) = owners[row.id].orEmpty()
        fun lane(row: Download) = row.destinationTreeUri?.takeIf { row.publication != null }?.let(CopyLanes::key)
        val occupied = DownloadQueuePolicy.occupyingIds(rows, launching)
        val active = rows.filter { it.id in occupied }
        val counts = active.groupingBy(::owner).eachCount().toMutableMap()
        var free = limit - active.count { it.publication == null }
        val writers = active.mapNotNull(::lane).toMutableSet()
        val waiting = rows.filter {
            it.id !in occupied && it.id !in excluded && DownloadQueuePolicy.readyToStart(it, now)
        }.sortedWith(DownloadQueuePolicy.queueOrder).groupBy(::owner).mapValues { (id, files) ->
            if (id.isEmpty()) files else files.sortedBy { rank[it.id] }
        }
        credits.keys.retainAll(byGroup.keys + "")
        val chosen = mutableListOf<Download>()
        while (true) {
            val candidates = mutableMapOf<String,Download>()
            for ((id, files) in waiting) {
                val group = byGroup[id]
                if (group != null && counts.getOrDefault(id, 0) >= group.slots) continue
                val next = files.firstOrNull { file ->
                    file.id !in occupied && file !in chosen && (lane(file)?.let { it !in writers } ?: (free > 0))
                } ?: continue
                candidates[id] = next
            }
            if (candidates.isEmpty()) return chosen
            // Smooth weighted round robin. Credit carries over even when the global limit is one.
            var sum = 0L
            for (id in candidates.keys) {
                val weight = byGroup[id]?.priority ?: 2
                sum += weight
                credits[id] = credits.getOrDefault(id, 0L) + weight
            }
            val winner = candidates.keys.maxBy { credits.getValue(it) }
            credits[winner] = credits.getValue(winner) - sum
            val row = candidates.getValue(winner)
            lane(row)?.let { writers.add(it) } ?: run { free-- }
            counts[winner] = counts.getOrDefault(winner, 0) + 1
            chosen += row
        }
    }
}
