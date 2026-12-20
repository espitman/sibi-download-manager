package com.espitman.sdm.data

import android.content.Context
import com.espitman.sdm.domain.*
import com.espitman.sdm.storage.*
import kotlinx.coroutines.*

internal fun groupSpeed(text: String): Long? {
    if (text.isBlank()) return null
    require(text.trim().matches(Regex("[0-9]{1,5}([.][0-9]{1,6})?"))) { "Enter a speed in MB/s" }
    val mb = text.trim().toBigDecimalOrNull()
    require(mb != null && mb >= "0.001".toBigDecimal() && mb <= 10000.toBigDecimal()) { "Enter 0.001–10000 MB/s or leave blank" }
    return mb.movePointRight(6).toLong()
}

internal fun speedDraft(value: Long?) = value?.toBigDecimal()?.movePointLeft(6)?.stripTrailingZeros()?.toPlainString().orEmpty()

internal suspend fun saveGroupPreferences(context: Context, group: DownloadGroup, schedule: DownloadSchedule?,
    folder: String?, label: String, speedText: String, moveCompleted: Boolean, applySchedule: Boolean,
    applyFolder: Boolean): String = withContext(Dispatchers.IO) {
    val limit = groupSpeed(speedText)
    val store = DownloadGroups.get(context)
    val repository = AppRepositories.downloads(context) as SqliteDownloadRepository
    if (moveCompleted) require(folder != null) { "Choose a destination first" }
    if (folder != null && (applyFolder || moveCompleted)) {
        require(PersistableTreeUriGrants(context.contentResolver).hasReadWrite(folder) &&
            DocumentsContractTreeAccess(context.contentResolver).inspect(folder).state == UserTreeState.Writable) {
            "Grant write access to this folder"
        }
    }
    store.edit(group.id) { current ->
        require(current == group) { "Group changed. Reopen settings." }
        current.copy(folder = folder, folderLabel = label, schedule = schedule, speed = limit)
    }
    val failures = mutableListOf<String>()
    for (id in group.members) {
        val row = repository.get(id) ?: continue
        try {
            if (row.state == DownloadState.COMPLETED) {
                if (moveCompleted && (row.destinationTreeUri != folder || row.destinationParentDocumentUri != null)) {
                    require(!row.isTorrent) { "Move torrents from Files" }
                    CompletedFileMoveCoordinator.move(context, id,
                        CompletedFileMoveCoordinator.Target(tree = folder, label = label,
                            document = android.net.Uri.parse(requireNotNull(folder)).let {
                                android.provider.DocumentsContract.buildDocumentUriUsingTree(it,
                                    android.provider.DocumentsContract.getTreeDocumentId(it))
                            }), repository)
                }
            } else if (row.state != DownloadState.CANCELLED) {
                if (applySchedule) repository.updateSchedule(id, schedule, System.currentTimeMillis())
                if (applyFolder && folder != null && row.destinationTreeUri != folder)
                    repository.assignPendingFolder(id, folder, label)
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { failures += "${row.fileName} · ${ErrorReportSanitizer.sanitize(e.message ?: "Unavailable")}" }
    }
    if (applySchedule) AppRepositories.scheduleCoordinator(context).apply()
    if (failures.isEmpty()) "Group settings saved" else failures.joinToString("\n")
}

internal fun savedGroupFolders(context: Context) =
    context.getSharedPreferences("saved_download_folders", 0).all.map { (uri, label) ->
        Triple(java.util.UUID.nameUUIDFromBytes(uri.toByteArray()).toString(), uri, label.toString())
    }
