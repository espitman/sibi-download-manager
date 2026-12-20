package com.espitman.sdm.data

import android.content.Context
import com.espitman.sdm.domain.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class DownloadGroup(
    val id: String,
    val name: String,
    val members: List<String>,
    val folder: String? = null,
    val folderLabel: String = "",
    val schedule: DownloadSchedule? = null,
    val speed: Long? = null,
    val parallel: Int = 2,
    val sequential: Boolean = false,
    val priority: Int = 2,
    val parent: String? = null,
    val inheritFolder: Boolean = folder == null,
    val inheritSchedule: Boolean = schedule == null,
    val inheritSpeed: Boolean = speed == null,
    val mirror: Boolean = false,
    val used: Long = 0,
) {
    init {
        require(speed == null || speed > 0)
        require(parallel in 1..10 && priority in 1..3) { "Invalid group queue settings" }
    }
    val slots get() = if (sequential) 1 else parallel
    fun json() = JSONObject().put("schedule", ScheduleCodec.encode(schedule))
        .put("parent", parent).put("used", used).put("mirror", mirror)
        .put("inheritFolder", inheritFolder).put("inheritSpeed", inheritSpeed).put("inheritSchedule", inheritSchedule)
        .put("parallel", parallel).put("priority", priority).put("sequential", sequential)
        .put("speed", speed).put("folderLabel", folderLabel).put("id", id).put("name", name).put("members", JSONArray(members))

    companion object {
        fun read(row: JSONObject): DownloadGroup {
            val ids = row.getJSONArray("members")
            return DownloadGroup(row.getString("id"), row.getString("name"),
                List(ids.length()) { ids.getString(it) }, folder = row.optString("folder").ifBlank { null },
                folderLabel = row.optString("folderLabel"), schedule = row.opt("schedule")?.let(ScheduleCodec::decode),
                speed = row.optLong("speed").takeIf { it > 0 },
                parallel = row.optInt("parallel", 2), priority = row.optInt("priority", 2),
                parent = row.optString("parent").ifBlank { null }, used = row.optLong("used", 0),
                inheritFolder = row.optBoolean("inheritFolder", row.optString("folder").isBlank()),
                inheritSchedule = row.optBoolean("inheritSchedule", row.isNull("schedule")),
                inheritSpeed = row.optBoolean("inheritSpeed", row.optLong("speed") <= 0),
                mirror = row.optBoolean("mirror"),
                sequential = row.optBoolean("sequential", false))
        }
    }
}

/** Membership is separate from file ownership. Removing a group never touches a download. */
class DownloadGroups internal constructor(initial: String, private val persist: (String) -> Unit) {
    private val current = MutableStateFlow(JSONArray(initial).let { rows ->
        List(rows.length()) { DownloadGroup.read(rows.getJSONObject(it)) }
    })
    val groups = current.asStateFlow()
    fun limit(id: String, records: List<Download>): Long? = effectiveLimit(id, records, groups.value)
    fun named(name: String): DownloadGroup? {
        val tree = GroupTree(groups.value)
        return tree.rows.firstOrNull { tree.path(it).equals(name.trim(), true) }
    }

    @Synchronized internal fun prepare(name: String): Pair<DownloadGroup, List<String>>? {
        if (name.isBlank()) return null
        val g = named(name) ?: assign(name, emptyList())
        val tree = GroupTree(groups.value)
        return tree.resolved(g) to tree.directories(g)
    }

    private fun save(next: List<DownloadGroup>) {
        val tree = GroupTree(next)
        next.forEach { com.espitman.sdm.storage.validateDirectoryNames(tree.directories(it)) }
        persist(JSONArray(next.map { it.json().put("folder", it.folder) }).toString())
        current.value = next
    }

    private fun checked(name: String) = name.trim().also {
        require('›' !in it) { "Use a separate name for each level" }
        require(it.length in 1..64 && it.none(Char::isISOControl)) { "Enter a group name of 1–64 characters" }
    }

