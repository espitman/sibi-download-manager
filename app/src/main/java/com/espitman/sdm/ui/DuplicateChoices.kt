package com.espitman.sdm.ui

import android.content.Context
import com.espitman.sdm.data.AppRepositories
import com.espitman.sdm.domain.*
import com.espitman.sdm.download.SimilarFile
import com.espitman.sdm.network.BrowserRequestContextRegistry
import com.espitman.sdm.storage.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class DuplicateAction(val label: String) {
    View("View download"), Open("Open file"), Resume("Resume"), Refresh("Refresh link"),
    Skip("Skip"), Copy("Separate copy")
}

internal data class DuplicateChoice(
    val id: String, val name: String, val status: String, val actions: List<DuplicateAction>,
)

internal fun duplicateChoices(
    records: List<Download>, history: List<HistoryMatch>, similar: SimilarFile?,
    probe: CompletedFileProbe, now: Long = System.currentTimeMillis(),
): List<DuplicateChoice> {
    val ids = history.map { it.id }.toSet() + listOfNotNull(similar?.id)
    if (ids.isEmpty()) return emptyList()
    return records.filter { it.id in ids && !it.isTorrent && it.sourceKey != SESSION_ONLY }.map { record ->
        val actions = buildList {
            add(DuplicateAction.View)
            if (record.state == DownloadState.COMPLETED) {
                val path = record.destinationPath
                if (!path.isNullOrBlank() && probe.isReadableDocument(path)) add(DuplicateAction.Open)
            } else {
                if (resumeBlockReason(record, now, true) == null) add(DuplicateAction.Resume)
                add(DuplicateAction.Refresh)
            }
            add(DuplicateAction.Skip)
            add(DuplicateAction.Copy)
        }
        DuplicateChoice(record.id, record.fileName, HistoryMatch(record.id, record.state).label, actions)
    }
}

internal fun requiresCopyDecision(history: List<HistoryMatch>, approved: Set<String>): Boolean =
    history.any { it.id !in approved }

internal fun withoutDuplicate(input: String, target: String): String =
    input.lines().filterNot { classifyDownloadLinks(listOf(it)).single().url == target }.joinToString("\n").trim()

internal suspend fun runExistingAction(context: Context, id: String, action: DuplicateAction) {
    val record = AppRepositories.downloads(context).get(id) ?: error("Download no longer exists")
    require(record.sourceKey != SESSION_ONLY && BrowserRequestContextRegistry.get(id) == null && !record.isTorrent) {
        "This download is unavailable"
    }
    when (action) {
        DuplicateAction.Open -> {
            val path = record.destinationPath
            require(record.state == DownloadState.COMPLETED && path != null &&
                withContext(Dispatchers.IO) { ContentResolverCompletedFileProbe(context).isReadableDocument(path) }
            ) { "File unavailable" }
            val identity = CompletedFileIdentity(id, path, record.mimeType, record.fileName)
            withContext(Dispatchers.Main) {
                CompletedFileShareAccess(context).perform(CompletedFileAction.Open, identity).message?.let { error(it) }
            }
        }
        DuplicateAction.Resume -> {
            resumeBlockReason(record, System.currentTimeMillis(),
                AppRepositories.networkRestriction(context).allowsTransfers())?.let { error(it) }
            val scheduler = AppRepositories.queueScheduler(context)
            if (record.state == DownloadState.QUEUED) scheduler.startQueued(id) else scheduler.resume(id)
        }
        else -> error("Unknown transfer action")
    }
}
