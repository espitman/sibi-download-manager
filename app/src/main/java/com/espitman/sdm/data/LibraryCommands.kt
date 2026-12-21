package com.espitman.sdm.data

import android.content.Context
import com.espitman.sdm.domain.*
import com.espitman.sdm.data.settings.SettingsRepository
import com.espitman.sdm.data.settings.automaticRetry
import com.espitman.sdm.download.DownloadTransferService
import org.json.JSONObject
import org.json.JSONArray
import com.espitman.sdm.ui.*
import kotlinx.coroutines.sync.withLock
import java.util.UUID

internal fun List<Download>.pauseTargets(retry: AutomaticRetrySettings) = filter {
    it.state in setOf(DownloadState.CONNECTING, DownloadState.DOWNLOADING, DownloadState.QUEUED) || retry.dueAt(it) != null
}

internal class LibraryCommands(private val context: Context) {
    private val repository = AppRepositories.downloads(context)
    private val moveRecovery = kotlinx.coroutines.sync.Mutex()
    private var movesRecovered = false

    suspend fun initialize() {
        repository.awaitInitialized()
        moveRecovery.withLock {
            if (!movesRecovered) {
                com.espitman.sdm.storage.CompletedTorrentFolderMoveCoordinator.recover(context, repository)
                movesRecovered = true
            }
        }
    }

    private data class Draft(val id: String, val at: Long, val urls: List<String>)
    private val drafts = mutableMapOf<String, Draft>()
    @Synchronized fun expire(owners: Set<String>) {
        drafts.entries.removeAll { it.key !in owners || System.currentTimeMillis() - it.value.at > 600000 }
    }

    @Synchronized fun preview(owner: String, raw: String): JSONObject {
        val result = LinkArchive.preview(raw, repository.downloads.value.map { it.url }.toSet())
        val id = UUID.randomUUID().toString()
        drafts[owner] = Draft(id, System.currentTimeMillis(), result.urls)
        return JSONObject().put("id", id).put("valid", result.urls.size).put("invalid", result.invalid)
            .put("duplicates", result.duplicates)
    }

    suspend fun confirm(owner: String, body: JSONObject): JSONObject {
        val draft = synchronized(this) {
            val current = drafts[owner]
            require(current != null && current.id == body.getString("id") &&
                System.currentTimeMillis() - current.at <= 600000) { "Preview expired" }
            drafts.remove(owner)
            current
        }
        if (body.optBoolean("cancel")) return JSONObject()
        val result = AppRepositories.archiveCoordinator(context).importLinks(draft.urls, body.getBoolean("start")) { _, _ -> }
        return JSONObject().put("added", result.added).put("skipped", result.skipped).put("failed", result.failed.size)
    }

    fun export(body: JSONObject): JSONObject {
        val hidden = com.espitman.sdm.ui.CompletedDownloadsVisibility(context).hiddenIds()
        val array = body.getJSONArray("ids")
        val ids = List(array.length()) { array.getString(it) }.toSet()
        val rows = repository.downloads.value.filter { it.id !in hidden && (body.getBoolean("all") || it.id in ids) }
        val text = LinkArchive.export(rows)
        val name = safeArchiveName(body.optString("name"), "sdm-links.txt", "txt")
        return JSONObject().put("count", text.lineSequence().count { it.isNotBlank() })
            .put("name", name)
            .apply { if (body.optBoolean("save")) put("text", text) }
    }

    private val checksumGate = kotlinx.coroutines.sync.Mutex()

    suspend fun rename(id: String, name: String, filesOnly: Boolean, accessible: (Download) -> Boolean): com.espitman.sdm.download.DownloadRenameResult {
        val record = repository.get(id) ?: throw IllegalArgumentException("File no longer exists")
        if (filesOnly) require(record.state == DownloadState.COMPLETED) { "File is not completed" }
        require(!record.isTorrent) { "Torrent file names are fixed by their metadata" }
        if (record.state == DownloadState.COMPLETED) require(accessible(record)) { "File is missing or folder access was removed" }
        return com.espitman.sdm.storage.FolderMutationGate.mutex.withLock {
            check(!com.espitman.sdm.storage.FolderRenameCoordinator.isPending(context)) { "Wait for folder changes to finish" }
            com.espitman.sdm.download.DownloadRenameCoordinator.rename(id, name, repository,
                com.espitman.sdm.download.Clock.SystemClock, com.espitman.sdm.storage.DocumentsContractContentDocuments(context))
        }
    }

