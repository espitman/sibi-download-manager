package com.espitman.sdm.data

import android.content.Context
import com.espitman.sdm.domain.BatchGenerator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

internal data class SiteProfile(
    val domain: String = "",
    val subdomains: Boolean = false,
    val connections: Int? = null,
    val slots: Int? = null,
    val speedKiB: Int? = null,
    val retries: Int? = null,
    val folder: String? = null,
    val label: String = "",
    val prefix: String = "",
    val agent: String = "",
    val referer: String = "",
) {
    fun checked(): SiteProfile {
        val raw = domain.trim().trimEnd('.')
        val host = "https://$raw/".toHttpUrlOrNull()?.host
        require(host != null && raw.isNotBlank() && raw.none { it in "/:#?@%\\ " || it <= ' ' } &&
            host.length <= 253 && host.split('.').all { it.matches(Regex("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?")) } &&
            (!subdomains || (host.contains('.') && host.any { it.isLetter() } &&
                "https://$host/".toHttpUrlOrNull()?.topPrivateDomain() != null))) { "Enter a domain such as example.com" }
        require(connections == null || connections in 1..32) { "Connections must be 1–32" }
        require(slots == null || slots in 1..10) { "Simultaneous downloads must be 1–10" }
        require(speedKiB == null || speedKiB in 1..1000000) { "Enter 1–1000000 KiB/s" }
        require(retries == null || retries in 0..10) { "Retries must be 0–10" }
        require(prefix.length <= 64 && BatchGenerator.safeName(prefix + "file.txt")) { "Invalid filename prefix" }
        require(listOf(agent, referer).all { it.length <= 512 && it.all { c -> c.code in 32..126 } }) { "Invalid header" }
        require(referer.isEmpty() || referer.toHttpUrlOrNull()?.let { it.username.isEmpty() && it.password.isEmpty() } == true) { "Enter an HTTP(S) URL without credentials" }
        return copy(domain = host)
    }

    fun json(local: Boolean) = JSONObject().put("domain", domain).put("subdomains", subdomains)
        .put("connections", connections).put("slots", slots).put("speedKiB", speedKiB)
        .put("retries", retries).put("prefix", prefix).apply {
            if (local) put("folder", folder).put("label", label).put("agent", agent).put("referer", referer)
        }
}

internal fun List<SiteProfile>.matchSite(url: String): SiteProfile? {
    if (isEmpty()) return null
    val host = url.toHttpUrlOrNull()?.host?.trimEnd('.') ?: return null
    return filter { host == it.domain || it.subdomains && host.endsWith("." + it.domain) }
        .maxByOrNull { it.domain.length }
}

internal object SiteProfiles {
    private val state = MutableStateFlow<List<SiteProfile>>(emptyList())
    val rows = state.asStateFlow()
    var revision = java.util.UUID.randomUUID().toString()
        private set
    private var loaded = false
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("site_profiles", 0)

    @Synchronized fun init(context: Context) {
        if (loaded) return
        val raw = prefs(context).getString("rules", null)
        if (raw != null) state.value = runCatching { decode(raw, true) }.getOrDefault(emptyList())
        loaded = true
    }

    fun match(url: String) = rows.value.matchSite(url)
    fun encode(list: List<SiteProfile>, local: Boolean = false) =
        JSONObject().put("version", 1).put("profiles", JSONArray(list.map { it.json(local) })).toString()

    fun decode(raw: String, local: Boolean = false): List<SiteProfile> {
        val obj = JSONObject(raw)
        require(obj.getInt("version") == 1) { "Unsupported profile version" }
        val array = obj.getJSONArray("profiles")
        require(array.length() <= 500) { "Too many profiles" }
        return List(array.length()) { i ->
            val item = array.getJSONObject(i)
            fun number(key: String) = if (item.isNull(key)) null else item.get(key).toString().toInt()
            SiteProfile(item.getString("domain"), item.getBoolean("subdomains"), number("connections"),
                number("slots"), number("speedKiB"), number("retries"),
                if (local && !item.isNull("folder")) item.getString("folder") else null,
                if (local) item.optString("label") else "", item.optString("prefix"),
                if (local) item.optString("agent") else "", if (local) item.optString("referer") else "").checked()
        }.also { list -> require(list.distinctBy { it.domain }.size == list.size) { "Duplicate domain" } }
    }

    @Synchronized fun change(context: Context, remove: String?, add: List<SiteProfile>, expected: SiteProfile? = null) {
        require(expected == null || rows.value.singleOrNull { it.domain == remove } == expected) {
            "Profile changed. Reopen it before saving."
        }
        val next = (rows.value.filterNot { it.domain == remove } + add.map { it.checked() }).sortedBy { it.domain }
        require(next.size <= 500 && next.distinctBy { it.domain }.size == next.size) { "Duplicate domain or too many profiles" }
        check(prefs(context).edit().putString("rules", encode(next, true)).commit()) { "Could not save profiles" }
        revision = java.util.UUID.randomUUID().toString()
        state.value = next
    }
}
