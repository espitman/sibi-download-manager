package com.espitman.sdm.download

import com.espitman.sdm.data.DownloadRepository
import com.espitman.sdm.domain.Download
import com.espitman.sdm.domain.DownloadState
import com.espitman.sdm.domain.DownloadSchedule
import com.espitman.sdm.domain.DownloadUrl
import com.espitman.sdm.domain.DownloadUrlResult
import com.espitman.sdm.domain.ErrorReportSanitizer
import com.espitman.sdm.domain.matchDownloadHistory
import com.espitman.sdm.domain.requiresCopyDecision
import com.espitman.sdm.network.DownloadMetadata
import com.espitman.sdm.network.DownloadMetadataResult
import com.espitman.sdm.network.DownloadMetadataRetriever
import com.espitman.sdm.network.BrowserRequestContextRegistry
import com.espitman.sdm.network.ScopedRequestContext
import com.espitman.sdm.storage.AppPrivateDestinationAllocator
import com.espitman.sdm.storage.DestinationAllocator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

sealed interface SubmissionResult {
    data class Success(val download: Download) : SubmissionResult
    data class Failure(val message: String, val cause: Throwable? = null) : SubmissionResult
}

fun interface DirectoryProvider {
    fun getDownloadsDirectory(): File
}

fun interface TransferStarter {
    fun startTransfer(download: Download, tempFile: File)
}

fun interface IdFactory {
    fun createId(): String

    object Default : IdFactory {
        override fun createId(): String = UUID.randomUUID().toString()
    }
}

