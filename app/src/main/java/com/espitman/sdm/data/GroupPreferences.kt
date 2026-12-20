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
    applyFolder: Boolean, inheritFolder: Boolean, inheritSchedule: Boolean, inheritSpeed: Boolean,
    mirror: Boolean): String = withContext(Dispatchers.IO) {
    val limit = groupSpeed(speedText)
    val store = DownloadGroups.get(context)
    val old = GroupTree(store.groups.value)
    val next = group.copy(folder = folder, folderLabel = label, schedule = schedule, speed = limit,
        inheritFolder = inheritFolder, inheritSchedule = inheritSchedule, inheritSpeed = inheritSpeed, mirror = mirror)
    val proposed = GroupTree(old.rows.map { if (it.id == group.id) next else it })
    val target = proposed.resolved(next).folder
    proposed.branch(next).forEach { validateDirectoryNames(proposed.directories(it)) }
    if (moveCompleted) require(target != null) { "Choose a destination first" }
    if (target != null && (applyFolder || moveCompleted)) {
        require(PersistableTreeUriGrants(context.contentResolver).hasReadWrite(target) &&
            DocumentsContractTreeAccess(context.contentResolver).inspect(target).state == UserTreeState.Writable) {
            "Grant write access to this folder"
        }
    }
    store.edit(group.id) { current ->
        require(current == group) { "Group changed. Reopen settings." }
        next
    }
    syncGroupMembers(context, old, next.id, moveCompleted, applySchedule, applyFolder)
}

internal suspend fun syncGroupMembers(context: Context, old: GroupTree, id: String,
    moveCompleted: Boolean = false, applySchedule: Boolean = false, applyFolder: Boolean = false): String = withContext(Dispatchers.IO) {
    val repository = AppRepositories.downloads(context) as SqliteDownloadRepository
    val tree = GroupTree(DownloadGroups.get(context).groups.value)
    val failures = mutableListOf<String>()
    var reschedule = false
    val previous = old.rows.flatMap { g -> g.members.map { it to g } }.toMap()
    for (group in tree.branch(tree.get(id))) {
        val effective = tree.resolved(group)
        val moveBranch = moveCompleted && tree.chain(group).dropWhile { it.id != id }.drop(1).all { it.inheritFolder }
        val path = tree.directories(group)
        val location = effective.folder?.let { PersistedSaveLocation(it, effective.folderLabel) }
            ?: AppRepositories.saveLocation(context).current()
        val folder = location.treeUri
        val label = (listOf(location.displayLabel) + path).joinToString(" / ")
        val parent by lazy { folder?.let { groupDocument(context, it, path) } }
        for (member in group.members) {
            val prior = previous[member]
            val before = prior?.let(old::resolved)
            val changeTime = before?.schedule != effective.schedule || (group.id == id && applySchedule)
            val changeFolder = before?.folder != effective.folder || prior?.let(old::directories).orEmpty() != path ||
                (group.id == id && applyFolder)
            if (!changeTime && !changeFolder && !moveBranch) continue
            val row = repository.get(member) ?: continue
            try {
                if (row.state == DownloadState.COMPLETED) {
                    if (moveBranch && folder != null && (row.destinationTreeUri != folder || row.destinationParentDocumentUri != parent)) {
                        require(!row.isTorrent) { "Move torrents from Files" }
                        CompletedFileMoveCoordinator.move(context, member,
                            CompletedFileMoveCoordinator.Target(tree = folder, label = label,
                                document = parent?.let(android.net.Uri::parse) ?: android.net.Uri.parse(folder).let {
                                    android.provider.DocumentsContract.buildDocumentUriUsingTree(it,
                                        android.provider.DocumentsContract.getTreeDocumentId(it))
                                }), repository)
                    }
                } else if (row.state != DownloadState.CANCELLED) {
                    if (changeTime) {
                        repository.updateSchedule(member, effective.schedule, System.currentTimeMillis())
                        reschedule = true
                    }
                    if (changeFolder) {
                        require(folder != null || (row.destinationTreeUri == null && path.isEmpty())) {
                            "App folder changes apply to new downloads only"
                        }
                        if (row.destinationTreeUri != folder || row.destinationParentDocumentUri != parent)
                            repository.assignPendingFolder(member, folder, label, parent)
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { failures += "${row.fileName} · ${ErrorReportSanitizer.sanitize(e.message ?: "Unavailable")}" }
        }
    }
    if (reschedule) AppRepositories.scheduleCoordinator(context).apply()
    if (failures.isEmpty()) "Group settings saved" else failures.joinToString("\n")
}

internal fun savedGroupFolders(context: Context) =
    context.getSharedPreferences("saved_download_folders", 0).all.map { (uri, label) ->
        Triple(java.util.UUID.nameUUIDFromBytes(uri.toByteArray()).toString(), uri, label.toString())
    }
