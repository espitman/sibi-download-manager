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
        when (body.getString("command")) {
            "assign" -> {
                val list = body.getJSONArray("ids")
                val selected = List(list.length()) { list.getString(it) }
                require(ids.containsAll(selected)) { "Downloads changed. Refresh and retry." }
                store.assign(body.getString("name"), selected)
            }
            "action" -> {
                val group = store.groups.value.single { it.id == id }
                val action = com.espitman.sdm.ui.GroupAction.valueOf(body.getString("operation"))
                val report = com.espitman.sdm.ui.performGroupAction(context, action, group.members)
                return JSONObject().put("message", report.message).put("ids", org.json.JSONArray(report.accepted))
            }
            "rename" -> store.edit(id) { it.copy(name = body.getString("name")) }
            "remove" -> store.edit(id) { it.copy(members = it.members - member) }
            "delete" -> store.delete(id)
            "move" -> store.move(id, member, body.getInt("direction"))
            else -> error("Unknown group command")
        }
        return JSONObject().put("ok", true)
    }
}