class DownloadSubmissionCoordinator(
    private val metadataRetriever: DownloadMetadataRetriever,
    private val repository: DownloadRepository,
    private val directoryProvider: DirectoryProvider,
    private val queueScheduler: DownloadQueueScheduler,
    private val clock: Clock = Clock.SystemClock,
    private val idFactory: IdFactory = IdFactory.Default,
    private val groupFolder: ((String?, String, List<String>) -> DestinationAllocator)? = null,
    private val groups: com.espitman.sdm.data.DownloadGroups? = null,
    private val destinationAllocator: DestinationAllocator = AppPrivateDestinationAllocator(
        directory = { directoryProvider.getDownloadsDirectory() },
    ),
) {
    private val dedupeMutex = Mutex()
    private class Identity(private val value: Any?) {
        override fun equals(other: Any?) = other is Identity && value === other.value
        override fun hashCode() = System.identityHashCode(value)
    }

    private data class SubmissionKey(
        val url: String, val startNow: Boolean, val schedule: DownloadSchedule?, val limit: Long?,
        val groupName: String, val requestedName: String?, val held: Boolean, val allocator: Identity, val session: Identity, val approvedCopyIds: Set<String>,
    )

    private val inFlightSubmissions = mutableMapOf<SubmissionKey, Deferred<SubmissionResult>>()

    suspend fun submit(
        url: String,
        startNow: Boolean,
        requestContext: ScopedRequestContext? = null,
        schedule: DownloadSchedule? = null,
        deferUntilResumed: Boolean = false,
        destinationAllocatorOverride: DestinationAllocator? = null,
        speedLimitBytesPerSecond: Long? = null,
        approvedCopyIds: Set<String> = emptySet(),
        groupName: String = "",
        requestedName: String? = null,
    ): SubmissionResult {
        require(speedLimitBytesPerSecond == null || speedLimitBytesPerSecond > 0) { "Enter a positive speed limit" }
        if (requestedName != null && !com.espitman.sdm.domain.BatchGenerator.safeName(requestedName))
            return SubmissionResult.Failure("Invalid filename or path")
        val trimmedUrl = url.trim()
        val validatedUrl = when (val validation = DownloadUrl.validate(trimmedUrl)) {
            is DownloadUrlResult.Valid -> validation.url
            is DownloadUrlResult.Invalid -> {
                return SubmissionResult.Failure(DownloadUrl.errorMessage(validation.error))
            }
        }

        val dedupeKey = SubmissionKey(validatedUrl, startNow, schedule, speedLimitBytesPerSecond,
            groupName.trim(), requestedName, deferUntilResumed, Identity(destinationAllocatorOverride), Identity(requestContext), approvedCopyIds.toSet())
        return coroutineScope {
            var myDeferred: Deferred<SubmissionResult>? = null
            var isLeader = false

            dedupeMutex.withLock {
                val existing = inFlightSubmissions[dedupeKey]
                if (existing != null) {
                    myDeferred = existing
                    isLeader = false
                } else {
                    val newDeferred = async {
                        performSubmission(validatedUrl, requestContext, schedule, deferUntilResumed, destinationAllocatorOverride, speedLimitBytesPerSecond, dedupeKey.approvedCopyIds, dedupeKey.groupName, requestedName)
                    }
                    inFlightSubmissions[dedupeKey] = newDeferred
                    myDeferred = newDeferred
                    isLeader = true
                }
            }

            try {
                myDeferred!!.await()
            } finally {
                if (isLeader) {
                    dedupeMutex.withLock {
                        inFlightSubmissions.remove(dedupeKey)
                    }
                }
            }
        }
    }

    private suspend fun performSubmission(
        validatedUrl: String,
        requestContext: ScopedRequestContext?,
        schedule: DownloadSchedule?,
        deferUntilResumed: Boolean,
        destinationAllocatorOverride: DestinationAllocator?,
        speedLimitBytesPerSecond: Long?,
        approvedCopyIds: Set<String>,
        groupName: String,
        requestedName: String?,
    ): SubmissionResult {
        // 1. Retrieve metadata
        val metadataResult = try {
            if (requestedName != null && requestContext == null && metadataRetriever is com.espitman.sdm.network.HttpDownloadMetadataRetriever)
                metadataRetriever.rangeMetadata(validatedUrl)
            else metadataRetriever.retrieve(validatedUrl, requestContext)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (e: Throwable) {
            val msg = ErrorReportSanitizer.sanitize(
                e.message?.takeIf { it.isNotBlank() } ?: "Network error retrieving metadata",
            ).ifBlank { "Network error retrieving metadata" }
            return SubmissionResult.Failure(msg, e)
        }

        val metadata: DownloadMetadata = when (metadataResult) {
            is DownloadMetadataResult.Success -> metadataResult.metadata
            is DownloadMetadataResult.Failure -> {
                val msg = ErrorReportSanitizer.sanitize(metadataResult.message)
                    .ifBlank { "Unable to retrieve download metadata" }
                return SubmissionResult.Failure(msg, metadataResult.cause)
            }
        }

        return com.espitman.sdm.storage.FolderMutationGate.mutex.withLock {
            if (com.espitman.sdm.storage.FolderRenameCoordinator.operationPending) return@withLock SubmissionResult.Failure("Finish folder access in Settings before adding downloads.")
            // All HTTP submissions hold this gate through insert and publication of the new record.
            // A second caller may have finished its metadata request with different queue options.
            if (requestContext == null) {
                repository.awaitInitialized()
                val matches = withContext(Dispatchers.IO) {
                    matchDownloadHistory(listOf(validatedUrl), repository.downloads.value, false) {
                        BrowserRequestContextRegistry.get(it) != null
                    }[validatedUrl].orEmpty()
                }
                if (requiresCopyDecision(matches, approvedCopyIds)) {
                    return@withLock SubmissionResult.Failure("Already added. Choose Skip or Separate copy.")
                }
            }
            // 2. Determine target directory and atomically reserve .part file
            var reservedTempFile: File? = null
            var persistedDownloadId: String? = null
            try {
                val prepared = groups?.prepare(groupName)
                val group = prepared?.first
                val site = com.espitman.sdm.data.SiteProfiles.match(validatedUrl)
                val allocated = withContext(Dispatchers.IO) {
                    val saved = if (destinationAllocatorOverride == null && prepared != null &&
                        (prepared.first.folder != null || prepared.second.isNotEmpty()))
                        requireNotNull(groupFolder)(prepared.first.folder, prepared.first.folderLabel, prepared.second) else null
                    val target = destinationAllocatorOverride ?: saved ?: site?.folder?.let {
                        requireNotNull(groupFolder)(it, site.label, emptyList())
                    } ?: destinationAllocator
                    target.allocate(requestedName ?: (site?.prefix.orEmpty() + metadata.suggestedFilename), metadata.contentType)
                }
                reservedTempFile = allocated.partFile
                require(requestedName == null || allocated.fileName == requestedName) { "Filename already used. Change the name and retry." }

                val now = clock.currentTimeMillis()
                val downloadId = idFactory.createId()

                val download = Download(
                    id = downloadId,
                    url = if (site == null) metadata.url else validatedUrl,
                    sourceKey = if (requestContext != null) com.espitman.sdm.domain.SESSION_ONLY
                        else com.espitman.sdm.domain.sourceKey(validatedUrl),
                    fileName = allocated.fileName,
                    mimeType = metadata.contentType,
                    etag = metadata.etag,
                    lastModified = metadata.lastModified,
                    destinationPath = allocated.destinationPath,
                    totalBytes = metadata.contentLength,
                    downloadedBytes = 0L,
                    state = if (deferUntilResumed) DownloadState.PAUSED else DownloadState.QUEUED,
                    error = null,
                    priority = 0,
                    sortOrder = now,
                    createdAtEpochMillis = now,
                    updatedAtEpochMillis = now,
                    startedAtEpochMillis = null,
                    completedAtEpochMillis = null,
                    acceptsRanges = metadata.acceptsRanges,
                    referenceSha256 = metadata.referenceSha256,
                    destinationTreeUri = allocated.destinationTreeUri,
                    destinationDisplayLabel = allocated.destinationDisplayLabel,
                    destinationParentDocumentUri = allocated.destinationParentDocumentUri,
                    schedule = schedule ?: group?.schedule,
                    speedLimitBytesPerSecond = speedLimitBytesPerSecond,
                )

                // Persist a held download as PAUSED so unrelated scheduler events cannot start it.
                if (groupName.isNotBlank()) requireNotNull(groups).assign(groupName, listOf(downloadId))
                repository.insert(download)
                persistedDownloadId = downloadId
                BrowserRequestContextRegistry.put(downloadId, requestContext)

                if (!deferUntilResumed) queueScheduler.schedule()

                return@withLock SubmissionResult.Success(download)
            } catch (cancellation: CancellationException) {
                // If cancelled, rollback database insertion and clean up temp file
                if (persistedDownloadId != null) {
                    BrowserRequestContextRegistry.remove(persistedDownloadId)
                    try {
                        repository.delete(persistedDownloadId)
                    } catch (_: Throwable) {
                        // Ignore rollback failure
                    }
                }
                cleanupTempFile(reservedTempFile)
                throw cancellation
            } catch (e: Throwable) {
                // On pre-insert, insert, or transfer starter errors, clean up inserted record and temp file
                if (persistedDownloadId != null) {
                    BrowserRequestContextRegistry.remove(persistedDownloadId)
                    try {
                        repository.delete(persistedDownloadId)
                    } catch (_: Throwable) {
                        // Ignore rollback failure
                    }
                }
                cleanupTempFile(reservedTempFile)
                val msg = ErrorReportSanitizer.sanitize(
                    e.message?.takeIf { it.isNotBlank() } ?: "Failed to submit download",
                ).ifBlank { "Failed to submit download" }
                return@withLock SubmissionResult.Failure(msg, e)
            }
        }
    }

    private fun cleanupTempFile(file: File?) {
        if (file != null && file.exists()) {
            try {
                file.delete()
            } catch (_: Throwable) {
                // Ignore cleanup error
            }
        }
    }
}
