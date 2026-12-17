package com.espitman.sdm.download

import com.espitman.sdm.data.DownloadRepository
import com.espitman.sdm.domain.Download
import com.espitman.sdm.domain.DownloadFreshRestartMutation
import com.espitman.sdm.domain.DownloadPauseMutation
import com.espitman.sdm.domain.DownloadState
import com.espitman.sdm.domain.DownloadStateMachine
import com.espitman.sdm.network.DownloadMetadata
import com.espitman.sdm.network.DownloadMetadataResult
import com.espitman.sdm.network.DownloadMetadataRetriever
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class DownloadSubmissionCoordinatorTest {

    private lateinit var tempDir: File

    class FakeDownloadRepository : DownloadRepository {
        private val _downloads = MutableStateFlow<List<Download>>(emptyList())
        override val downloads: StateFlow<List<Download>> = _downloads.asStateFlow()

        val insertedDownloads = mutableListOf<Download>()
        var insertFailure: Throwable? = null

        override suspend fun awaitInitialized() {}

        override suspend fun get(id: String): Download? =
            _downloads.value.find { it.id == id }

        override suspend fun insert(download: Download) {
            insertFailure?.let { throw it }
            insertedDownloads.add(download)
            _downloads.value = _downloads.value.filterNot { it.id == download.id } + download
        }

        override suspend fun delete(id: String): Boolean {
            val existed = _downloads.value.any { it.id == id }
            _downloads.value = _downloads.value.filterNot { it.id == id }
            return existed
        }

        override suspend fun transition(
            id: String,
            to: DownloadState,
            nowEpochMillis: Long,
            error: String?,
        ): Download {
            val current = get(id) ?: throw IllegalArgumentException("Download not found: $id")
            val updated = DownloadStateMachine.transition(current, to, nowEpochMillis, error)
            insert(updated)
            return updated
        }

        override suspend fun updateProgress(
            id: String,
            downloadedBytes: Long,
            nowEpochMillis: Long,
        ): Download {
            val current = get(id) ?: throw IllegalArgumentException("Download not found: $id")
            val updated = current.copy(downloadedBytes = downloadedBytes, updatedAtEpochMillis = nowEpochMillis)
            insert(updated)
            return updated
        }

        override suspend fun pauseAtExactOffset(
            id: String,
            fileLengthBytes: Long,
            nowEpochMillis: Long,
        ): Download? {
            val current = get(id) ?: return null
            val paused = DownloadPauseMutation.apply(current, fileLengthBytes, nowEpochMillis)
            if (paused != current) insert(paused)
            return paused
        }

        override suspend fun cancelAtExactOffset(
            id: String,
            fileLengthBytes: Long,
            nowEpochMillis: Long,
        ): Download? {
            val current = get(id) ?: return null
            val cancelled = com.espitman.sdm.domain.DownloadCancelMutation.apply(
                current,
                fileLengthBytes,
                nowEpochMillis,
            )
            if (cancelled != current) insert(cancelled)
            return cancelled
        }

        override suspend fun resumePaused(id: String, nowEpochMillis: Long): Download? {
            val current = get(id) ?: return null
            if (current.state != DownloadState.PAUSED) return null
            val queued = DownloadStateMachine.transition(current, DownloadState.QUEUED, nowEpochMillis)
            insert(queued)
            return queued
        }

        override suspend fun togglePriority(id: String, nowEpochMillis: Long): Download? {
            val current = get(id) ?: return null
            val updated = com.espitman.sdm.domain.DownloadPriorityMutation.toggle(current, nowEpochMillis)
            if (updated != current) insert(updated)
            return updated
        }

        override suspend fun beginFreshRestart(
            id: String,
            nowEpochMillis: Long,
            etag: String?,
            lastModified: String?,
            totalBytes: Long?,
        ): Download {
            val current = get(id) ?: throw IllegalArgumentException("Download not found: $id")
            val updated = DownloadFreshRestartMutation.apply(
                current, nowEpochMillis, etag, lastModified, totalBytes,
            )
            insert(updated)
            return updated
        }
    }

    class FakeClock(private var time: Long = 1000L) : Clock {
        override fun currentTimeMillis(): Long = time
    }

    class FakeMetadataRetriever(
        var result: DownloadMetadataResult = DownloadMetadataResult.Success(
            DownloadMetadata(
                url = "https://example.com/test.zip",
                contentLength = 2048L,
                contentType = "application/zip",
                suggestedFilename = "test.zip",
            )
        )
    ) : DownloadMetadataRetriever {
        val calls = mutableListOf<String>()
        var delayDeferred: CompletableDeferred<Unit>? = null

        override suspend fun retrieve(url: String): DownloadMetadataResult {
            calls.add(url)
            delayDeferred?.await()
            return result
        }
    }

    class FakeTransferStarter : TransferStarter {
        val startedTransfers = mutableListOf<Pair<Download, File>>()
        var startFailure: Throwable? = null

        override fun startTransfer(download: Download, tempFile: File) {
            startFailure?.let { throw it }
            startedTransfers.add(download to tempFile)
        }
    }

    class SequentialIdFactory(private val prefix: String = "dl-") : IdFactory {
        private val counter = AtomicInteger(0)
        override fun createId(): String = "$prefix${counter.incrementAndGet()}"
    }

    private fun coordinator(
        repository: FakeDownloadRepository,
        retriever: FakeMetadataRetriever,
        transferStarter: FakeTransferStarter,
        directoryProvider: DirectoryProvider = DirectoryProvider { tempDir },
        clock: Clock = FakeClock(1000L),
        idFactory: IdFactory = SequentialIdFactory(),
        maxConcurrent: Int = 3,
        destinationAllocator: com.espitman.sdm.storage.DestinationAllocator? = null,
    ): DownloadSubmissionCoordinator {
        val scheduler = DownloadQueueScheduler(
            repository = repository,
            concurrentLimit = { maxConcurrent },
            starter = { download ->
                val destination = download.destinationPath ?: error("missing destination")
                transferStarter.startTransfer(
                    download,
                    DownloadPartFile.forDestination(File(destination)),
                )
            },
            clock = clock,
        )
        return DownloadSubmissionCoordinator(
            metadataRetriever = retriever,
            repository = repository,
            directoryProvider = directoryProvider,
            queueScheduler = scheduler,
            clock = clock,
            idFactory = idFactory,
            destinationAllocator = destinationAllocator
                ?: com.espitman.sdm.storage.AppPrivateDestinationAllocator(
                    directory = { directoryProvider.getDownloadsDirectory() },
                ),
        )
    }

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("coordinator-test").toFile()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun downloadSubmissionPersistsOneRecordAndStartsTransfer() = runBlocking {
        val repository = FakeDownloadRepository()
        val retriever = FakeMetadataRetriever(
            DownloadMetadataResult.Success(
                DownloadMetadata(
                    url = "https://example.com/archive.zip",
                    contentLength = 4096L,
                    contentType = "application/zip",
                    suggestedFilename = "archive.zip",
                )
            )
        )
        val transferStarter = FakeTransferStarter()
        val coordinator = coordinator(
            repository = repository,
            retriever = retriever,
            transferStarter = transferStarter,
            clock = FakeClock(5000L),
        )

        val result = coordinator.submit("https://example.com/archive.zip", startNow = true)
        assertTrue("Expected Success, got $result", result is SubmissionResult.Success)

        val success = result as SubmissionResult.Success
        assertEquals(1, repository.insertedDownloads.size)
        val persisted = repository.insertedDownloads[0]
        assertEquals(success.download.id, persisted.id)
        assertEquals("https://example.com/archive.zip", persisted.url)
        assertEquals("archive.zip", persisted.fileName)
        assertEquals(DownloadState.QUEUED, persisted.state)
        assertEquals(File(tempDir, "archive.zip").absolutePath, persisted.destinationPath)
        assertNull(persisted.destinationTreeUri)
        assertNull(persisted.destinationDisplayLabel)
        assertEquals(4096L, persisted.totalBytes)

        // Final visible file does not exist yet; only .part file was reserved
        assertFalse(File(tempDir, "archive.zip").exists())

        // Transfer engine started exactly once with matching download and temp file
        assertEquals(1, transferStarter.startedTransfers.size)
        assertEquals(persisted.id, transferStarter.startedTransfers[0].first.id)
        val startedTempFile = transferStarter.startedTransfers[0].second
        assertTrue(startedTempFile.exists())
        assertEquals(tempDir.absolutePath, requireNotNull(startedTempFile.parentFile).absolutePath)
        assertTrue(startedTempFile.name.startsWith(".sdm-") && startedTempFile.name.endsWith(".part"))
    }

    @Test
    fun queueSubmissionPersistsOneRecordWithoutStartingTransfer() = runBlocking {
        val repository = FakeDownloadRepository()
        val retriever = FakeMetadataRetriever(
            DownloadMetadataResult.Success(
                DownloadMetadata(
                    url = "https://example.com/document.pdf",
                    contentLength = 1024L,
                    contentType = "application/pdf",
                    suggestedFilename = "document.pdf",
                )
            )
        )
        val transferStarter = FakeTransferStarter()
        val coordinator = coordinator(
            repository = repository,
            retriever = retriever,
            transferStarter = transferStarter,
            clock = FakeClock(7000L),
        )

        val result = coordinator.submit("https://example.com/document.pdf", startNow = false)
        assertTrue("Expected Success, got $result", result is SubmissionResult.Success)

        val success = result as SubmissionResult.Success
        assertEquals(1, repository.insertedDownloads.size)
        val persisted = repository.insertedDownloads[0]
        assertEquals(success.download.id, persisted.id)
        assertEquals(DownloadState.QUEUED, persisted.state)
        assertEquals(File(tempDir, "document.pdf").absolutePath, persisted.destinationPath)

        // Only .part reserved, visible final not created
        assertFalse(File(tempDir, "document.pdf").exists())
        val filesInDir = tempDir.listFiles() ?: emptyArray()
        assertEquals(1, filesInDir.size)
        val reservedPartFile = filesInDir[0]
        assertTrue(reservedPartFile.name.startsWith(".sdm-") && reservedPartFile.name.endsWith(".part"))
        assertTrue(reservedPartFile.exists())

        // Queue goes through the scheduler and starts when a slot is free
        assertEquals(1, transferStarter.startedTransfers.size)
        assertEquals(persisted.id, transferStarter.startedTransfers[0].first.id)
    }

    @Test
    fun submissionOptionsPersistBeforeSchedulerCanStartTransfer() = runBlocking {
        val repository = FakeDownloadRepository()
        val starter = FakeTransferStarter()
        val coordinator = coordinator(repository, FakeMetadataRetriever(
            DownloadMetadataResult.Success(DownloadMetadata(
                url = "https://example.com/options.bin", contentLength = 64L,
                contentType = "application/octet-stream", suggestedFilename = "options.bin",
            )),
        ), starter)
        val immediate = coordinator.submit("https://example.com/options.bin", true,
            speedLimitBytesPerSecond = 96 * 1024L) as SubmissionResult.Success
        assertEquals(96 * 1024L, starter.startedTransfers.single().first.speedLimitBytesPerSecond)
        assertEquals(96 * 1024L, repository.get(immediate.download.id)!!.speedLimitBytesPerSecond)
        val schedule = com.espitman.sdm.domain.DownloadSchedule(
            com.espitman.sdm.domain.DownloadSchedule.Kind.ONCE, startEpochMillis = 10_000L)
        val future = coordinator.submit("https://example.com/future.bin", true,
            schedule = schedule, speedLimitBytesPerSecond = 128 * 1024L) as SubmissionResult.Success
        assertEquals(schedule, repository.get(future.download.id)!!.schedule)
        assertEquals(128 * 1024L, repository.get(future.download.id)!!.speedLimitBytesPerSecond)
        assertEquals(1, starter.startedTransfers.size)
        assertEquals(DownloadState.QUEUED, repository.get(future.download.id)!!.state)
    }

    @Test
    fun explicitlyDeferredSubmissionSurvivesSchedulerPassUntilResume() = runBlocking {
        val repository = FakeDownloadRepository()
        val starter = FakeTransferStarter()
        val coordinator = coordinator(repository, FakeMetadataRetriever(
            DownloadMetadataResult.Success(DownloadMetadata(
                url = "https://example.com/deferred.bin", contentLength = 64L,
                contentType = "application/octet-stream", suggestedFilename = "deferred.bin",
            )),
        ), starter)
        val result = coordinator.submit("https://example.com/deferred.bin", false,
            deferUntilResumed = true) as SubmissionResult.Success
        assertEquals(DownloadState.PAUSED, repository.get(result.download.id)?.state)
        assertEquals(0L, repository.get(result.download.id)?.downloadedBytes)
        assertTrue(starter.startedTransfers.isEmpty())
        val scheduler = DownloadQueueScheduler(repository, { 3 }, { download ->
            starter.startTransfer(download, DownloadPartFile.forDestination(File(download.destinationPath!!)))
        })
        scheduler.schedule()
        assertTrue(starter.startedTransfers.isEmpty())
        scheduler.resume(result.download.id)
        assertEquals(result.download.id, starter.startedTransfers.single().first.id)
    }

    @Test
    fun destinationOverrideIsCapturedPerSubmissionWithoutReplacingDefault() = runBlocking {
        val repository = FakeDownloadRepository()
        val starter = FakeTransferStarter()
        val retriever = FakeMetadataRetriever(DownloadMetadataResult.Success(DownloadMetadata(
            url = "https://example.com/target.bin", contentLength = 64L,
            contentType = "application/octet-stream", suggestedFilename = "target.bin",
        )))
        val coordinator = coordinator(repository, retriever, starter)
        val chosen = File(tempDir, "chosen").apply { mkdir() }
        val existing = File(chosen, "target.bin").apply { writeText("existing") }
        val custom = coordinator.submit("https://example.com/target.bin", false,
            deferUntilResumed = true, destinationAllocatorOverride =
                com.espitman.sdm.storage.AppPrivateDestinationAllocator({ chosen }, "Chosen")) as SubmissionResult.Success
        assertEquals(chosen.absolutePath, File(custom.download.destinationPath!!).parent)
        assertEquals("Chosen", custom.download.destinationDisplayLabel)
        assertEquals("existing", existing.readText())
        assertTrue(custom.download.fileName != "target.bin")
        val fallback = coordinator.submit("https://example.com/target.bin", false,
            deferUntilResumed = true, approvedCopyIds = setOf(custom.download.id)) as SubmissionResult.Success
        assertEquals(tempDir.absolutePath, File(fallback.download.destinationPath!!).parent)
        assertTrue(starter.startedTransfers.isEmpty())
    }

    @Test
    fun concurrentAppAndPanelRequestsWithDifferentOptionsInsertOnce() = runBlocking {
        val records = FakeDownloadRepository()
        val gate = CompletableDeferred<Unit>()
        val retriever = FakeMetadataRetriever().apply { delayDeferred = gate }
        val starter = FakeTransferStarter()
        val coordinator = coordinator(records, retriever, starter)
        val link = "https://example.com/redirect"
        val app = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            coordinator.submit(link, startNow = true)
        }
        val panel = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            coordinator.submit(link, startNow = false, deferUntilResumed = true, speedLimitBytesPerSecond = 1024)
        }
        kotlinx.coroutines.yield()
        assertEquals(2, retriever.calls.size)
        gate.complete(Unit)
        val results = awaitAll(app, panel)
        assertEquals(1, results.filterIsInstance<SubmissionResult.Success>().size)
        assertTrue(results.filterIsInstance<SubmissionResult.Failure>().single().message.contains("Already added"))
        val first = records.downloads.value.single()
        assertEquals(1, tempDir.walk().count { it.isFile })
        assertTrue(starter.startedTransfers.size <= 1)
        val copy = coordinator.submit(link, false, deferUntilResumed = true, approvedCopyIds = setOf(first.id))
        assertTrue(copy is SubmissionResult.Success)
        assertEquals(2, records.downloads.value.map { it.destinationPath }.distinct().size)
        val stale = coordinator.submit(link, false, approvedCopyIds = setOf(first.id))
        assertTrue(stale is SubmissionResult.Failure)
        assertEquals(2, records.downloads.value.size)
        assertEquals(2, tempDir.walk().count { it.isFile })
    }

    @Test
    fun distinctPrivateSessionsNeverShareAnInFlightRequest() = runBlocking {
        val url = "https://example.com/missing.mp4"
        val gate = CompletableDeferred<Unit>()
        val retriever = FakeMetadataRetriever(
            DownloadMetadataResult.Failure.HttpError(url = url, statusCode = 404, statusMessage = "Not Found")
        ).apply { delayDeferred = gate }
        val coordinator = coordinator(FakeDownloadRepository(), retriever, FakeTransferStarter())
        val first = com.espitman.sdm.network.ScopedRequestContext(url, isPrivate = true)
        val requests = listOf(first, first.copy()).map { session ->
            async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                coordinator.submit(url, startNow = true, requestContext = session)
            }
        }
        gate.complete(Unit)
        requests.forEach { it.await() }
        assertEquals(2, retriever.calls.size)
    }

    @Test
    fun concurrentDuplicateSubmissionsAreDedupedToOneRecordAndOneStart() = runBlocking {
        val repository = FakeDownloadRepository()
        val gate = CompletableDeferred<Unit>()
        val retriever = FakeMetadataRetriever(
            DownloadMetadataResult.Success(
                DownloadMetadata(
                    url = "https://example.com/file.bin",
                    contentLength = 8192L,
                    contentType = "application/octet-stream",
                    suggestedFilename = "file.bin",
                )
            )
        )
        .apply { delayDeferred = gate }

        val transferStarter = FakeTransferStarter()
        val coordinator = coordinator(
            repository = repository,
            retriever = retriever,
            transferStarter = transferStarter,
            clock = FakeClock(9000L),
        )

        val job1 = async(Dispatchers.Default) {
            coordinator.submit("https://example.com/file.bin", startNow = true)
        }
        val job2 = async(Dispatchers.Default) {
            coordinator.submit("https://example.com/file.bin", startNow = true)
        }

        // Release the metadata gate
        gate.complete(Unit)

        val results = awaitAll(job1, job2)
        assertTrue(results.all { it is SubmissionResult.Success })

        // Both jobs return the same persisted download
        val res1 = results[0] as SubmissionResult.Success
        val res2 = results[1] as SubmissionResult.Success
        assertEquals(res1.download.id, res2.download.id)

        // Metadata was fetched only once
        assertEquals(1, retriever.calls.size)

        // Exactly one database record inserted
        assertEquals(1, repository.insertedDownloads.size)

        // Exactly one transfer started
        assertEquals(1, transferStarter.startedTransfers.size)
    }

    @Test
    fun metadataFailureLeavesNoFileAndNoRecord() = runBlocking {
        val repository = FakeDownloadRepository()
        val retriever = FakeMetadataRetriever(
            DownloadMetadataResult.Failure.HttpError(
                url = "https://example.com/missing.mp4",
                statusCode = 404,
                statusMessage = "Not Found",
            )
        )
        val transferStarter = FakeTransferStarter()
        val coordinator = coordinator(
            repository = repository,
            retriever = retriever,
            transferStarter = transferStarter,
        )

        val result = coordinator.submit("https://example.com/missing.mp4", startNow = true)
        assertTrue("Expected Failure, got $result", result is SubmissionResult.Failure)

        val failure = result as SubmissionResult.Failure
        assertEquals("HTTP 404: Not Found", failure.message)

        // No records inserted
        assertEquals(0, repository.insertedDownloads.size)
        // No transfer started
        assertEquals(0, transferStarter.startedTransfers.size)
        // No files left in tempDir
        assertEquals(emptyList<String>(), tempDir.list()?.toList() ?: emptyList<String>())
    }

    @Test
    fun insertFailureDeletesReservedFileAndDoesNotLeakRecord() = runBlocking {
        val repository = FakeDownloadRepository().apply {
            insertFailure = IOException("Disk full or database failure")
        }
        val retriever = FakeMetadataRetriever(
            DownloadMetadataResult.Success(
                DownloadMetadata(
                    url = "https://example.com/data.dat",
                    contentLength = 100L,
                    contentType = "application/octet-stream",
                    suggestedFilename = "data.dat",
                )
            )
        )
        val transferStarter = FakeTransferStarter()
        val coordinator = coordinator(
            repository = repository,
            retriever = retriever,
            transferStarter = transferStarter,
        )

        val result = coordinator.submit("https://example.com/data.dat", startNow = true)
        assertTrue("Expected Failure, got $result", result is SubmissionResult.Failure)

        val failure = result as SubmissionResult.Failure
        assertEquals("Disk full or database failure", failure.message)

        // No records inserted into repository
        assertEquals(0, repository.insertedDownloads.size)
        // No transfer started
        assertEquals(0, transferStarter.startedTransfers.size)
        // Reserved temp file deleted on cleanup
        assertFalse(File(tempDir, "data.dat").exists())
        assertEquals(emptyList<String>(), tempDir.list()?.toList() ?: emptyList<String>())
    }

    @Test
    fun transferStartFailureKeepsDurableQueuedRecord() = runBlocking {
        val repository = FakeDownloadRepository()
        val retriever = FakeMetadataRetriever(
            DownloadMetadataResult.Success(
                DownloadMetadata(
                    url = "https://example.com/movie.mp4",
                    contentLength = 5000L,
                    contentType = "video/mp4",
                    suggestedFilename = "movie.mp4",
                )
            )
        )
        val transferStarter = FakeTransferStarter().apply {
            startFailure = IllegalStateException("Transfer engine failed to start")
        }
        val coordinator = coordinator(
            repository = repository,
            retriever = retriever,
            transferStarter = transferStarter,
        )

        val result = coordinator.submit("https://example.com/movie.mp4", startNow = true)
        assertTrue("Expected Success, got $result", result is SubmissionResult.Success)

        // Durable queued record remains when the start attempt fails
        assertEquals(1, repository.downloads.value.size)
        assertEquals(DownloadState.QUEUED, repository.downloads.value.single().state)
        assertEquals(0, transferStarter.startedTransfers.size)
        val leftover = tempDir.listFiles() ?: emptyArray()
        assertEquals(1, leftover.size)
        assertTrue(leftover[0].name.startsWith(".sdm-") && leftover[0].name.endsWith(".part"))
    }

    @Test
    fun maxByteFilenameCanBeReservedSuccessfully() = runBlocking {
        val longName = "a".repeat(251) + ".zip" // exactly 255 bytes UTF-8
        assertEquals(255, longName.toByteArray(Charsets.UTF_8).size)

        val repository = FakeDownloadRepository()
        val retriever = FakeMetadataRetriever(
            DownloadMetadataResult.Success(
                DownloadMetadata(
                    url = "https://example.com/$longName",
                    contentLength = 1024L,
                    contentType = "application/zip",
                    suggestedFilename = longName,
                )
            )
        )
        val transferStarter = FakeTransferStarter()
        val coordinator = coordinator(
            repository = repository,
            retriever = retriever,
            transferStarter = transferStarter,
        )

        val result = coordinator.submit("https://example.com/$longName", startNow = true)
        assertTrue("Expected Success, got $result", result is SubmissionResult.Success)

        val success = result as SubmissionResult.Success
        assertEquals(longName, success.download.fileName)
        assertEquals(1, transferStarter.startedTransfers.size)
        val reservedTemp = transferStarter.startedTransfers[0].second
        assertTrue(reservedTemp.name.length <= 255)
        assertTrue(reservedTemp.exists())
    }

    @Test
    fun reservationFailsWhenTargetIsNotADirectory() = runBlocking {
        val fileNotDir = File(tempDir, "aFileInsteadOfDir.txt")
        fileNotDir.createNewFile()

        val repository = FakeDownloadRepository()
        val retriever = FakeMetadataRetriever(
            DownloadMetadataResult.Success(
                DownloadMetadata(
                    url = "https://example.com/file.zip",
                    contentLength = 100L,
                    contentType = "application/zip",
                    suggestedFilename = "file.zip",
                )
            )
        )
        val transferStarter = FakeTransferStarter()
        val coordinator = coordinator(
            repository = repository,
            retriever = retriever,
            transferStarter = transferStarter,
            directoryProvider = { fileNotDir },
        )

        val result = coordinator.submit("https://example.com/file.zip", startNow = true)
        assertTrue("Expected Failure, got $result", result is SubmissionResult.Failure)

        val failure = result as SubmissionResult.Failure
        assertTrue(
            "Expected directory error message, got: ${failure.message}",
            failure.message.contains("not a directory", ignoreCase = true)
        )
        assertFalse(failure.message.contains(fileNotDir.absolutePath))

        assertEquals(0, repository.insertedDownloads.size)
        assertEquals(0, transferStarter.startedTransfers.size)
    }

    @Test
    fun reservationPromptlyFailsOnIoErrorWithoutInfiniteLoop() = runBlocking {
        // Read-only directory causes IOException on createNewFile or reservation failure
        val readOnlyDir = File(tempDir, "readonly").apply { mkdirs() }
        readOnlyDir.setReadOnly()

        val repository = FakeDownloadRepository()
        val retriever = FakeMetadataRetriever(
            DownloadMetadataResult.Success(
                DownloadMetadata(
                    url = "https://example.com/file.zip",
                    contentLength = 100L,
                    contentType = "application/zip",
                    suggestedFilename = "file.zip",
                )
            )
        )
        val transferStarter = FakeTransferStarter()
        val coordinator = coordinator(
            repository = repository,
            retriever = retriever,
            transferStarter = transferStarter,
            directoryProvider = { readOnlyDir },
        )

        val result = coordinator.submit("https://example.com/file.zip", startNow = true)
        assertTrue("Expected Failure, got $result", result is SubmissionResult.Failure)

        val failure = result as SubmissionResult.Failure
        assertTrue(
            "Expected failure due to I/O error or reservation, got: ${failure.message}",
            failure.cause is IOException || failure.message.contains("Failed to reserve", ignoreCase = true)
        )

        assertEquals(0, repository.insertedDownloads.size)
        assertEquals(0, transferStarter.startedTransfers.size)

        // Restore write permissions for teardown
        readOnlyDir.setWritable(true)
        Unit
    }

    @Test
    fun submissionsStayQueuedWhenConcurrentLimitIsReached() = runBlocking {
        val repository = FakeDownloadRepository()
        repository.insert(
            Download(
                id = "active",
                url = "https://example.com/active.bin",
                fileName = "active.bin",
                destinationPath = File(tempDir, "active.bin").absolutePath,
                state = DownloadState.DOWNLOADING,
                createdAtEpochMillis = 1L,
            ),
        )
        val retriever = FakeMetadataRetriever(
            DownloadMetadataResult.Success(
                DownloadMetadata(
                    url = "https://example.com/next.bin",
                    contentLength = 10L,
                    contentType = "application/octet-stream",
                    suggestedFilename = "next.bin",
                )
            )
        )
        val transferStarter = FakeTransferStarter()
        val coordinator = coordinator(
            repository = repository,
            retriever = retriever,
            transferStarter = transferStarter,
            maxConcurrent = 1,
        )

        val queued = coordinator.submit("https://example.com/next.bin", startNow = false)
        val immediate = coordinator.submit("https://example.com/other.bin", startNow = true)
        assertTrue(queued is SubmissionResult.Success)
        assertTrue(immediate is SubmissionResult.Success)
        assertEquals(0, transferStarter.startedTransfers.size)
        assertEquals(2, repository.downloads.value.count { it.state == DownloadState.QUEUED })
    }

    @Test
    fun submissionPersistsSortOrderFromCreationClock() = runBlocking {
        val repository = FakeDownloadRepository()
        val retriever = FakeMetadataRetriever(
            DownloadMetadataResult.Success(
                DownloadMetadata(
                    url = "https://example.com/sort.bin",
                    contentLength = 64L,
                    contentType = "application/octet-stream",
                    suggestedFilename = "sort.bin",
                )
            )
        )
        val coordinator = coordinator(
            repository = repository,
            retriever = retriever,
            transferStarter = FakeTransferStarter(),
            clock = FakeClock(12_345L),
        )

        val result = coordinator.submit("https://example.com/sort.bin", startNow = false)
        assertTrue("Expected Success, got $result", result is SubmissionResult.Success)
        assertEquals(12_345L, repository.insertedDownloads.single().sortOrder)
    }

    @Test
    fun submissionPersistsAcceptsRangesTrueFromMetadata() = runBlocking {
        val persisted = submitWithAcceptsRanges(acceptsRanges = true)
        assertEquals(true, persisted.acceptsRanges)
    }

    @Test
    fun submissionPersistsAcceptsRangesFalseFromMetadata() = runBlocking {
        val persisted = submitWithAcceptsRanges(acceptsRanges = false)
        assertEquals(false, persisted.acceptsRanges)
        assertNull(
            Download(
                id = "legacy-unknown",
                url = "https://example.com/legacy.bin",
                fileName = "legacy.bin",
                createdAtEpochMillis = 1L,
            ).acceptsRanges,
        )
    }

    private suspend fun submitWithAcceptsRanges(acceptsRanges: Boolean): Download {
        val repository = FakeDownloadRepository()
        val retriever = FakeMetadataRetriever(
            DownloadMetadataResult.Success(
                DownloadMetadata(
                    url = "https://example.com/ranges.bin",
                    contentLength = 128L,
                    contentType = "application/octet-stream",
                    suggestedFilename = "ranges.bin",
                    acceptsRanges = acceptsRanges,
                )
            )
        )
        val coordinator = coordinator(
            repository = repository,
            retriever = retriever,
            transferStarter = FakeTransferStarter(),
        )
        val result = coordinator.submit("https://example.com/ranges.bin", startNow = true)
        assertTrue("Expected Success, got $result", result is SubmissionResult.Success)
        val persisted = (result as SubmissionResult.Success).download
        assertEquals(persisted.acceptsRanges, repository.insertedDownloads.single().acceptsRanges)
        return persisted
    }

    @Test
    fun submissionPersistsNormalizedReferenceSha256FromMetadata() = runBlocking {
        val persisted = submitWithReferenceSha256(EMPTY_SHA256_HEX)
        assertEquals(EMPTY_SHA256_HEX, persisted.referenceSha256)
    }

    @Test
    fun submissionLeavesReferenceSha256NullWhenMetadataOmitsIt() = runBlocking {
        val persisted = submitWithReferenceSha256(null)
        assertNull(persisted.referenceSha256)
        assertNull(
            Download(
                id = "legacy-unknown",
                url = "https://example.com/legacy.bin",
                fileName = "legacy.bin",
                createdAtEpochMillis = 1L,
            ).referenceSha256,
        )
        assertThrows(IllegalArgumentException::class.java) {
            Download(
                id = "bad-checksum",
                url = "https://example.com/bad.bin",
                fileName = "bad.bin",
                createdAtEpochMillis = 1L,
                referenceSha256 = EMPTY_SHA256_HEX.uppercase(),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            Download(
                id = "short-checksum",
                url = "https://example.com/short.bin",
                fileName = "short.bin",
                createdAtEpochMillis = 1L,
                referenceSha256 = "abc",
            )
        }
        return@runBlocking
    }

    private suspend fun submitWithReferenceSha256(referenceSha256: String?): Download {
        val repository = FakeDownloadRepository()
        val retriever = FakeMetadataRetriever(
            DownloadMetadataResult.Success(
                DownloadMetadata(
                    url = "https://example.com/checksum.bin",
                    contentLength = 128L,
                    contentType = "application/octet-stream",
                    suggestedFilename = "checksum.bin",
                    referenceSha256 = referenceSha256,
                )
            )
        )
        val coordinator = coordinator(
            repository = repository,
            retriever = retriever,
            transferStarter = FakeTransferStarter(),
        )
        val result = coordinator.submit("https://example.com/checksum.bin", startNow = true)
        assertTrue("Expected Success, got $result", result is SubmissionResult.Success)
        val persisted = (result as SubmissionResult.Success).download
        assertEquals(persisted.referenceSha256, repository.insertedDownloads.single().referenceSha256)
        return persisted
    }

    @Test
    fun userTreeAllocatorPersistsTreeUriAndStagingPath() = runBlocking {
        val repository = FakeDownloadRepository()
        val retriever = FakeMetadataRetriever(
            DownloadMetadataResult.Success(
                DownloadMetadata(
                    url = "https://example.com/tree.bin",
                    contentLength = 8L,
                    contentType = "application/octet-stream",
                    suggestedFilename = "tree.bin",
                ),
            ),
        )
        val staging = File(tempDir, "staging").apply { mkdirs() }
        val part = File(staging, "reserved.part").apply { createNewFile() }
        val treeUri = "content://com.android.externalstorage.documents/tree/primary%3ADownload"
        val coordinator = coordinator(
            repository = repository,
            retriever = retriever,
            transferStarter = FakeTransferStarter(),
            destinationAllocator = com.espitman.sdm.storage.DestinationAllocator {
                com.espitman.sdm.storage.AllocatedDownloadDestination(
                    fileName = "tree.bin",
                    destinationPath = File(staging, "tree.bin").absolutePath,
                    destinationTreeUri = treeUri,
                    destinationDisplayLabel = "Download",
                    partFile = part,
                )
            },
        )
        val result = coordinator.submit("https://example.com/tree.bin", startNow = true)
        val persisted = (result as SubmissionResult.Success).download
        assertEquals("tree.bin", persisted.fileName)
        assertEquals(File(staging, "tree.bin").absolutePath, persisted.destinationPath)
        assertEquals(treeUri, persisted.destinationTreeUri)
        assertEquals("Download", persisted.destinationDisplayLabel)
        assertEquals(treeUri, repository.insertedDownloads.single().destinationTreeUri)
    }

    companion object {
        private const val EMPTY_SHA256_HEX =
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
    }
}