    suspend fun checksum(id: String, raw: String, accessible: (Download) -> Boolean, ensureApproved: () -> Unit): JSONObject? {
        val supplied = raw.trim().takeIf { it.isNotEmpty() }
        val expected = supplied?.let {
            requireNotNull(com.espitman.sdm.network.ReferenceSha256Parser.parseHexHeader(it)) { "Enter a 64-character SHA-256 checksum" }
        }
        require(checksumGate.tryLock()) { "A checksum verification is already running. Try again when it finishes" }
        return try {
            com.espitman.sdm.storage.FolderMutationGate.mutex.withLock {
                val record = repository.get(id) ?: return@withLock null
                require(!record.isTorrent) { "Torrent integrity is verified by the torrent engine" }
                if (record.state == DownloadState.COMPLETED && (expected != null || record.referenceSha256 != null) && !accessible(record)) {
                    return@withLock JSONObject().put("status", "UNAVAILABLE").put("message", "File unavailable. Check folder access on your phone")
                }
                fun guard(input: java.io.InputStream) = object : java.io.FilterInputStream(input) {
                    private fun approved() { ensureApproved() }
                    override fun read(): Int { approved(); return super.read() }
                    override fun read(buffer: ByteArray, offset: Int, length: Int): Int { approved(); return super.read(buffer, offset, length) }
                }
                var actual: String? = null
                val verification = if (expected == null) record else record.copy(referenceSha256 = expected)
                val result = com.espitman.sdm.download.DownloadChecksumVerifier.verify(verification,
                    openStream = { guard(java.io.FileInputStream(it)) },
                    openContentUri = { guard(context.contentResolver.openInputStream(android.net.Uri.parse(it)) ?: throw java.io.FileNotFoundException()) },
                    onDigest = { _, digest -> actual = digest })
                ensureApproved()
                val status = when (result) {
                    com.espitman.sdm.download.ChecksumVerificationResult.Match -> "MATCH"
                    com.espitman.sdm.download.ChecksumVerificationResult.Mismatch -> "MISMATCH"
                    com.espitman.sdm.download.ChecksumVerificationResult.NoReference -> "NO_REFERENCE"
                    com.espitman.sdm.download.ChecksumVerificationResult.NotCompleted -> "NOT_COMPLETED"
                    com.espitman.sdm.download.ChecksumVerificationResult.MissingFile -> "UNAVAILABLE"
                    com.espitman.sdm.download.ChecksumVerificationResult.Failure -> "FAILED"
                }
                JSONObject().put("status", status).put("message", result.message)
                    .put("algorithm", "SHA-256").put("expected", verification.referenceSha256 ?: JSONObject.NULL)
                    .put("actual", actual ?: JSONObject.NULL)
            }
        } finally { checksumGate.unlock() }
    }

    suspend fun schedule(body: JSONObject): Download? {
        val schedule = ScheduleCodec.decode(body.get("schedule"))
        val updated = repository.updateSchedule(body.getString("id"), schedule, System.currentTimeMillis()) ?: return null
        AppRepositories.scheduleCoordinator(context).apply()
        return updated
    }

    suspend fun limit(body: JSONObject): Download? {
        val id = body.getString("id")
        if (repository.get(id) == null) return null
        val limit = if (body.getBoolean("unlimited")) null else readSpeedLimit(body)
        return repository.updateSpeedLimit(id, limit, System.currentTimeMillis())
    }

    suspend fun bulk(action: String): JSONObject {
        val rows = repository.downloads.value
        when (action) {
            "download" -> {
                require(rows.any { it.state != DownloadState.COMPLETED }) { "Nothing to download" }
                require(AppRepositories.networkRestriction(context).allowsTransfers()) { "Transfers restricted on phone" }
                AppRepositories.queueScheduler(context).downloadAll()
            }
            "pause" -> {
                require(rows.pauseTargets(SettingsRepository.get(context).settings.value.automaticRetry()).isNotEmpty()) { "Nothing to pause" }
                DownloadTransferService.pauseAll(context)
            }
            else -> throw IllegalArgumentException("Invalid action")
        }
        return JSONObject().put("ok", true)
    }

