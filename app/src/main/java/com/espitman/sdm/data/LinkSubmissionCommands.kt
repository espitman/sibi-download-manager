package com.espitman.sdm.data

import android.content.Context
import com.espitman.sdm.domain.requiresCopyDecision
import com.espitman.sdm.domain.DownloadSchedule
import com.espitman.sdm.storage.DestinationAllocator
import org.json.JSONArray
import org.json.JSONObject

internal class LinkSubmissionCommands(private val context: Context) {
    private val repository = AppRepositories.downloads(context)

    suspend fun sendLinks(input: JSONObject): JSONObject {
        val batch = input.has("links")
        require(batch != input.has("url")) { "Select a link or a list of links" }
        val links = if (batch) input.getJSONArray("links") else JSONArray().put(input.getString("url"))
        // Never forward panel-only options such as copy approvals, folders or scheduling.
        val request = JSONObject().put("links", links).put("startMode", "now")
        val response = add(request, null, null, null, skipExisting = batch)
        val rows = response.getJSONArray("results")
        if (!batch) {
            val row = rows.getJSONObject(0)
            require(row.optBoolean("accepted")) { row.optString("error", "Review this link in SDM") }
            return JSONObject().put("id", row.getString("id"))
        }
        val added = response.getInt("added")
        val skipped = rows.length() - added
        val message = if (skipped == 0) "Added on phone: $added" else "Added: $added · Not added: $skipped · Check SDM"
        return JSONObject().put("message", message).put("added", added).put("skipped", skipped)
    }

    fun lines(body: JSONObject): List<String> {
        val array = body.getJSONArray("links")
        require(array.length() in 1..100) { "Add between 1 and 100 links" }
        return List(array.length()) { array.getString(it).trim() }.also { urls ->
            require(urls.all { it.length in 1..8192 }) { "Invalid link length" }
        }
    }

    suspend fun add(body: JSONObject, destination: DestinationAllocator?, schedule: DownloadSchedule?, limit: Long?,
        skipExisting: Boolean = false): JSONObject {
        val start = com.espitman.sdm.domain.SubmissionStart.decode(body, defaultNow = true)
        val urls = lines(body)
        val results = JSONArray()
        // Each link has its own result: one failed probe does not discard other links.
        val entries = com.espitman.sdm.domain.classifyDownloadLinks(urls)
        val history = com.espitman.sdm.domain.matchDownloadHistory(
            entries.mapNotNull { it.url }, repository.downloads.value, false,
        ) { com.espitman.sdm.network.BrowserRequestContextRegistry.get(it) != null }
        val copies = body.optJSONObject("copies")
        fun approvedIds(index: Int): Set<String> {
            val ids = copies?.optJSONArray(index.toString()) ?: return emptySet()
            return (0 until ids.length()).map { ids.getString(it) }.toSet()
        }
        // Reject stale previews before submitting any row. The coordinator checks again under its lock.
        require(skipExisting || entries.withIndex().none { (index, entry) ->
            !entry.duplicate && requiresCopyDecision(history[entry.url].orEmpty(), approvedIds(index))
        }) { "Choose Skip or Separate copy before adding" }
        for ((index, entry) in entries.withIndex()) {
            val url = entry.url
            if (entry.duplicate || url == null) {
                results.put(if (entry.duplicate) JSONObject().put("duplicate", true)
                    else JSONObject().put("error", "Invalid download URL"))
                continue
            }
            val copyIds = approvedIds(index)
            if (skipExisting && requiresCopyDecision(history[url].orEmpty(), copyIds)) {
                results.put(JSONObject().put("duplicate", true))
                continue
            }
            when (val result = AppRepositories.submissionCoordinator(context).submit(url, start.startNow,
                deferUntilResumed = start.hold,
                destinationAllocatorOverride = destination, schedule = schedule, speedLimitBytesPerSecond = limit,
                groupName = body.optString("groupName"), approvedCopyIds = copyIds)) {
                is com.espitman.sdm.download.SubmissionResult.Success -> results.put(JSONObject()
                    .put("id", result.download.id).put("name", result.download.fileName).put("accepted", true))
                is com.espitman.sdm.download.SubmissionResult.Failure -> results.put(JSONObject().put("error", result.message))
            }
        }
        val retryLines = JSONArray()
        var added = 0
        for (index in 0 until results.length()) {
            val row = results.getJSONObject(index)
            if (row.optBoolean("accepted")) added++
            else if (!row.optBoolean("duplicate")) retryLines.put(index)
        }
        return JSONObject().put("results", results)
            .put("added", added).put("retryLines", retryLines)
    }
}
