package com.espitman.sdm.data

import com.espitman.sdm.domain.Download
import com.espitman.sdm.domain.historyLabel
import com.espitman.sdm.domain.matchDownloadHistory
import com.espitman.sdm.network.BrowserRequestContextRegistry
import com.espitman.sdm.network.DownloadMetadataRetriever
import com.espitman.sdm.network.DownloadMetadataResult
import com.espitman.sdm.domain.ErrorReportSanitizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject

/** Read-only probes: no destination allocation, record insertion or transfer scheduling. */
internal object LinkInspection {
    suspend fun inspect(links: List<String>, retriever: DownloadMetadataRetriever, records: List<Download> = emptyList(),
        probe: com.espitman.sdm.storage.CompletedFileProbe = com.espitman.sdm.storage.FilesystemCompletedFileProbe,
    ): JSONObject = coroutineScope {
        require(links.size in 1..100 && links.all { it.length in 1..8192 }) { "Add between 1 and 100 valid-length links" }
        val slots = Semaphore(4)
        val entries = com.espitman.sdm.domain.classifyDownloadLinks(links)
        val history = matchDownloadHistory(entries.mapNotNull { it.url }, records, false) {
            BrowserRequestContextRegistry.get(it) != null
        }
        val results = entries.mapIndexed { index, entry -> async {
            slots.withPermit {
                val row = JSONObject().put("line", index + 1)
                if (entry.duplicate) return@withPermit row.put("duplicate", true)
                val url = entry.url ?: return@withPermit row.put("ready", false).put("error", "Invalid download URL")
                row.put("history", history[url].orEmpty().historyLabel())
                var similar: com.espitman.sdm.download.SimilarFile? = null
                try {
                    when (val result = retriever.retrieve(url)) {
                        is DownloadMetadataResult.Success -> row.put("ready", true)
                            .put("similarity", com.espitman.sdm.download.similarFile(result.metadata, records, probe).also { similar = it }?.label)
                            .put("name", result.metadata.suggestedFilename)
                            .put("size", result.metadata.contentLength ?: JSONObject.NULL)
                        is DownloadMetadataResult.Failure -> row.put("ready", false)
                            .put("error", ErrorReportSanitizer.sanitize(result.message, 160))
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { row.put("ready", false).put("error",
                    ErrorReportSanitizer.sanitize(failure.message, 160).ifBlank { "Could not inspect this link" }) }
                val choices = com.espitman.sdm.ui.duplicateChoices(records, history[url].orEmpty(), similar, probe)
                if (choices.isNotEmpty()) {
                    row.put("choices", JSONArray(choices.map { choice ->
                        JSONObject().put("id", choice.id).put("name", choice.name).put("status", choice.status)
                            .put("actions", JSONArray(choice.actions.map { action ->
                                JSONObject().put("key", action.name).put("label", action.label)
                            }))
                    }))
                    row.put("lines", JSONArray(entries.indices.filter { entries[it].url == url }))
                }
                row
            }
        } }.awaitAll()
        val skip = com.espitman.sdm.domain.duplicateSkipPlan(entries, history)
        JSONObject().put("results", JSONArray(results))
            .put("skipPlan", skip?.let { JSONObject().put("keep", JSONArray(it.keep)).put("preview", it.preview).put("summary", it.summary) })
            .put("unique", entries.count { it.url != null && !it.duplicate })
            .put("duplicates", entries.count { it.duplicate })
            .put("invalid", entries.count { it.url == null })
    }
}