    suspend fun remove(body: JSONObject): JSONObject {
        require(body.getBoolean("confirmed")) { "Confirm removal first" }
        val array = body.getJSONArray("ids")
        val completedOnly = body.optBoolean("completedOnly")
        require(array.length() in 1..(if (completedOnly) 5000 else 100)) { "Select between 1 and 100 downloads" }
        val ids = (0 until array.length()).map { array.getString(it) }.toSet()
        require(ids.size == array.length()) { "Duplicate download selection" }
        val deleteFiles = body.getBoolean("deleteFiles")
        val results = JSONArray()
        for (id in ids) {
            val record = repository.get(id)
            if (record == null) { results.put(JSONObject().put("id", id).put("removed", true)); continue }
            if (completedOnly && record.state != DownloadState.COMPLETED) {
                results.put(JSONObject().put("id", id).put("removed", false).put("error", "Download is no longer completed"))
                continue
            }
            if (record.state == DownloadState.COMPLETED && !deleteFiles) {
                com.espitman.sdm.ui.CompletedDownloadsVisibility(context).hide(listOf(id))
                results.put(JSONObject().put("id", id).put("removed", true).put("filesKept", true))
            } else {
                val removed = if (record.state == DownloadState.COMPLETED) {
                    val result = com.espitman.sdm.download.CompletedFileDeleteCoordinator.delete(id, repository,
                        com.espitman.sdm.storage.DocumentsContractContentDocuments(context))
                    result is com.espitman.sdm.download.CompletedFileDeleteResult.Deleted || result is com.espitman.sdm.download.CompletedFileDeleteResult.AlreadyMissing
                } else com.espitman.sdm.download.IncompleteDownloadDeleteCoordinator.delete(id, repository) {
                    DownloadTransferService.cancelTransfer(context, it)
                }
                results.put(JSONObject().put("id", id).put("removed", removed).apply {
                    if (!removed) put("error", "Could not remove this item. Check phone folder access and try again.")
                })
            }
        }
        return JSONObject().put("results", results)
    }

    suspend fun deleteFiles(body: JSONObject): JSONObject {
        require(body.getBoolean("confirmed")) { "Confirm permanent file deletion first" }
        val array = body.getJSONArray("ids")
        require(array.length() in 1..100) { "Select between 1 and 100 files" }
        val ids = (0 until array.length()).map { array.getString(it) }.toSet()
        require(ids.size == array.length()) { "Duplicate file selection" }
        val results = JSONArray()
        com.espitman.sdm.storage.FolderMutationGate.mutex.withLock {
            check(!com.espitman.sdm.storage.FolderRenameCoordinator.isPending(context)) { "Wait for folder changes to finish" }
            for (id in ids) {
                val record = repository.get(id)
                if (record != null && record.state != DownloadState.COMPLETED) {
                    results.put(JSONObject().put("id", id).put("deleted", false).put("error", "File is not completed")); continue
                }
                val result = com.espitman.sdm.download.CompletedFileDeleteCoordinator.delete(id, repository,
                    com.espitman.sdm.storage.DocumentsContractContentDocuments(context))
                results.put(JSONObject().put("id", id).put("deleted", result !is com.espitman.sdm.download.CompletedFileDeleteResult.Failure)
                    .put("error", if (result is com.espitman.sdm.download.CompletedFileDeleteResult.Failure) result.message else JSONObject.NULL))
            }
        }
        return JSONObject().put("results", results)
    }

