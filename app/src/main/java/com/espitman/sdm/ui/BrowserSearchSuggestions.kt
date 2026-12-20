package com.espitman.sdm.ui

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

internal fun googleSuggestionQuery(input: String, privateTab: Boolean, engine: BrowserSearchEngine): String? {
    if (privateTab || engine != BrowserSearchEngine.Google) return null
    val query = input.trim()
    if (query.length !in 2..120 || query.none(Char::isLetter)) return null
    if (query.any { it in "@:/\\?#=&." || it.isISOControl() }) return null
    return query.takeIf { normalizeBrowserInput(it) == engine.searchUrl(it) }
}

internal fun parseGoogleSuggestions(body: String, query: String): List<String> = runCatching {
    val result = JSONArray(body)
    if (result.getString(0) != query) return emptyList()
    val values = result.getJSONArray(1)
    (0 until values.length()).asSequence()
        .mapNotNull { values.opt(it) as? String }
        .map { it.trim() }
        .filter { it.length in 1..160 && !it.equals(query, true) }
        .distinctBy { it.lowercase() }
        .take(4).toList()
}.getOrDefault(emptyList())

private val suggestionClient by lazy {
    OkHttpClient.Builder().callTimeout(3, TimeUnit.SECONDS).followRedirects(false).build()
}

internal suspend fun fetchGoogleSuggestions(query: String): List<String> =
    suspendCancellableCoroutine { result ->
        val url = "https://suggestqueries.google.com/complete/search".toHttpUrl().newBuilder()
            .addQueryParameter("client", "firefox")
            .addQueryParameter("q", query).build()
        val call = suggestionClient.newCall(Request.Builder().url(url).build())
        result.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = result.resume(emptyList())
            override fun onResponse(call: Call, response: Response) {
                val suggestions = response.use {
                    if (!it.isSuccessful) emptyList()
                    else try {
                        parseGoogleSuggestions(it.peekBody(65536).string(), query)
                    } catch (_: IOException) {
                        emptyList()
                    }
                }
                result.resume(suggestions)
            }
        })
    }