    @Synchronized internal fun createForPicker(parent: String?, name: String): String {
        val tree = GroupTree(groups.value)
        val label = checked(name)
        require(tree.children(parent).none { it.name.equals(label, true) }) { "This group already exists" }
        val prefix = parent?.let { tree.path(tree.get(it)) + GROUP_SEPARATOR }.orEmpty()
        assign(prefix + label, emptyList())
        return prefix + label
    }

    @Synchronized fun assign(name: String, ids: List<String>): DownloadGroup {
        val parts = name.split('›').map(::checked)
        require(parts.size <= GROUP_DEPTH) { "Groups can have up to three levels" }
        val all = groups.value.toMutableList()
        var parent: String? = null
        for (part in parts) {
            val found = all.firstOrNull { it.parent == parent && it.name.equals(part, true) }
                ?: DownloadGroup(UUID.randomUUID().toString(), part, emptyList(), parent = parent).also { all += it }
            parent = found.id
        }
        val group = all.single { it.id == parent }
        val updated = group.copy(members = (group.members + ids).distinct(),
            used = if (ids.isEmpty()) group.used else (all.maxOf { it.used } + 1))
        val selected = ids.toSet()
        val rows = all.map {
            if (it.id == group.id) updated else it.copy(members = it.members.filterNot(selected::contains))
        }
        save(rows)
        return updated
    }

    @Synchronized fun edit(id: String, transform: (DownloadGroup) -> DownloadGroup) {
        val old = groups.value.firstOrNull { it.id == id } ?: error("Group no longer exists")
        val next = transform(old)
        require(next.id == id && old.members.containsAll(next.members) && next.members.distinct() == next.members)
        val label = checked(next.name)
        if (old.parent != next.parent) {
            val tree = GroupTree(groups.value)
            require(tree.canMove(old, next.parent?.let(tree::get))) { "Invalid parent, duplicate name or more than three levels" }
        }
        require(groups.value.none { it.id != id && it.parent == next.parent && it.name.equals(label, true) }) { "Group name already exists" }
        save(groups.value.map { if (it.id == id) next.copy(name = label) else it })
    }

    fun move(id: String, member: String, direction: Int) = edit(id) { group ->
        val list = group.members.toMutableList()
        val index = list.indexOf(member)
        require(direction in listOf(-1, 1) && index >= 0 && index + direction in list.indices)
        java.util.Collections.swap(list, index, index + direction)
        group.copy(members = list)
    }

    @Synchronized fun delete(id: String) {
        require(groups.value.none { it.parent == id }) { "Move or delete subgroups first" }
        save(groups.value.filterNot { it.id == id })
    }

    companion object {
        @Volatile private var instance: DownloadGroups? = null
        fun get(context: Context): DownloadGroups = instance ?: synchronized(this) {
            instance ?: run {
                val prefs = context.applicationContext.getSharedPreferences("download_groups", Context.MODE_PRIVATE)
                DownloadGroups(prefs.getString("groups", "[]")!!) {
                    check(prefs.edit().putString("groups", it).commit()) { "Could not save groups" }
                }.also { instance = it }
            }
        }
    }
}

internal fun effectiveLimit(id: String, records: List<Download>, groups: List<DownloadGroup>): Long? {
    val individual = records.firstOrNull { it.id == id }?.speedLimitBytesPerSecond
    val group = groups.firstOrNull { id in it.members } ?: return individual
    val tree = GroupTree(groups)
    val owner = tree.speedOwner(group)
    val cap = owner.speed ?: return individual
    val pool = tree.branch(owner).filter { tree.speedOwner(it).id == owner.id }.flatMap { it.members }.toHashSet()
    val active = records.count { it.publication == null &&
        (it.state == DownloadState.DOWNLOADING || it.state == DownloadState.CONNECTING) && it.id in pool }
    return minOf(individual ?: Long.MAX_VALUE, (cap / active.coerceAtLeast(1)).coerceAtLeast(1))
}