    suspend fun action(body: JSONObject): JSONObject {
        val ids = body.getJSONArray("ids")
        require(ids.length() in 1..100) { "Select between 1 and 100 downloads" }
        val action = body.getString("action")
        require(action in setOf("pause", "resume", "cancel", "priority", "top", "retry")) { "Unknown download action" }
        val results = JSONArray()
        if(action=="top") {
            val selected=(0 until ids.length()).map { ids.getString(it) }.toSet()
            val changed=repository.moveQueuedGroupToTop(selected,System.currentTimeMillis())
            for(id in selected) {
                val record=repository.get(id)
                results.put(JSONObject().put("id",id).put("accepted",record != null && canReorderDownload(record))
                    .apply { if(record==null)put("error","Download no longer exists") else if (!canReorderDownload(record)) put("error","Completed downloads cannot be reordered") })
            }
            if(changed) AppRepositories.queueScheduler(context).schedule()
            return JSONObject().put("results",results).put("changed",changed)
        }
        for (i in 0 until ids.length()) {
            val id = ids.getString(i)
            val record = repository.get(id)
            if (record == null) { results.put(JSONObject().put("id", id).put("error", "Download no longer exists")); continue }
            val available = availableTransferAction(record, SettingsRepository.get(context).settings.value.automaticRetry(),
                System.currentTimeMillis(), com.espitman.sdm.torrent.TorrentRuntime.telemetry.value[id]?.seeding == true)
            if ((action == "pause" && available != TransferCardAction.Pause) ||
                (action == "cancel" && record.state == DownloadState.COMPLETED)) {
                results.put(JSONObject().put("id", id).put("accepted", false).put("error", "Action no longer available"))
                continue
            }
            if (action in setOf("resume", "retry")) {
                val error = resumeBlockReason(record, System.currentTimeMillis(),
                    AppRepositories.networkRestriction(context).allowsTransfers())
                if (error != null) { results.put(JSONObject().put("id", id).put("accepted", false).put("error", error)); continue }
            }
            when (action) {
                "pause" -> DownloadTransferService.pauseTransfer(context, id)
                "resume", "retry" -> if (record.state == DownloadState.QUEUED) AppRepositories.queueScheduler(context).startQueued(id) else AppRepositories.queueScheduler(context).resume(id)
                "cancel" -> DownloadTransferService.cancelTransfer(context, id)
                "priority" -> repository.togglePriority(id, System.currentTimeMillis())
            }
            results.put(JSONObject().put("id", id).put("accepted", true))
        }
        AppRepositories.queueScheduler(context).schedule()
        return JSONObject().put("results", results)
    }

    suspend fun reorder(body: JSONObject): JSONObject {
        val ids = body.getJSONArray("ids")
        require(ids.length() in 1..100)
        val changed = repository.reorderQueuedGroup((0 until ids.length()).map { ids.getString(it) }.toSet(),
            body.getString("target"), body.optBoolean("after"), System.currentTimeMillis())
        return JSONObject().put("changed", changed)
    }

    suspend fun move(body: JSONObject, accessible: (Download) -> Boolean, resolve: (String) -> com.espitman.sdm.storage.CompletedFileMoveCoordinator.Target): JSONObject {
        val array = body.getJSONArray("ids")
        require(array.length() in 1..100) { "Select between 1 and 100 files" }
        val ids = (0 until array.length()).map { array.getString(it) }.toSet()
        require(ids.size == array.length()) { "Duplicate file selection" }
        val results = JSONArray()
        com.espitman.sdm.storage.FolderMutationGate.mutex.withLock {
            check(!com.espitman.sdm.storage.FolderRenameCoordinator.isPending(context)) { "Wait for folder changes to finish" }
            val target = resolve(body.getString("folder"))
            for (id in ids) {
                val record = repository.get(id)
                try {
                    require(record != null && (record.isTorrent || accessible(record))) { "File is unavailable" }
                    val moved = if (record.isTorrent) com.espitman.sdm.storage.CompletedTorrentFolderMoveCoordinator.move(context, id, target, repository)
                        else com.espitman.sdm.storage.CompletedTorrentFolderMoveCoordinator.Result(
                            com.espitman.sdm.storage.CompletedFileMoveCoordinator.move(context, id, target, repository))
                    results.put(JSONObject().put("id", id).put("moved", true).put("name", moved.name).put("warning", moved.warning))
                } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (failure: Exception) { results.put(JSONObject().put("id", id).put("moved", false).put("error",
                    com.espitman.sdm.domain.ErrorReportSanitizer.sanitize(failure.message, 160).ifBlank { "Unable to move file. Check folder access and storage" })) }
            }
        }
        return JSONObject().put("results", results)
    }
}

internal fun readSpeedLimit(input: JSONObject): Long {
    val unit = input.getString("unit")
    require(unit in setOf("KB/s", "MB/s")) { "Invalid speed unit" }
    return IndividualSpeedLimit.parse(input.getString("value"), unit == "MB/s")
        ?: throw IllegalArgumentException("Enter a positive speed limit")
}
