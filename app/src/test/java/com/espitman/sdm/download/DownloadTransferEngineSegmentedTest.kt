package com.espitman.sdm.download

import com.espitman.sdm.domain.Download
import com.espitman.sdm.domain.DownloadState
import com.espitman.sdm.storage.StorageCapacity
import com.espitman.sdm.storage.StorageCapacityProbe
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DownloadTransferEngineSegmentedTest {
    @Test
    fun offlineRequestFailureStaysActiveInsteadOfBecomingError() = runBlocking {
        val (repo, _, part) = fixture("offline-segment")
        server.shutdown()
        try {
            engine(networkUnavailable = { true }).executeTransfer(
                "offline-segment", server.url("/file").toString(), part, repo,
            )
            org.junit.Assert.fail("Expected an offline retry signal")
        } catch (_: OfflineTransferRetryException) {
            assertEquals(DownloadState.DOWNLOADING, repo.get("offline-segment")?.state)
        }
    }

    @Test
    fun manualPauseCancelsSegmentRequestsStalledWithoutAResponse() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
        }
        val (repo, destination, part) = fixture("segment-stall")
        val pauseRequested = AtomicBoolean(false)
        val transfer = async(Dispatchers.IO) {
            engine().executeTransfer("segment-stall", server.url("/file").toString(), part, repo,
                pauseRequested = pauseRequested::get)
        }
        assertTrue(server.takeRequest(5, TimeUnit.SECONDS) != null)
        pauseRequested.set(true)
        withTimeout(2_000L) {
            transfer.cancel()
            transfer.join()
        }
        assertEquals(DownloadState.PAUSED, repo.get("segment-stall")?.state)
        assertFalse(destination.exists())
    }

    private lateinit var server: MockWebServer
    private lateinit var directory: File
    private var payload = ByteArray((1024 * 1024) + 17) { (it % 251).toByte() }
    private val requests = CopyOnWriteArrayList<String?>()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        directory = createTempDir(prefix = "sdm-segmented-")
    }

    @After
    fun tearDown() {
        server.shutdown()
        directory.deleteRecursively()
    }

    @Test
    fun validRangesMergeByteForByteAndComplete() = runBlocking {
        server.dispatcher = rangeDispatcher(ignoreRanges = false)
        val (repo, destination, part) = fixture("success")

        engine().executeTransfer("success", server.url("/file").toString(), part, repo)

        assertEquals(DownloadState.COMPLETED, repo.get("success")!!.state)
        assertArrayEquals(payload, destination.readBytes())
        assertEquals(
            setOf("bytes=0-524296", "bytes=524297-1048592"),
            requests.filterNotNull().toSet(),
        )
        assertFalse(part.exists())
        assertTrue(directory.listFiles().orEmpty().none { ".segment-" in it.name })
    }

    @Test
    fun existingSingleStreamPrefixIsReusedAcrossParallelRanges() = runBlocking {
        server.dispatcher = rangeDispatcher(ignoreRanges = false)
        val (repo, destination, part) = fixture("converted")
        val prefix = 600_000
        part.writeBytes(payload.copyOfRange(0, prefix))
        engine().executeTransfer("converted", server.url("/file").toString(), part, repo)
        assertEquals(DownloadState.COMPLETED, repo.get("converted")!!.state)
        assertArrayEquals(payload, destination.readBytes())
        assertEquals(setOf("bytes=524296-524296", "bytes=600000-1048592"), requests.toSet())
        assertFalse(FolderSegmentCheckpoint.marker(part).exists())
    }

    @Test
    fun resumedDownloadOpensThirtyTwoStreamsAndRetainsItsPrefix() = runBlocking {
        payload = ByteArray(8 * 1024 * 1024 + 17) { (it % 251).toByte() }
        server.dispatcher = rangeDispatcher(ignoreRanges = false)
        val (repo, destination, part) = fixture("resume-32")
        part.writeBytes(payload.copyOfRange(0, 100))
        val readers = java.util.concurrent.CountDownLatch(32)
        val peak = java.util.concurrent.atomic.AtomicInteger()
        DownloadTransferEngine(
            ioDispatcher = Dispatchers.IO,
            segmentCount = { 32 },
            onChunkRead = {
                peak.accumulateAndGet(HttpConnectionTelemetry.active.value["resume-32"] ?: 0, ::maxOf)
                readers.countDown()
                assertTrue("All configured streams must start", readers.await(5, TimeUnit.SECONDS))
            },
        ).executeTransfer("resume-32", server.url("/file").toString(), part, repo)
        assertEquals(32, peak.get())
        assertEquals(DownloadState.COMPLETED, repo.get("resume-32")!!.state)
        assertArrayEquals(payload, destination.readBytes())
        assertEquals(32, requests.size)
        org.junit.Assert.assertNull(HttpConnectionTelemetry.active.value["resume-32"])
    }

    @Test
    fun convertedPrefixIsRetainedWhenServerRefusesRanges() = runBlocking {
        server.dispatcher = rangeDispatcher(ignoreRanges = true)
        val (repo, destination, part) = fixture("converted-fallback")
        part.writeBytes(payload.copyOfRange(0, 600_000))
        engine().executeTransfer("converted-fallback", server.url("/file").toString(), part, repo)
        val failed = repo.get("converted-fallback")!!
        val ranges = FolderSegmentCheckpoint.load(part, failed)!!
        assertEquals(DownloadState.FAILED, failed.state)
        assertEquals(600_000L, failed.downloadedBytes)
        assertEquals(600_000L, FolderSegmentCheckpoint.bytes(part, ranges))
        assertFalse(destination.exists())
        assertFalse(requests.any { it == null })
    }

    @Test
    fun transientFailureKeepsBytesWrittenDuringTheActiveTransfer() = runBlocking {
        val (repo, destination, part) = fixture("transient-ranges")
        val download = repo.get("transient-ranges")!!
        val ranges = SegmentedTransferPolicy.plan(download, 0)!!
        val written = CountDownLatch(1)
        val validResponses = rangeDispatcher(ignoreRanges = false)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.getHeader("Range") == ranges.first().headerValue()) {
                    check(written.await(5, TimeUnit.SECONDS))
                    return MockResponse().setResponseCode(503)
                }
                return validResponses.dispatch(request)
            }
        }
        val transfer = DownloadTransferEngine(
            onChunkRead = { written.countDown() },
            preserveSegmentsOnPause = { true },
        )

        transfer.executeTransfer(download.id, download.url, part, repo)

        val failed = repo.get(download.id)!!
        val saved = FolderSegmentCheckpoint.file(part, ranges[1]).length()
        assertTrue(saved > 0)
        assertEquals(saved, failed.downloadedBytes)
        assertEquals(DownloadState.FAILED, failed.state)
        assertEquals(ranges, FolderSegmentCheckpoint.load(part, failed))

        repo.transition(download.id, DownloadState.QUEUED, failed.updatedAtEpochMillis)
        requests.clear()
        server.dispatcher = validResponses
        transfer.executeTransfer(download.id, download.url, part, repo)

        val resumedAt = minOf(ranges[1].start + saved, ranges[1].endInclusive)
        assertTrue(requests.contains("bytes=$resumedAt-${ranges[1].endInclusive}"))
        assertArrayEquals(payload, destination.readBytes())
    }

    @Test
    fun legacyNonContiguousSegmentsSurviveRangeRejectionAndResumeAtTheirOffsets() = runBlocking {
        val (repo, destination, part) = fixture("legacy-ranges")
        val download = repo.get("legacy-ranges")!!.copy(downloadedBytes = 31L)
        repo.insert(download)
        val ranges = SegmentedTransferPolicy.plan(download, 0)!!
        FolderSegmentCheckpoint.file(part, ranges[0]).createNewFile()
        val secondStart = ranges[1].start.toInt()
        FolderSegmentCheckpoint.file(part, ranges[1]).writeBytes(payload.copyOfRange(secondStart, secondStart + 31))
        server.dispatcher = rangeDispatcher(ignoreRanges = true)

        engine().executeTransfer(download.id, download.url, part, repo)

        val failed = repo.get(download.id)!!
        assertEquals(DownloadState.FAILED, failed.state)
        assertEquals(31L, failed.downloadedBytes)
        assertEquals(ranges, FolderSegmentCheckpoint.load(part, failed))
        assertFalse(requests.any { it == null })

        repo.transition(download.id, DownloadState.QUEUED, failed.updatedAtEpochMillis)
        requests.clear()
        server.dispatcher = rangeDispatcher(ignoreRanges = false)
        engine().executeTransfer(download.id, download.url, part, repo)

        assertEquals(setOf("bytes=0-524296", "bytes=524328-1048592"), requests.toSet())
        assertArrayEquals(payload, destination.readBytes())
    }

    @Test
    fun singleStreamResumeRejectionKeepsTheOriginalPart() = runBlocking {
        val (repo, destination, part) = fixture("single-resume")
        val prefix = payload.copyOfRange(0, 8192)
        val download = repo.get("single-resume")!!.copy(
            acceptsRanges = false,
            downloadedBytes = prefix.size.toLong(),
        )
        repo.insert(download)
        part.writeBytes(prefix)
        server.dispatcher = rangeDispatcher(ignoreRanges = true)

        engine().executeTransfer(download.id, download.url, part, repo, allowFreshRestartOnResume = false)

        assertEquals(DownloadState.FAILED, repo.get(download.id)!!.state)
        assertEquals(prefix.size.toLong(), repo.get(download.id)!!.downloadedBytes)
        assertArrayEquals(prefix, part.readBytes())
        assertEquals(listOf("bytes=8192-"), requests.toList())
        assertFalse(destination.exists())
    }

    @Test
    fun ignoredRangesFallBackToOneFreshGetWithoutCorruptingOutput() = runBlocking {
        server.dispatcher = rangeDispatcher(ignoreRanges = true)
        val (repo, destination, part) = fixture("fallback")

        engine().executeTransfer("fallback", server.url("/file").toString(), part, repo)

        assertEquals(DownloadState.COMPLETED, repo.get("fallback")!!.state)
        assertArrayEquals(payload, destination.readBytes())
        assertTrue(requests.any { it == null })
        assertTrue(requests.any { it != null })
        assertTrue(directory.listFiles().orEmpty().none { ".segment-" in it.name })
    }

    @Test
    fun interruptedContiguousSegmentsRecoverIntoNormalValidatedResume() = runBlocking {
        val (repo, destination, part) = fixture("recover")
        val firstEnd = 262_143
        val secondStart = firstEnd + 1
        File(part.path + ".segment-0-$firstEnd").writeBytes(payload.copyOfRange(0, firstEnd + 1))
        File(part.path + ".segment-$secondStart-524287").writeBytes(
            payload.copyOfRange(secondStart, secondStart + 113),
        )
        val expectedOffset = secondStart + 113
        server.dispatcher = rangeDispatcher(ignoreRanges = false)

        engine().executeTransfer("recover", server.url("/file").toString(), part, repo)

        assertEquals(DownloadState.COMPLETED, repo.get("recover")!!.state)
        assertTrue(requests.contains("bytes=$expectedOffset-524296"))
        assertArrayEquals(payload, destination.readBytes())
        assertTrue(directory.listFiles().orEmpty().none { ".segment-" in it.name })
    }

    @Test
    fun folderCheckpointResumesEverySegmentWithoutDiscardingNonContiguousBytes() = runBlocking {
        server.dispatcher=rangeDispatcher(ignoreRanges=false)
        val (repo,destination,part)=fixture("folder-checkpoint")
        val download=repo.get("folder-checkpoint")!!
        val ranges=SegmentedTransferPolicy.plan(download,0)!!
        val lengths=listOf(17,31)
        ranges.forEachIndexed { i,r -> FolderSegmentCheckpoint.file(part,r).writeBytes(payload.copyOfRange(r.start.toInt(),r.start.toInt()+lengths[i])) }
        FolderSegmentCheckpoint.save(part,ranges,download)
        engine().executeTransfer(download.id,download.url,part,repo)
        assertArrayEquals(payload,destination.readBytes())
        assertEquals(setOf("bytes=17-524296","bytes=524328-1048592"),requests.filterNotNull().toSet())
        assertFalse(FolderSegmentCheckpoint.marker(part).exists())
    }

    @Test
    fun sameStrongIdentityRetainsRangesWhenReplacementLastModifiedChanges() = runBlocking {
        server.dispatcher=rangeDispatcher(ignoreRanges=false)
        val (repo,destination,part)=fixture("replacement-checkpoint")
        val original=repo.get("replacement-checkpoint")!!
        val ranges=SegmentedTransferPolicy.plan(original,0)!!
        ranges.forEachIndexed { i,r -> FolderSegmentCheckpoint.file(part,r).writeBytes(payload.copyOfRange(r.start.toInt(),r.start.toInt()+if(i==0)17 else 31)) }
        FolderSegmentCheckpoint.save(part,ranges,original)
        val replacement=original.copy(lastModified="Wed, 07 Oct 2026 00:00:00 GMT")
        assertEquals(ranges,FolderSegmentCheckpoint.load(part,replacement))
        assertEquals(null,FolderSegmentCheckpoint.load(part,replacement.copy(etag="\"changed\"")))
        assertEquals(48L,FolderSegmentCheckpoint.bytes(part,ranges))
        repo.insert(replacement)
        engine().executeTransfer(replacement.id,replacement.url,part,repo)
        assertArrayEquals(payload,destination.readBytes())
        assertEquals(setOf("bytes=17-524296","bytes=524328-1048592"),requests.filterNotNull().toSet())
    }

    @Test
    fun fullySavedFolderCheckpointRevalidatesCompletedSegmentsBeforeMerging() = runBlocking {
        server.dispatcher=rangeDispatcher(ignoreRanges=false)
        val (repo,destination,part)=fixture("folder-complete-segments")
        val download=repo.get("folder-complete-segments")!!
        val ranges=SegmentedTransferPolicy.plan(download,0)!!
        ranges.forEach { r->FolderSegmentCheckpoint.file(part,r).writeBytes(payload.copyOfRange(r.start.toInt(),r.endInclusive.toInt()+1)) }
        FolderSegmentCheckpoint.save(part,ranges,download)
        engine().executeTransfer(download.id,download.url,part,repo)
        assertArrayEquals(payload,destination.readBytes())
        assertEquals(setOf("bytes=524296-524296","bytes=1048592-1048592"),requests.filterNotNull().toSet())
    }

    @Test
    fun segmentedPeakStorageBudgetRejectsBeforeOpeningConnections() = runBlocking {
        val (repo, destination, part) = fixture("space")
        server.dispatcher = rangeDispatcher(ignoreRanges = false)
        val ranges = SegmentedTransferPolicy.plan(repo.get("space")!!, 0)!!
        val required = SegmentedTransferPolicy.requiredLocalBytes(payload.size.toLong(), ranges)
        val probe = object : StorageCapacityProbe {
            override fun queryLocalPath(path: File) = StorageCapacity.from(required, required - 1)
            override fun queryTree(treeUri: String) = StorageCapacity.Unknown
        }

        DownloadTransferEngine(
            okHttpClient = OkHttpClient(),
            ioDispatcher = Dispatchers.IO,
            storageCapacity = probe,
        ).executeTransfer("space", server.url("/file").toString(), part, repo)

        assertEquals(DownloadState.FAILED, repo.get("space")!!.state)
        assertFalse(destination.exists())
        assertEquals(0, server.requestCount)
    }

    @Test fun adaptiveBatchesPreserveAllRangesAndBytes() = runBlocking {
        payload = ByteArray(4 * 1024 * 1024 + 17) { (it % 251).toByte() }
        server.dispatcher = rangeDispatcher(false)
        val (repo, destination, part) = fixture("adaptive")
        val engine = DownloadTransferEngine(ioDispatcher = Dispatchers.IO,
            segmentCount = { 8 }, adaptiveConnections = { true })
        engine.executeTransfer("adaptive", server.url("/file").toString(), part, repo)
        assertEquals(DownloadState.COMPLETED, repo.get("adaptive")!!.state)
        assertArrayEquals(payload, destination.readBytes())
        assertEquals(8, requests.distinct().size)
    }

    @Test fun rateLimitReducesNextTransferToOneStreamOnSameHost() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(429)
        }
        val peak = java.util.concurrent.atomic.AtomicInteger()
        val engine = DownloadTransferEngine(ioDispatcher = Dispatchers.IO, adaptiveConnections = { true },
            segmentCount = { 4 }, onChunkRead = {
                peak.accumulateAndGet(HttpConnectionTelemetry.active.value["next"] ?: 0, ::maxOf)
            })
        val (first, _, part) = fixture("limited")
        val url = server.url("/file").toString()
        engine.executeTransfer("limited", url, part, first)
        assertEquals(DownloadState.FAILED, first.get("limited")!!.state)
        assertTrue(first.get("limited")!!.error.orEmpty(), first.get("limited")!!.error.orEmpty().contains("429"))
        server.dispatcher = rangeDispatcher(false)
        val (second, output, nextPart) = fixture("next")
        engine.executeTransfer("next", url, nextPart, second)
        assertEquals(1, peak.get())
        assertArrayEquals(payload, output.readBytes())
    }

    private fun rangeDispatcher(ignoreRanges: Boolean) = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val range = request.getHeader("Range")
            requests += range
            if (range == null || ignoreRanges) {
                return MockResponse().setResponseCode(200).setBody(Buffer().write(payload))
            }
            val match = Regex("bytes=(\\d+)-(\\d+)").matchEntire(range)!!
            val start = match.groupValues[1].toInt()
            val end = match.groupValues[2].toInt()
            return MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes $start-$end/${payload.size}")
                .setHeader("ETag", "\"v1\"")
                .setBody(Buffer().write(payload.copyOfRange(start, end + 1)))
        }
    }

    private fun fixture(id: String): Triple<DownloadTransferEngineTest.FakeDownloadRepository, File, File> {
        val destination = File(directory, "$id.bin")
        val part = DownloadPartFile.forDestination(destination)
        val repo = DownloadTransferEngineTest.FakeDownloadRepository(
            listOf(
                Download(
                    id = id,
                    url = server.url("/file").toString(),
                    fileName = destination.name,
                    destinationPath = destination.absolutePath,
                    totalBytes = payload.size.toLong(),
                    etag = "\"v1\"",
                    acceptsRanges = true,
                    state = DownloadState.QUEUED,
                    createdAtEpochMillis = 1,
                ),
            ),
        )
        return Triple(repo, destination, part)
    }

    private fun engine(networkUnavailable: () -> Boolean = { false }) = DownloadTransferEngine(
        okHttpClient = OkHttpClient(),
        ioDispatcher = Dispatchers.IO,
        progressUpdateIntervalBytes = 64 * 1024L,
        networkUnavailable = networkUnavailable,
    )
}
