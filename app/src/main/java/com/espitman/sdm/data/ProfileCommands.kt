package com.espitman.sdm.data

import android.content.Context
import com.espitman.sdm.data.settings.SettingsRepository
import com.espitman.sdm.storage.DocumentsContractTreeAccess
import com.espitman.sdm.storage.UserTreeState
import org.json.JSONArray
import org.json.JSONObject

internal class ProfileCommands(private val context: Context) {
    private val saved get() = context.getSharedPreferences("saved_download_folders", 0)
    private fun writable(uri: String) = runCatching {
        com.espitman.sdm.storage.PersistableTreeUriGrants(context.contentResolver).hasReadWrite(uri) &&
            DocumentsContractTreeAccess(context.contentResolver).inspect(uri).state == UserTreeState.Writable
    }.getOrDefault(false)

    fun folders(token: (String, String) -> String) = JSONObject().put("rows",
        JSONArray(savedGroupFolders(context).map { (id, uri, label) ->
            JSONObject().put("id", id).put("name", label).put("token", if (writable(uri)) token(uri, label) else null)
        }))

    fun changeFolder(body: JSONObject, resolve: (String) -> Pair<String, String>): JSONObject {
        val edit = saved.edit()
        if (body.has("remove")) {
            val row = savedGroupFolders(context).firstOrNull { it.first == body.getString("remove") }
                ?: error("Folder removed")
            edit.remove(row.second)
        } else {
            val (uri, label) = resolve(body.getString("token"))
            require(writable(uri)) { "Check folder access on the phone" }
            edit.putString(uri, label)
        }
        check(edit.commit())
        return JSONObject().put("ok", true)
    }

    fun list(query: String) = synchronized(SiteProfiles) {
        SiteProfiles.init(context)
        JSONObject().put("revision", SiteProfiles.revision).put("rows", JSONArray(
            SiteProfiles.rows.value.filter { it.domain.contains(query.trim(), true) }.map {
                it.json(false).put("label", it.label).put("hasAgent", it.agent.isNotEmpty())
                    .put("hasReferer", it.referer.isNotEmpty())
            }))
    }

    fun change(body: JSONObject) = synchronized(SiteProfiles) {
        require(body.getString("revision") == SiteProfiles.revision) { "Profiles changed. Reopen the list." }
        val original = body.optString("original").takeIf { it.isNotBlank() }
        val old = SiteProfiles.rows.value.firstOrNull { it.domain == original }
        require(original == null || old != null)
        val rows = if (body.optBoolean("delete")) {
            require(old != null)
            emptyList()
        } else {
            val obj = body.getJSONObject("profile")
            val base = SiteProfiles.decode(JSONObject().put("version", 1)
                .put("profiles", JSONArray().put(obj)).toString()).single()
            val key = obj.optString("folder")
            val (folder, label) = when (key) {
                "keep" -> old?.folder to old?.label.orEmpty()
                "" -> null to ""
                else -> {
                    val row = savedGroupFolders(context).firstOrNull { it.first == key }
                    require(row != null && writable(row.second)) { "Folder unavailable" }
                    row.second to row.third
                }
            }
            listOf(base.copy(folder = folder, label = label, agent = obj.optString("agent", old?.agent.orEmpty()),
                referer = obj.optString("referer", old?.referer.orEmpty())).checked())
        }
        SiteProfiles.change(context, original, rows)
        JSONObject().put("ok", true)
    }

    fun importProfiles(raw: String): JSONObject {
        val rows = SiteProfiles.decode(raw)
        SiteProfiles.change(context, null, rows)
        return JSONObject().put("added", rows.size)
    }

    fun preview(body: JSONObject, resolve: (String) -> String): JSONObject {
        val settings = SettingsRepository.get(context).settings.value
        val folder = body.optString("folder").takeIf { it.isNotBlank() }?.let(resolve)
        val items = body.getJSONArray("links")
        val urls = List(items.length()) { items.getString(it).trim() }
        val match = urls.firstOrNull()?.let { SiteProfiles.match(it) }
        return JSONObject().put("destinations", JSONArray(destinationDescriptions(context, urls,
            body.optString("group"), folder != null, folder.orEmpty(), body.optBoolean("batch"))))
            .put("domain", match?.domain).put("slots", minOf(settings.simultaneous, match?.slots ?: settings.simultaneous))
            .put("connections", match?.connections ?: settings.connections).put("retries", match?.retries ?: settings.retryCount)
            .put("speedKiB", match?.speedKiB).put("prefix", match?.prefix)
    }
}
