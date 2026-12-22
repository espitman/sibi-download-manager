package com.espitman.sdm.ui

import android.content.Context
import com.espitman.sdm.data.DownloadGroup
import com.espitman.sdm.data.GroupTree
import com.espitman.sdm.domain.Download
import com.espitman.sdm.storage.FileCategory
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

internal data class LibraryField(val label: String, val values: List<String>)

internal class LibraryView(val values: Map<String, String> = emptyMap()) {
    val custom get() = values.isNotEmpty()
    val sorted get() = "Order" in values

    private fun attributes(d: Download) = mapOf(
        "Status" to d.state.name.lowercase().replaceFirstChar { it.uppercase() },
        "Type" to if (d.isTorrent) "Torrent" else FileCategory.classify(d.fileName,d.mimeType).label,
        "Domain" to (runCatching { java.net.URI(d.url).host?.lowercase() }.getOrNull() ?: ""),
        "Folder" to (d.destinationDisplayLabel ?: d.destinationPath?.let { java.io.File(it).parentFile?.name } ?: "")
    )

    fun fields(records: List<Download>, groups: List<DownloadGroup>): List<LibraryField> {
        val tree = GroupTree(groups)
        val attrs = records.map(::attributes)
        val choices = linkedMapOf("Order" to listOf("Name A–Z","Name Z–A","Largest first","Smallest first","Newest first","Oldest first","Status"))
        for (key in listOf("Status","Type","Domain","Folder")) choices[key] =
            attrs.mapNotNull { it[key] }.filter(String::isNotBlank).distinct().sorted()
        choices["Group"] = tree.rows.map(tree::path)
        choices["Added"] = listOf("Today","Last 7 days","Last 30 days")
        return choices.map { (key, options) -> LibraryField(key, (listOf("Default") + options + listOfNotNull(values[key])).distinct()) }
    }

    fun select(records: List<Download>, groups: List<DownloadGroup>, today: LocalDate = LocalDate.now()): List<Download> {
        if (!custom) return records
        val members = values["Group"]?.let { path ->
            val tree = GroupTree(groups)
            tree.rows.firstOrNull { tree.path(it) == path }?.let(tree::members).orEmpty().toSet()
        }
        val days = when(values["Added"]) { "Today" -> 1L; "Last 7 days" -> 7L; "Last 30 days" -> 30L; else -> null }
        val start = days?.let { today.minusDays(it-1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() }
        val rows = records.filter { d ->
            (members == null || d.id in members) && (start == null || d.createdAtEpochMillis >= start) &&
                d.fileName.contains(values["Filename"].orEmpty(),true) &&
                attributes(d).all { (k,v) -> values[k]?.let { it == v } ?: true }
        }
        return when(values["Order"]) {
            "Name A–Z" -> rows.sortedBy { it.fileName.lowercase() }
            "Name Z–A" -> rows.sortedByDescending { it.fileName.lowercase() }
            "Largest first" -> rows.sortedByDescending { it.totalBytes }
            "Smallest first" -> rows.sortedBy { it.totalBytes ?: Long.MAX_VALUE }
            "Newest first" -> rows.sortedByDescending { it.createdAtEpochMillis }
            "Oldest first" -> rows.sortedBy { it.createdAtEpochMillis }
            "Status" -> rows.sortedBy { it.state.name }
            else -> rows
        }
    }

    fun cards(records: List<Download>, groups: List<DownloadGroup>, cards: List<DownloadCardModel>): List<DownloadCardModel> {
        if (!custom) return cards
        val rows = select(records,groups)
        val byId = cards.associateBy { it.id }
        if (sorted) return rows.mapNotNull { byId[it.id] }
        val ids = rows.mapTo(hashSetOf()) { it.id }
        return cards.filter { it.id in ids }
    }
}

internal class LibraryViews private constructor(private val context: Context) {
    private val prefs = context.getSharedPreferences("download-views",0)
    private fun read(key: String): LibraryView {
        val obj = JSONObject(prefs.getString(key,"{}")!!)
        return LibraryView(obj.keys().asSequence().associateWith { obj.getString(it) })
    }
    val current = MutableStateFlow(read("active"))
    val saved = MutableStateFlow(names())
    private fun names() = prefs.all.keys.filter { it.startsWith("view:") }.map { it.removePrefix("view:") }.sorted()
    fun fields() = current.value.fields(com.espitman.sdm.data.AppRepositories.downloads(context).downloads.value,
        com.espitman.sdm.data.DownloadGroups.get(context).groups.value)
    @Synchronized fun form() = JSONObject().put("fields",JSONArray(fields().map {
        JSONObject().put("label",it.label).put("options",JSONArray(it.values))
    })).put("values",JSONObject(current.value.values)).put("saved",JSONArray(saved.value))
    @Synchronized fun change(action: String, name: String, input: Map<String,String>): JSONObject {
        val key = "view:"+name.trim()
        val editor = prefs.edit()
        val view = when(action) {
            "reset" -> LibraryView()
            "load","delete" -> {
                require(prefs.contains(key)) { "Saved filter unavailable" }
                if(action=="delete") { editor.remove(key); current.value } else read(key)
            }
            "apply" -> {
                val options = fields().associate { it.label to it.values }
                val clean = input.filter { (k,v) -> v.isNotBlank() && (k=="Filename" || v!="Default") }
                require(clean.all { (k,v) -> k=="Filename" || v in options[k].orEmpty() }) { "Refresh filter options" }
                if(name.isNotBlank()) {
                    require(name.trim().length <= 64 && !prefs.contains(key)) { "Choose a unique name up to 64 characters" }
                    editor.putString(key,JSONObject(clean).toString())
                }
                LibraryView(clean)
            }
            else -> error("Unknown filter action")
        }
        check(editor.putString("active",JSONObject(view.values).toString()).commit()) { "Could not save filter" }
        current.value = view
        saved.value = names()
        return JSONObject().put("ok",true)
    }
    fun change(body: JSONObject): JSONObject {
        val obj = body.optJSONObject("values") ?: JSONObject()
        return change(body.getString("action"),body.optString("name"),obj.keys().asSequence().associateWith { obj.getString(it) })
    }
    companion object {
        private var instance: LibraryViews? = null
        @Synchronized fun get(context: Context) = instance ?: LibraryViews(context.applicationContext).also { instance=it }
    }
}
