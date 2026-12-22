package com.espitman.sdm.data

import android.content.ContentValues
import android.content.Context
import com.espitman.sdm.domain.Publication
import com.espitman.sdm.domain.finishPublication
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.espitman.sdm.domain.Download
import com.espitman.sdm.domain.DownloadCancelMutation
import com.espitman.sdm.domain.DownloadFreshRestartMutation
import com.espitman.sdm.domain.DownloadPauseCause
import com.espitman.sdm.domain.DownloadSchedule
import com.espitman.sdm.domain.DownloadPauseMutation
import com.espitman.sdm.domain.DownloadProgressAlignment
import com.espitman.sdm.domain.DownloadMoveToTopMutation
import com.espitman.sdm.domain.DownloadQueueReorderMutation
import com.espitman.sdm.domain.DownloadPriorityMutation
import com.espitman.sdm.domain.DownloadRenameMutation
import com.espitman.sdm.domain.DownloadResumeMutation
import com.espitman.sdm.domain.DownloadRetryFailedMutation
import com.espitman.sdm.domain.DownloadAllMutation
import com.espitman.sdm.domain.PauseQueuedMutation
import com.espitman.sdm.domain.RecoverInterruptedActiveMutation
import com.espitman.sdm.domain.DownloadState
import com.espitman.sdm.domain.DownloadStateMachine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.ZoneId

