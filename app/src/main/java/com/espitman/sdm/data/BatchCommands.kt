package com.espitman.sdm.data

import android.content.Context
import com.espitman.sdm.domain.*
import com.espitman.sdm.download.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/** Commands are scoped to one authenticated client. The caller resolves only its own folder grants. */
internal class BatchCommands(context: Context) {
    private val service = BatchDownloads(context)
    private val checks = ConcurrentHashMap<String, Job>()

    fun close() { checks.values.forEach { it.cancel() } }

    suspend fun perform(owner: String, action: String, body: JSONObject,
        resolve: (String) -> BatchDestination): JSONObject {
        val response = JSONObject()
        if (action == "cancel") {
            checks.remove(owner)?.cancel()
            return response.put("cancelled", true)
        }
        val url = body.optString("url")
        if (action == "inspect") {
            val source = BatchGenerator.inspect(url)
            return response.put("warning", source.warning).put("preferred", source.preferred)
                .put("parts", JSONArray(source.parts.map { JSONObject().put("offset", it.offset).put("label", it.label) }))
                .put("pattern", BatchGenerator.DEFAULT_PATTERN).put("tokens", JSONArray(BatchGenerator.tokens))
        }
        val pattern = body.optString("pattern", BatchGenerator.DEFAULT_PATTERN)
        val group = body.optString("group")
        val target = body.optString("folder").takeIf { it.isNotBlank() }?.let(resolve) ?: BatchDestination()
        val rows = if (action == "generate") {
            BatchGenerator.generate(url, body.getInt("offset"), body.getString("from"), body.getString("to"),
                body.getString("step"), body.optString("exclude"))
        } else {
            val input = body.getJSONArray("rows")
            require(input.length() in 1..BatchGenerator.LIMIT) { "Select at least one link" }
            List(input.length()) { i ->
                val row = input.getJSONObject(i)
                BatchRow(row.getInt("index"), row.getString("url"), row.getBoolean("selected"),
                    row.optString("overrideName"), row.optString("original"), row.optString("status"))
            }
        }
        if (action == "add") {
            val result = service.add(rows, pattern, group, target, body.getBoolean("start"))
            return response.put("added", result.added).put("remaining", JSONArray(result.remaining.map {
                JSONObject().put("index", it.index).put("status", it.status.take(512))
            }))
        }
        val reviewed = service.review(rows, pattern, group, target)
        val previews = when (action) {
            "generate", "preview" -> reviewed
            "check" -> supervisorScope {
                val task = async(start = CoroutineStart.LAZY) { service.check(rows) }
                if (checks.putIfAbsent(owner, task) != null) {
                    task.cancel()
                    error("A link check is already running")
                }
                try { service.review(task.await(), pattern, group, target) }
                catch (_: CancellationException) { response.put("cancelled", true); reviewed }
                finally { checks.remove(owner, task) }
            }
            else -> error("Unknown batch command")
        }
        return response.put("rows", JSONArray(previews.map {
            val row = it.row
            JSONObject().put("index",row.index).put("url",row.url).put("selected",row.selected)
                .put("overrideName",row.overrideName).put("original",row.original).put("status",row.status)
                .put("name",it.name).put("error",it.error)
        }))
    }
}
