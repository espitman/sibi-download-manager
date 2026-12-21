package com.espitman.sdm.data

import android.content.Context
import org.json.JSONObject

internal class GroupCommands(private val context: Context) {
    private val store = DownloadGroups.get(context)
    private val repo = AppRepositories.downloads(context)

    suspend fun perform(body: JSONObject): JSONObject {
        repo.awaitInitialized()
        val ids = repo.downloads.value.mapTo(hashSetOf()) { it.id }
        val id = body.optString("id")
        val member = body.optString("member")
        val tree = GroupTree(store.groups.value)
        var changed: String? = null
        when (body.getString("command")) {
            "createForPicker" -> {
                val path = store.createForPicker(body.optString("parent").ifBlank { null }, body.getString("name"))
                val updated = GroupTree(store.groups.value)
                return JSONObject().put("path", path).put("groups", org.json.JSONArray(updated.ordered().map {
                    JSONObject().put("id", it.id).put("path", updated.path(it)).put("depth", updated.chain(it).size)
                }))
            }
            "reparent" -> {
                store.edit(id) { it.copy(parent = body.optString("parent").ifBlank { null }) }
                changed = id
            }
            "child" -> {
                val name = body.getString("name")
                require('›' !in name)
                val child = store.assign(tree.path(tree.get(id)) + GROUP_SEPARATOR + name, emptyList())
                return JSONObject().put("created", child.id)
            }
            "assign" -> {
                val list = body.getJSONArray("ids")
                val selected = List(list.length()) { list.getString(it) }
                require(ids.containsAll(selected)) { "Downloads changed. Refresh and retry." }
                changed = store.assign(body.getString("name"), selected).id
            }
            "settings", "schedule" -> {
                val group = store.groups.value.single { it.id == id }
                val key = body.optString("folder", "keep")
                val (uri, label) = when (key) {
                    "keep" -> group.folder to group.folderLabel
                    "default" -> null to ""
                    else -> savedGroupFolders(context).single { it.first == key }.let { it.second to it.third }
                }
                val schedule = if (body.has("schedule")) com.espitman.sdm.domain.ScheduleCodec.decode(body.get("schedule")) else group.schedule
                val result = saveGroupPreferences(context, group, schedule, uri, label,
                    body.optString("speed", speedDraft(group.speed)), body.optBoolean("moveCompleted"),
                    body.has("schedule"), uri != group.folder,
                    group.parent != null && body.optBoolean("inheritFolder", key == "keep" && group.inheritFolder),
                    group.parent != null && !body.has("schedule") && body.optBoolean("inheritSchedule", group.inheritSchedule),
                    group.parent != null && body.optBoolean("inheritSpeed", group.inheritSpeed),
                    body.optBoolean("mirror", group.mirror))
                return JSONObject().put("message", result)
            }
            "queue" -> {
                store.edit(id) { it.copy(parallel = body.getInt("parallel"),
                    sequential = body.getBoolean("sequential"), priority = body.getInt("priority")) }
                AppRepositories.queueScheduler(context).schedule()
            }
            "action" -> {
                val group = store.groups.value.single { it.id == id }
                val action = com.espitman.sdm.ui.GroupAction.valueOf(body.getString("operation"))
                val report = com.espitman.sdm.ui.performGroupAction(context, action, tree.members(group))
                return JSONObject().put("message", report.message).put("ids", org.json.JSONArray(report.accepted))
            }
            "rename" -> {
                store.edit(id) { it.copy(name = body.getString("name")) }
                changed = id
            }
            "remove" -> store.edit(id) { it.copy(members = it.members - member) }
            "delete" -> store.delete(id)
            "move" -> store.move(id, member, body.getInt("direction"))
            else -> error("Unknown group command")
        }
        val result = JSONObject().put("ok", true)
        changed?.let {
            val report = syncGroupMembers(context, tree, it)
            if (report != "Group settings saved") result.put("message", report)
            if (body.getString("command") == "assign") result.put("created", it)
        }
        return result
    }
}