class SqliteDownloadRepository(
    context: Context,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    databaseName: String = DownloadDatabase.DATABASE_NAME,
    private val localZoneId: ZoneId = ZoneId.systemDefault(),
) : DownloadRepository, PublicationStore, AutoCloseable {
    private val torrentDocuments = com.espitman.sdm.storage.DocumentsContractContentDocuments(context.applicationContext)
    private val torrentStore = com.espitman.sdm.torrent.TorrentStore(context.applicationContext)
    private val database = DownloadDatabase(context, databaseName)
    private val mutex = Mutex()
    private val mutableDownloads = MutableStateFlow<List<Download>>(emptyList())
    private val initialized = CompletableDeferred<Unit>()

    override val downloads: StateFlow<List<Download>> = mutableDownloads.asStateFlow()

    init {
        scope.launch {
            runCatching { mutex.withLock { refreshLocked(database.readableDatabase) } }
                .onSuccess { initialized.complete(Unit) }
                .onFailure { initialized.completeExceptionally(it) }
        }
    }

    override suspend fun awaitInitialized() = initialized.await()

    override suspend fun diagnostics(id: String): String? = onIo {
        awaitInitialized()
        mutex.withLock {
            val db = database.readableDatabase
            val record = queryOne(db, id) ?: return@withLock null
            val totals = db.timings(id) ?: return@withLock if (record.state == DownloadState.QUEUED) {
                TimingTotals(record.createdAtEpochMillis).advance(record.stage(), System.currentTimeMillis()).report()
            } else "No timing data recorded yet"
            totals.advance(record.stage(), System.currentTimeMillis()).report()
        }
    }

    override suspend fun get(id: String): Download? = onIo {
        awaitInitialized()
        mutex.withLock { queryOne(database.readableDatabase, id) }
    }

    override suspend fun schedulingSnapshot(): List<Download> = onIo {
        awaitInitialized()
        mutex.withLock { downloads.value }
    }

    override suspend fun insert(download: Download) = onIo {
        awaitInitialized()
        mutex.withLock {
            check(queryOne(database.readableDatabase, download.id) == null) {
                "Download ${download.id} already exists; use an atomic repository operation to modify it"
            }
            database.writableDatabase.inTransaction { db ->
                db.insertOrThrow(
                    "downloads",
                    null,
                    download.toValues(),
                ).also { check(it != -1L) { "Unable to persist download ${download.id}" } }
            }
            refreshLocked(database.readableDatabase)
        }
    }

    /** The whole restore is serialized with transfer writes and committed once. Existing URLs win. */
    override suspend fun insertUniqueBatch(downloads: List<Download>): List<String> = onIo {
        awaitInitialized()
        mutex.withLock {
            val seen = this.downloads.value.map { it.url }.toMutableSet()
            val added = mutableListOf<String>()
            database.writableDatabase.inTransaction { db ->
                downloads.forEach { download ->
                    if (seen.add(download.url)) {
                        db.insertOrThrow("downloads", null, download.toValues())
                        added += download.id
                    }
                }
            }
            refreshLocked(database.readableDatabase)
            added
        }
    }

    override suspend fun delete(id: String): Boolean = onIo {
        awaitInitialized()
        mutex.withLock {
            val removed = queryOne(database.readableDatabase, id)
            if (removed?.isTorrent == true && removed.state != DownloadState.COMPLETED) {
                val publishedRoot = runCatching { torrentStore.selection(id).rootDocument }.getOrNull()
                if (publishedRoot != null && torrentDocuments.delete(publishedRoot, removed.destinationTreeUri) !is com.espitman.sdm.storage.ContentDocumentMutation.Success)
                    return@withLock false
            }
            val deleted = database.writableDatabase.inTransaction { db ->
                db.delete("downloads", "id = ?", arrayOf(id)) > 0
            }
            if (deleted) {
                com.espitman.sdm.network.BrowserRequestContextRegistry.remove(id)
                if (removed?.isTorrent == true) {
                    if (removed.state != DownloadState.COMPLETED || com.espitman.sdm.storage.DownloadDestinationRef.isContentUri(removed.destinationPath.orEmpty())) runCatching { torrentStore.cleanupWorkingFiles(id) }
                    torrentStore.remove(id)
                }
                refreshLocked(database.readableDatabase)
            }
            deleted
        }
    }

    override suspend fun updateSchedule(id: String, schedule: DownloadSchedule?, nowEpochMillis: Long): Download? =
        onIo {
            awaitInitialized()
            mutex.withLock {
                var updated: Download? = null
                database.writableDatabase.inTransaction { db ->
                    val current = queryOne(db, id) ?: return@inTransaction
                    if (current.state in setOf(DownloadState.COMPLETED, DownloadState.CANCELLED)) return@inTransaction
                    val next = current.copy(
                        schedule = schedule,
                        updatedAtEpochMillis = maxOf(nowEpochMillis, current.updatedAtEpochMillis),
                    )
                    persistIdentity(db, id, next)
                    updated = next
                }
                if (updated != null) refreshLocked(database.readableDatabase)
                updated
            }
        }

    internal suspend fun assignPendingFolder(id: String, tree: String?, label: String, parent: String? = null) = mutate(id) { row ->
        require(row.publication == null && !row.isTorrent && row.state in setOf(
            DownloadState.QUEUED, DownloadState.PAUSED, DownloadState.FAILED)) { "Pause this download first" }
        row.copy(destinationTreeUri = tree, destinationDisplayLabel = label, destinationParentDocumentUri = parent)
    }

    internal suspend fun replaceUsbWait(expected: Download, next: Download): Download = mutate(expected.id) {
        if (it == expected) next else it
    }

    override suspend fun savePublication(id: String, step: Publication): Download = mutate(id) { current ->
        check(current.state == DownloadState.DOWNLOADING && !current.isTorrent)
        check(current.totalBytes == null || current.totalBytes == step.bytes)
        current.copy(publication = step, downloadedBytes = step.bytes)
    }

    override suspend fun completePublication(id: String, step: Publication, now: Long): Download = mutate(id) { current ->
        check(current.state == DownloadState.DOWNLOADING && current.publication == step)
        withSessionScope(current.finishPublication(now))
    }

    private fun withSessionScope(record: Download): Download =
        if (record.sourceKey == null && com.espitman.sdm.network.BrowserRequestContextRegistry.get(record.id) != null)
            record.copy(sourceKey = com.espitman.sdm.domain.SESSION_ONLY) else record

    override suspend fun transition(
        id: String,
        to: DownloadState,
        nowEpochMillis: Long,
        error: String?,
    ): Download = mutate(id) { current ->
        val next = DownloadStateMachine.transition(current, to, nowEpochMillis, error)
        if (to == DownloadState.COMPLETED) {
            check(current.publication == null)
            withSessionScope(next)
        } else next
    }

    override suspend fun alignDownloadedBytes(
        id: String,
        fileLengthBytes: Long,
        nowEpochMillis: Long,
    ): Download = mutate(id) { current ->
        DownloadProgressAlignment.apply(current, fileLengthBytes, nowEpochMillis)
    }

    override suspend fun updateProgress(
        id: String,
        downloadedBytes: Long,
        nowEpochMillis: Long,
    ): Download = onIo {
        awaitInitialized()
        mutex.withLock {
            val rows = mutableDownloads.value
            val index = rows.indexOfFirst { it.id == id }
            val updated = database.writableDatabase.inTransaction { db ->
                val current = queryOne(db, id) ?: error("Download $id does not exist")
                val next = com.espitman.sdm.domain.DownloadProgressMutation.apply(current, downloadedBytes, nowEpochMillis)
                val values = ContentValues(3).apply {
                    put("downloaded_bytes", next.downloadedBytes)
                    put("updated_at", next.updatedAtEpochMillis)
                    put("automatic_retry_count", next.automaticRetryCount)
                }
                check(db.update("downloads", values, "id = ?", arrayOf(id)) == 1)
                addDailyTransferLocked(db, current.downloadedBytes, next.downloadedBytes, next.updatedAtEpochMillis)
                next
            }
            // Progress never changes queue order or transfer stage. Publish only after commit.
            if (index >= 0 && rows[index].priority == updated.priority && rows[index].sortOrder == updated.sortOrder) {
                mutableDownloads.value = rows.toMutableList().apply { set(index, updated) }
            } else {
                refreshLocked(database.readableDatabase)
            }
            updated
        }
    }

    override suspend fun pauseAtExactOffset(
        id: String,
        fileLengthBytes: Long,
        nowEpochMillis: Long,
    ): Download? = pauseAtExactOffset(id, fileLengthBytes, nowEpochMillis, pauseCause = null)

    override suspend fun pauseAtExactOffset(
        id: String,
        fileLengthBytes: Long,
        nowEpochMillis: Long,
        pauseCause: DownloadPauseCause?,
    ): Download? = onIo {
        awaitInitialized()
        mutex.withLock {
            var updated: Download? = null
            database.writableDatabase.inTransaction { db ->
                val current = queryOne(db, id) ?: return@inTransaction
                val paused = DownloadPauseMutation.apply(
                    current,
                    fileLengthBytes,
                    nowEpochMillis,
                    pauseCause,
                )
                if (paused === current || paused == current) {
                    updated = current
                    return@inTransaction
                }
                persistDownloadMutation(db, id, current, paused)
                updated = paused
            }
            if (updated != null && updated!!.state == DownloadState.PAUSED) {
                refreshLocked(database.readableDatabase)
            }
            updated
        }
    }

    override suspend fun cancelAtExactOffset(
        id: String,
        fileLengthBytes: Long,
        nowEpochMillis: Long,
    ): Download? = onIo {
        awaitInitialized()
        mutex.withLock {
            var updated: Download? = null
            database.writableDatabase.inTransaction { db ->
                val current = queryOne(db, id) ?: return@inTransaction
                val cancelled = DownloadCancelMutation.apply(current, fileLengthBytes, nowEpochMillis)
                if (cancelled === current || cancelled == current) {
                    updated = current
                    return@inTransaction
                }
                persistDownloadMutation(db, id, current, cancelled)
                updated = cancelled
            }
            if (updated != null && updated!!.state == DownloadState.CANCELLED) {
                refreshLocked(database.readableDatabase)
            }
            updated
        }
    }

    override suspend fun resumePaused(
        id: String,
        nowEpochMillis: Long,
    ): Download? = onIo {
        awaitInitialized()
        mutex.withLock {
            var updated: Download? = null
            database.writableDatabase.inTransaction { db ->
                val current = queryOne(db, id) ?: return@inTransaction
                val queued = DownloadResumeMutation.apply(current, nowEpochMillis) ?: return@inTransaction
                persistDownloadMutation(db, id, current, queued)
                updated = queued
            }
            if (updated != null && updated!!.state == DownloadState.QUEUED) {
                refreshLocked(database.readableDatabase)
            }
            updated
        }
    }

    override suspend fun resumeCancelled(id: String, nowEpochMillis: Long): Download? = onIo {
        awaitInitialized()
        mutex.withLock {
            var updated: Download? = null
            database.writableDatabase.inTransaction { db ->
                val current = queryOne(db, id) ?: return@inTransaction
                if (current.state != DownloadState.CANCELLED) return@inTransaction
                val queued = DownloadStateMachine.transition(
                    current,
                    DownloadState.QUEUED,
                    maxOf(nowEpochMillis, current.updatedAtEpochMillis),
                )
                persistDownloadMutation(db, id, current, queued)
                updated = queued
            }
            if (updated != null) refreshLocked(database.readableDatabase)
            updated
        }
    }

    override suspend fun retryFailed(
        id: String,
        automatic: Boolean,
        nowEpochMillis: Long,
    ): Download? = onIo {
        awaitInitialized()
        mutex.withLock {
            var updated: Download? = null
            database.writableDatabase.inTransaction { db ->
                val current = queryOne(db, id) ?: return@inTransaction
                val queued = DownloadRetryFailedMutation.apply(current, automatic, nowEpochMillis)
                    ?: return@inTransaction
                persistDownloadMutation(db, id, current, queued)
                updated = queued
            }
            if (updated != null && updated!!.state == DownloadState.QUEUED) {
                refreshLocked(database.readableDatabase)
            }
            updated
        }
    }

    override suspend fun requeueForDownloadAll(nowEpochMillis: Long): List<Download> = onIo {
        awaitInitialized()
        mutex.withLock {
            val updated = ArrayList<Download>()
            database.writableDatabase.inTransaction { db ->
                for (current in downloads.value) {
                    val next = DownloadAllMutation.apply(current, nowEpochMillis) ?: continue
                    persistDownloadMutation(db, current.id, current, next)
                    updated += next
                }
            }
            if (updated.isNotEmpty()) {
                refreshLocked(database.readableDatabase)
            }
            updated
        }
    }

    override suspend fun pauseQueuedPreservingOffsets(nowEpochMillis: Long): List<Download> =
        pauseQueuedPreservingOffsets(nowEpochMillis, pauseCause = null)

    override suspend fun pauseQueuedPreservingOffsets(
        nowEpochMillis: Long,
        pauseCause: DownloadPauseCause?,
    ): List<Download> = onIo {
        awaitInitialized()
        mutex.withLock {
            val updated = ArrayList<Download>()
            database.writableDatabase.inTransaction { db ->
                for (current in downloads.value) {
                    val next = PauseQueuedMutation.apply(current, nowEpochMillis, pauseCause) ?: continue
                    persistDownloadMutation(db, current.id, current, next)
                    updated += next
                }
            }
            if (updated.isNotEmpty()) {
                refreshLocked(database.readableDatabase)
            }
            updated
        }
    }

    override suspend fun requeueInterruptedActive(
        id: String,
        nowEpochMillis: Long,
    ): Download? = onIo {
        awaitInitialized()
        mutex.withLock {
            var updated: Download? = null
            database.writableDatabase.inTransaction { db ->
                val current = queryOne(db, id) ?: return@inTransaction
                val queued = RecoverInterruptedActiveMutation.apply(current, nowEpochMillis)
                    ?: return@inTransaction
                persistDownloadMutation(db, id, current, queued)
                updated = queued
            }
            if (updated != null && updated!!.state == DownloadState.QUEUED) {
                refreshLocked(database.readableDatabase)
            }
            updated
        }
    }

    override suspend fun requeueNetworkPolicyPaused(nowEpochMillis: Long) =
        requeuePolicy(nowEpochMillis, DownloadPauseCause.NETWORK_POLICY)

    override suspend fun requeueBatteryPaused(nowEpochMillis: Long) =
        requeuePolicy(nowEpochMillis, DownloadPauseCause.BATTERY)

    private suspend fun requeuePolicy(nowEpochMillis: Long, cause: DownloadPauseCause): List<Download> = onIo {
        awaitInitialized()
        mutex.withLock {
            val updated = ArrayList<Download>()
            database.writableDatabase.inTransaction { db ->
                for (current in downloads.value) {
                    if (current.pauseCause != cause) continue
                    val next = DownloadResumeMutation.apply(current, nowEpochMillis) ?: continue
                    persistDownloadMutation(db, current.id, current, next)
                    updated += next
                }
            }
            if (updated.isNotEmpty()) {
                refreshLocked(database.readableDatabase)
            }
            updated
        }
    }

    override suspend fun togglePriority(
        id: String,
        nowEpochMillis: Long,
    ): Download? = onIo {
        awaitInitialized()
        mutex.withLock {
            var updated: Download? = null
            var changed = false
            database.writableDatabase.inTransaction { db ->
                val current = queryOne(db, id) ?: return@inTransaction
                val next = DownloadPriorityMutation.toggle(current, nowEpochMillis)
                if (next === current || next == current) {
                    updated = current
                    return@inTransaction
                }
                persistDownloadMutation(db, id, current, next)
                updated = next
                changed = true
            }
            if (changed) {
                refreshLocked(database.readableDatabase)
            }
            updated
        }
    }

    override suspend fun moveToTop(
        id: String,
        nowEpochMillis: Long,
    ): Download? = onIo {
        awaitInitialized()
        mutex.withLock {
            var updated: Download? = null
            var changed = false
            database.writableDatabase.inTransaction { db ->
                val current = queryOne(db, id) ?: return@inTransaction
                val peers = queryQueuedSamePriority(db, current.priority)
                val nextRecords = DownloadMoveToTopMutation.apply(current, peers, nowEpochMillis)
                if (nextRecords.isEmpty()) {
                    updated = current
                    return@inTransaction
                }
                val previousById = peers.associateBy { it.id } + (current.id to current)
                for (next in nextRecords) {
                    val previous = previousById.getValue(next.id)
                    check(previous.priority == next.priority)
                    check(previous.downloadedBytes == next.downloadedBytes)
                    check(previous.state == next.state)
                    persistIdentity(db, next.id, next)
                }
                updated = nextRecords.first { it.id == id }
                changed = true
            }
            if (changed) {
                refreshLocked(database.readableDatabase)
            }
            updated
        }
    }

    override suspend fun reorderQueued(
        sourceId: String,
        targetId: String,
        placeAfter: Boolean,
        nowEpochMillis: Long,
    ): Boolean = reorderQueuedGroup(setOf(sourceId), targetId, placeAfter, nowEpochMillis)

    override suspend fun moveQueuedGroupToTop(sourceIds: Set<String>, nowEpochMillis: Long): Boolean = onIo {
        awaitInitialized()
        mutex.withLock {
            var changed=false
            database.writableDatabase.inTransaction { db ->
                val current=queryUnfinished(db)
                val next=DownloadQueueReorderMutation.groupToTop(current,sourceIds,nowEpochMillis)
                persistOrder(db, next)
                changed=next.isNotEmpty()
            }
            if(changed)refreshLocked(database.readableDatabase)
            changed
        }
    }

    override suspend fun reorderQueuedGroup(
        sourceIds: Set<String>, targetId: String, placeAfter: Boolean, nowEpochMillis: Long,
    ): Boolean = onIo {
        awaitInitialized()
        mutex.withLock {
            var changed = false
            database.writableDatabase.inTransaction { db ->
                val queued = queryUnfinished(db)
                val next = DownloadQueueReorderMutation.applyGroup(
                    queued, sourceIds, targetId, placeAfter, nowEpochMillis,
                )
                if (next.isEmpty()) return@inTransaction
                val previousById = queued.associateBy { it.id }
                next.forEach { download ->
                    val previous = previousById.getValue(download.id)
                    check(previous.state == download.state && previous.downloadedBytes == download.downloadedBytes)
                }
                persistOrder(db, next.filter { it !== previousById[it.id] })
                changed = true
            }
            if (changed) refreshLocked(database.readableDatabase)
            changed
        }
    }

    override suspend fun renameRecord(
        id: String,
        fileName: String,
        destinationPath: String,
        nowEpochMillis: Long,
    ): Download = onIo {
        awaitInitialized()
        mutex.withLock {
            lateinit var updated: Download
            var changed = false
            database.writableDatabase.inTransaction { db ->
                val current = queryOne(db, id) ?: error("Download $id does not exist")
                updated = DownloadRenameMutation.apply(current, fileName, destinationPath, nowEpochMillis)
                check(current.downloadedBytes == updated.downloadedBytes)
                if (updated != current) {
                    persistIdentity(db, id, updated)
                    changed = true
                }
            }
            if (changed) {
                refreshLocked(database.readableDatabase)
            }
            updated
        }
    }

    override suspend fun refreshLink(id: String, expected: Download,
        metadata: com.espitman.sdm.network.DownloadMetadata, restart: Boolean, now: Long): Download = onIo {
        awaitInitialized()
        mutex.withLock {
            var backup: java.io.File? = null
            var part: java.io.File? = null
            lateinit var updated: Download
            try {
                database.writableDatabase.inTransaction { db ->
                    val current = queryOne(db, id) ?: error("Download no longer exists")
                    check(current.url == expected.url && current.downloadedBytes == expected.downloadedBytes &&
                        current.etag == expected.etag && current.totalBytes == expected.totalBytes) {
                        "Download changed. Check the link again."
                    }
                    val replacement = com.espitman.sdm.domain.DownloadLinkRefresh.replacement(current, metadata, restart, now)
                    updated = if (com.espitman.sdm.network.BrowserRequestContextRegistry.get(id) != null)
                        replacement.copy(sourceKey = com.espitman.sdm.domain.SESSION_ONLY) else replacement
                    current.destinationPath?.let { path ->
                        part = com.espitman.sdm.download.DownloadPartFile.forDestination(java.io.File(path))
                    }
                    if (restart && part?.exists() == true) {
                        backup = java.io.File(part!!.parentFile, part!!.name + ".refresh-" + java.util.UUID.randomUUID())
                        check(part!!.renameTo(backup!!)) { "Unable to reset the partial file" }
                    }
                    persistDownloadMutation(db, id, current, updated)
                }
            } catch (failure: Throwable) {
                backup?.let { check(it.renameTo(part!!)) { "Unable to restore the partial file" } }
                throw failure
            }
            backup?.delete()
            refreshLocked(database.readableDatabase)
            updated
        }
    }

    override suspend fun resizeTorrent(id: String, bytes: Long): Download = mutate(id) { current ->
        require(current.isTorrent && current.state != DownloadState.COMPLETED && bytes >= 0)
        current.copy(totalBytes = bytes, downloadedBytes = current.downloadedBytes.coerceAtMost(bytes))
    }

    override suspend fun updateSpeedLimit(id: String, bytesPerSecond: Long?, now: Long): Download = mutate(id) { current ->
        require(bytesPerSecond == null || bytesPerSecond > 0)
        current.copy(speedLimitBytesPerSecond = bytesPerSecond, updatedAtEpochMillis = maxOf(now, current.updatedAtEpochMillis))
    }

    override suspend fun beginFreshRestart(
        id: String,
        nowEpochMillis: Long,
        etag: String?,
        lastModified: String?,
        totalBytes: Long?,
    ): Download = mutate(id) { current ->
        DownloadFreshRestartMutation.apply(
            current = current,
            nowEpochMillis = nowEpochMillis,
            etag = etag,
            lastModified = lastModified,
            totalBytes = totalBytes,
        )
    }

    /** Remap every affected destination in one transaction; transfer state/offset/order stay intact. */
    suspend fun remapFolderDestinations(map: (Download) -> Download) = onIo {
        awaitInitialized()
        mutex.withLock {
            database.writableDatabase.inTransaction { db ->
                downloads.value.forEach { current ->
                    val next = map(current)
                    if (next != current) persistDownloadMutation(db, current.id, current, next)
                }
            }
            refreshLocked(database.readableDatabase)
        }
    }

    override suspend fun relocateCompleted(
        id: String,
        expectedSource: String,
        destinationPath: String,
        destinationTreeUri: String?,
        destinationDisplayLabel: String?,
        nowEpochMillis: Long,
    ): Download = mutate(id) { current ->
        require(current.state == DownloadState.COMPLETED && current.destinationPath == expectedSource) {
            "File changed while moving. Try again"
        }
        require(destinationPath.isNotBlank()) { "Destination path cannot be blank" }
        require(destinationTreeUri == null || destinationTreeUri.isNotBlank()) { "Destination tree URI cannot be blank" }
        require(destinationDisplayLabel == null || destinationDisplayLabel.isNotBlank()) { "Destination label cannot be blank" }
        current.copy(destinationPath = destinationPath, destinationTreeUri = destinationTreeUri,
            destinationParentDocumentUri = null,
            destinationDisplayLabel = destinationDisplayLabel, updatedAtEpochMillis = maxOf(nowEpochMillis, current.updatedAtEpochMillis))
    }

    override suspend fun updateDestination(
        id: String,
        destinationPath: String,
        destinationTreeUri: String?,
        destinationDisplayLabel: String?,
        fileName: String,
        nowEpochMillis: Long,
    ): Download = mutate(id) { current ->
        require(current.state == DownloadState.DOWNLOADING) {
            "Destination can only be published while downloading"
        }
        require(destinationPath.isNotBlank()) { "Destination path cannot be blank" }
        require(fileName.isNotBlank()) { "Filename cannot be blank" }
        require('/' !in fileName && '\\' !in fileName) { "Filename cannot contain path separators" }
        require(destinationTreeUri == null || destinationTreeUri.isNotBlank()) {
            "Destination tree URI cannot be blank"
        }
        require(destinationDisplayLabel == null || destinationDisplayLabel.isNotBlank()) {
            "Destination display label cannot be blank"
        }
        current.copy(
            fileName = fileName,
            destinationPath = destinationPath,
            destinationTreeUri = destinationTreeUri,
            destinationParentDocumentUri = current.destinationParentDocumentUri.takeIf { destinationTreeUri == current.destinationTreeUri },
            destinationDisplayLabel = destinationDisplayLabel,
            updatedAtEpochMillis = maxOf(nowEpochMillis, current.updatedAtEpochMillis),
        )
    }

    private suspend fun mutate(id: String, update: (Download) -> Download): Download = onIo {
        awaitInitialized()
        mutex.withLock {
            lateinit var updated: Download
            database.writableDatabase.inTransaction { db ->
                val current = queryOne(db, id) ?: error("Download $id does not exist")
                updated = update(current)
                persistDownloadMutation(db, id, current, updated)
            }
            refreshLocked(database.readableDatabase)
            updated
        }
    }

    override suspend fun transferredBytesForLocalDay(
        nowEpochMillis: Long,
        zoneId: ZoneId,
    ): Long = onIo {
        awaitInitialized()
        mutex.withLock {
            queryDailyTotal(database.readableDatabase, DailyTransferAccounting.dayKey(nowEpochMillis, zoneId))
        }
    }

    private fun persistDownloadMutation(
        db: SQLiteDatabase,
        id: String,
        current: Download,
        next: Download,
    ) {
        check(db.update("downloads", next.toValues(), "id = ?", arrayOf(id)) == 1) {
            "Concurrent update failed for download $id"
        }
        db.recordStage(current, next, System.currentTimeMillis())
        addDailyTransferLocked(db, current.downloadedBytes, next.downloadedBytes, next.updatedAtEpochMillis)
    }

    private fun persistOrder(db: SQLiteDatabase, rows: List<Download>) {
        db.compileStatement("UPDATE downloads SET priority=?,sort_order=?,updated_at=? WHERE id=?").use { statement ->
            for (row in rows) {
                statement.bindLong(1, row.priority.toLong())
                statement.bindLong(2, row.sortOrder)
                statement.bindLong(3, row.updatedAtEpochMillis)
                statement.bindString(4, row.id)
                check(statement.executeUpdateDelete() == 1)
            }
        }
    }

    private fun persistIdentity(db: SQLiteDatabase, id: String, next: Download) {
        check(db.update("downloads", next.toValues(), "id = ?", arrayOf(id)) == 1) {
            "Concurrent update failed for download $id"
        }
    }

    private fun addDailyTransferLocked(
        db: SQLiteDatabase,
        previousBytes: Long,
        nextBytes: Long,
        atEpochMillis: Long,
    ) {
        val delta = DailyTransferAccounting.positiveDelta(previousBytes, nextBytes)
        if (delta == 0L) return
        val dayKey = DailyTransferAccounting.dayKey(atEpochMillis, localZoneId)
        val total = DailyTransferAccounting.saturatingAdd(queryDailyTotal(db, dayKey), delta)
        val values = ContentValues().apply {
            put("day_key", dayKey)
            put("transferred_bytes", total)
        }
        if (db.update("daily_transfer_totals", values, "day_key = ?", arrayOf(dayKey)) == 0) {
            check(db.insertOrThrow("daily_transfer_totals", null, values) != -1L) {
                "Unable to persist daily transfer total for $dayKey"
            }
        }
    }

    private fun queryDailyTotal(db: SQLiteDatabase, dayKey: String): Long =
        db.query(
            "daily_transfer_totals",
            arrayOf("transferred_bytes"),
            "day_key = ?",
            arrayOf(dayKey),
            null,
            null,
            null,
            "1",
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else 0L }

    private fun refreshLocked(db: SQLiteDatabase) {
        mutableDownloads.value = db.query(
            "downloads",
            COLUMNS,
            null,
            null,
            null,
            null,
            "priority DESC, sort_order ASC, created_at ASC, id ASC",
        ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.toDownload()) } }
    }

    private fun queryQueuedSamePriority(db: SQLiteDatabase, priority: Int): List<Download> = db.query(
        "downloads",
        COLUMNS,
        "state = ? AND priority = ?",
        arrayOf(DownloadState.QUEUED.name, priority.toString()),
        null,
        null,
        null,
    ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.toDownload()) } }

    private fun queryUnfinished(db: SQLiteDatabase): List<Download> = db.query(
        "downloads", COLUMNS, "state != ?", arrayOf(DownloadState.COMPLETED.name),
        null, null, "priority DESC, sort_order ASC, created_at ASC, id ASC",
    ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.toDownload()) } }

    private fun queryOne(db: SQLiteDatabase, id: String): Download? = db.query(
        "downloads",
        COLUMNS,
        "id = ?",
        arrayOf(id),
        null,
        null,
        null,
        "1",
    ).use { cursor -> if (cursor.moveToFirst()) cursor.toDownload() else null }

    override fun close() = database.close()

    private suspend fun <T> onIo(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }

    private companion object {
        val COLUMNS = arrayOf(
            "id", "url", "source_key", "publication", "file_name", "mime_type", "etag", "last_modified", "destination_path", "total_bytes",
            "downloaded_bytes", "state", "error", "priority", "sort_order", "created_at", "updated_at",
            "started_at", "completed_at", "accepts_ranges", "reference_sha256", "automatic_retry_count", "failed_at",
            "destination_tree_uri", "destination_display_label", "destination_parent_document_uri", "pause_cause",
            "schedule_kind", "schedule_start_epoch", "schedule_end_epoch",
            "schedule_start_minute", "schedule_end_minute", "schedule_zone_id", "speed_limit_bytes_per_second",
        )
    }
}

