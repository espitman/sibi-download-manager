package com.espitman.sdm.torrent

import org.json.JSONArray
import org.json.JSONObject

internal val fileChoices = listOf("Skip", "Low", "Normal", "High")

data class TorrentPolicy(
    val priorities: Map<Int, String> = emptyMap(),
    val generation: Long = 0,
    val ratio: Double = 0.0,
    val minutes: Long = 0,
    val uploadMiB: Long = 0,
    val rateKiB: Int = 0,
    val trackers: List<String>? = null,
    val recheck: Boolean = false,
    val sequential: Boolean = false
) {
    fun reached(uploaded: Long, downloaded: Long, finishedMillis: Long): Boolean =
        (minutes > 0 && finishedMillis / 60_000 >= minutes) ||
        (uploadMiB > 0 && uploaded >= uploadMiB * 1048576L) ||
        (ratio > 0 && downloaded > 0 && uploaded.toDouble() / downloaded >= ratio)

    fun limits(values: JSONObject): TorrentPolicy {
        fun number(key: String, max: Long): Long =
            requireNotNull(values.getString(key).trim().toLongOrNull()?.takeIf { it in 0..max }) {
                "Enter a whole number between 0 and $max for $key"
            }
        val ratio = values.getString("ratio").trim().toDoubleOrNull()
        require(ratio != null && ratio.isFinite() && ratio >= 0) { "Enter a valid share ratio" }
        return copy(ratio = ratio, minutes = number("minutes", Long.MAX_VALUE / 60),
            uploadMiB = number("uploadMiB", Long.MAX_VALUE / 1048576),
            rateKiB = number("rateKiB", Int.MAX_VALUE / 1024L).toInt())
    }

    fun json() = JSONObject().put("generation", generation)
        .put("trackers", trackers?.let { JSONArray(it) }).put("recheck", recheck).put("sequential", sequential)
        .put("ratio", ratio).put("minutes", minutes).put("rateKiB", rateKiB).put("uploadMiB", uploadMiB)
        .put("priorities", JSONObject(priorities.mapKeys { it.key.toString() }))

    companion object {
        fun read(json: JSONObject): TorrentPolicy {
            val p = json.optJSONObject("priorities") ?: JSONObject()
            return TorrentPolicy(p.keys().asSequence().associate { it.toInt() to p.getString(it) },
                json.optLong("generation"), json.optDouble("ratio", 0.0), json.optLong("minutes"),
                json.optLong("uploadMiB"), json.optInt("rateKiB"),
                json.optJSONArray("trackers")?.let { list -> List(list.length()) { list.getString(it) } },
                json.optBoolean("recheck"), json.optBoolean("sequential"))
        }
    }
}

internal fun TorrentSelection.choice(index: Int) =
    if (index !in selected) "Skip" else policy.priorities[index] ?: "Normal"

internal fun TorrentSelection.editFiles(files: List<TorrentFile>, values: JSONObject): TorrentSelection {
    val choices = files.associate { file ->
        val value = values.getString("file-" + file.index)
        require(value in fileChoices) { "Invalid file priority" }
        file.index to value
    }
    val wanted = choices.filterValues { it != "Skip" }
    require(wanted.isNotEmpty()) { "Select at least one file" }
    return copy(selected = wanted.keys, policy = policy.copy(
        priorities = wanted.filterValues { it != "Normal" }, generation = policy.generation + 1))
}

internal fun TorrentSelection.fields(files: List<TorrentFile>, trackers: List<String>?, network: TorrentNetwork): JSONArray {
    val fields = JSONArray()
    fields.put(JSONObject().put("key", "sequential").put("label", "Sequential download")
        .put("options", JSONArray(listOf("Off", "On"))).put("value", if (policy.sequential) "On" else "Off"))
    files.forEach { file ->
        fields.put(JSONObject().put("key", "file-" + file.index).put("label", file.path)
            .put("value", choice(file.index)).put("options", JSONArray(fileChoices)))
    }
    fun field(key: String, label: String, value: Any) {
        fields.put(JSONObject().put("key", key).put("label", label).put("value", value.toString()))
    }
    val seedingStart = fields.length()
    fields.put(JSONObject().put("key", "seed").put("label", "Seed after download")
        .put("value", seed.toString()).put("toggle", true))
    field("ratio", "Stop at share ratio · 0 = unlimited", policy.ratio)
    field("minutes", "Seeding minutes · 0 = unlimited", policy.minutes)
    field("uploadMiB", "Total upload (MiB) · 0 = unlimited", policy.uploadMiB)
    field("rateKiB", "Upload speed (KiB/s) · 0 = unlimited", policy.rateKiB)
    val advancedStart = fields.length()
    if (trackers != null) fields.put(JSONObject().put("key", "trackers").put("lines", 4)
        .put("label", "Trackers · one per line").put("value", trackers.joinToString("\n")))
    fields.put(JSONObject().put("key", "check").put("label", "Recheck pieces on transfer")
        .put("options", JSONArray(listOf("No", "Yes"))).put("value", if (policy.recheck) "Yes" else "No"))
    field("peers", "Maximum peer connections · all torrents", network.peers)
    fields.put(JSONObject().put("key", "encryption").put("label", "Encryption · all torrents")
        .put("options", JSONArray(TorrentNetwork.modes)).put("value", network.encryption))
    repeat(fields.length()) { i ->
        fields.getJSONObject(i).put("tab", when {
            i < seedingStart -> "Files"
            i < advancedStart -> "Seeding"
            else -> "Advanced"
        })
    }
    return fields
}

internal fun trackerList(raw: String): List<String> {
    val rows = raw.lineSequence().map(String::trim).filter(String::isNotEmpty).distinct().toList()
    require(rows.size <= 200 && raw.length <= 64000) { "Too many trackers" }
    for (url in rows) {
        val uri = runCatching { java.net.URI(url) }.getOrNull()
        require(url.length <= 2048 && uri?.host != null && uri.userInfo == null &&
            uri.scheme.lowercase() in setOf("http", "https", "udp", "ws", "wss") &&
            uri.fragment == null && uri.port in -1..65535 && uri.port != 0 &&
            (!uri.scheme.equals("udp", true) || uri.port > 0)) { "Invalid tracker address" }
    }
    return rows
}

internal data class TorrentNetwork(val peers: Int = 200, val encryption: String = "Enabled") {
    init {
        require(peers in 2..1000) { "Choose between 2 and 1000 peer connections" }
        require(encryption in modes) { "Invalid encryption policy" }
    }
    companion object {
        val modes = listOf("Disabled", "Enabled", "Forced")
        fun parse(values: JSONObject) = TorrentNetwork(values.getString("peers").trim().toIntOrNull() ?: 0,
            values.getString("encryption"))
    }
}