private inline fun <T> SQLiteDatabase.inTransaction(block: (SQLiteDatabase) -> T): T {
    beginTransaction()
    return try {
        block(this).also { setTransactionSuccessful() }
    } finally {
        endTransaction()
    }
}

private fun Download.toValues() = ContentValues().apply {
    put("id", id)
    put("url", url)
    put("file_name", fileName)
    putNullable("mime_type", mimeType)
    putNullable("etag", etag)
    putNullable("last_modified", lastModified)
    putNullable("destination_path", destinationPath)
    putNullable("total_bytes", totalBytes)
    put("downloaded_bytes", downloadedBytes)
    put("state", state.name)
    putNullable("error", error)
    put("priority", priority)
    put("sort_order", sortOrder)
    put("created_at", createdAtEpochMillis)
    put("updated_at", updatedAtEpochMillis)
    putNullable("started_at", startedAtEpochMillis)
    putNullable("completed_at", completedAtEpochMillis)
    putNullable("accepts_ranges", acceptsRanges)
    putNullable("reference_sha256", referenceSha256)
    put("automatic_retry_count", automaticRetryCount)
    putNullable("failed_at", failedAtEpochMillis)
    putNullable("destination_tree_uri", destinationTreeUri)
    putNullable("source_key", sourceKey)
    putNullable("publication", publication?.encode())
    putNullable("destination_parent_document_uri", destinationParentDocumentUri)
    putNullable("destination_display_label", destinationDisplayLabel)
    putNullable("pause_cause", pauseCause?.name)
    putNullable("schedule_kind", schedule?.kind?.name)
    putNullable("schedule_start_epoch", schedule?.startEpochMillis)
    putNullable("schedule_end_epoch", schedule?.endEpochMillis)
    putNullable("schedule_start_minute", schedule?.startMinuteOfDay)
    putNullable("schedule_end_minute", schedule?.endMinuteOfDay)
    putNullable("schedule_zone_id", schedule?.zoneId)
    putNullable("speed_limit_bytes_per_second", speedLimitBytesPerSecond)
}

private fun ContentValues.putNullable(key: String, value: String?) {
    if (value == null) putNull(key) else put(key, value)
}

private fun ContentValues.putNullable(key: String, value: Long?) {
    if (value == null) putNull(key) else put(key, value)
}

private fun ContentValues.putNullable(key: String, value: Boolean?) {
    if (value == null) putNull(key) else put(key, if (value) 1 else 0)
}

private fun ContentValues.putNullable(key: String, value: Int?) {
    if (value == null) putNull(key) else put(key, value)
}

private fun Cursor.toDownload() = Download(
    speedLimitBytesPerSecond = nullableLong("speed_limit_bytes_per_second"),
    id = getString(getColumnIndexOrThrow("id")),
    url = getString(getColumnIndexOrThrow("url")),
    fileName = getString(getColumnIndexOrThrow("file_name")),
    sourceKey = nullableString("source_key"),
    publication = nullableString("publication")?.let { Publication.decode(it) },
    mimeType = nullableString("mime_type"),
    etag = nullableString("etag"),
    lastModified = nullableString("last_modified"),
    destinationPath = nullableString("destination_path"),
    totalBytes = nullableLong("total_bytes"),
    downloadedBytes = getLong(getColumnIndexOrThrow("downloaded_bytes")),
    state = DownloadState.valueOf(getString(getColumnIndexOrThrow("state"))),
    error = nullableString("error"),
    priority = getInt(getColumnIndexOrThrow("priority")),
    sortOrder = getLong(getColumnIndexOrThrow("sort_order")),
    createdAtEpochMillis = getLong(getColumnIndexOrThrow("created_at")),
    updatedAtEpochMillis = getLong(getColumnIndexOrThrow("updated_at")),
    startedAtEpochMillis = nullableLong("started_at"),
    completedAtEpochMillis = nullableLong("completed_at"),
    acceptsRanges = nullableBoolean("accepts_ranges"),
    referenceSha256 = nullableString("reference_sha256"),
    failedAtEpochMillis = getColumnIndexOrThrow("failed_at").let { if (isNull(it)) null else getLong(it) },
    automaticRetryCount = getInt(getColumnIndexOrThrow("automatic_retry_count")),
    destinationTreeUri = nullableString("destination_tree_uri"),
    destinationParentDocumentUri = nullableString("destination_parent_document_uri"),
    destinationDisplayLabel = nullableString("destination_display_label"),
    pauseCause = nullableString("pause_cause")?.let { raw ->
        DownloadPauseCause.entries.find { it.name == raw }
            ?: error("Unknown pause cause: $raw")
    },
    schedule = nullableString("schedule_kind")?.let { kind ->
        DownloadSchedule(
            kind = DownloadSchedule.Kind.valueOf(kind),
            startEpochMillis = nullableLong("schedule_start_epoch"),
            endEpochMillis = nullableLong("schedule_end_epoch"),
            startMinuteOfDay = nullableInt("schedule_start_minute"),
            endMinuteOfDay = nullableInt("schedule_end_minute"),
            zoneId = nullableString("schedule_zone_id"),
        )
    },
)

private fun Cursor.nullableString(column: String): String? =
    getColumnIndexOrThrow(column).let { if (isNull(it)) null else getString(it) }

private fun Cursor.nullableLong(column: String): Long? =
    getColumnIndexOrThrow(column).let { if (isNull(it)) null else getLong(it) }

private fun Cursor.nullableInt(column: String): Int? =
    getColumnIndexOrThrow(column).let { if (isNull(it)) null else getInt(it) }

private fun Cursor.nullableBoolean(column: String): Boolean? =
    getColumnIndexOrThrow(column).let { if (isNull(it)) null else getInt(it) != 0 }
