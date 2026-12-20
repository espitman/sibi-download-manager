package com.espitman.sdm.download

import com.espitman.sdm.data.DownloadRepository
import com.espitman.sdm.data.PublicationStore
import com.espitman.sdm.domain.*
import com.espitman.sdm.storage.*
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.*
import org.junit.Assert.*
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import kotlin.io.path.createTempDirectory

class DurablePublicationTest {
    private val dir = createTempDirectory().toFile()
    private val target = File(dir, "test.bin")
    private val part = DownloadPartFile.forDestination(target)
    private val tree = "content://com.android.externalstorage.documents/tree/1234-ABCD%3A"
    private val record = Download(id = "save", url = "https://example.invalid/a", fileName = target.name,
        destinationPath = target.path, destinationTreeUri = tree, destinationDisplayLabel = "USB",
        createdAtEpochMillis = 1, totalBytes = 4, downloadedBytes = 4, state = DownloadState.DOWNLOADING)
    private val fake = FakeUserTreeAccess().apply { inspections[tree] = UserTreeInspection(UserTreeState.Writable, "USB") }
    private var bytes = byteArrayOf()
    private var staging = false
    private var corruptWrite = false
    private var closeFailure = false
    private var seekable = false
    private val trees = object : UserTreeAccess by fake {
        override fun supportsStaging(tree: String) = staging
        override fun publishStaged(uri: String, name: String) = CreatedTreeDocument("content://published/$name", name)
        override fun resumeCopy(uri: String, source: File, report: (Int) -> Unit): Boolean {
            if (!seekable) return false
            source.inputStream().use {
                if (!prefixMatches(it, bytes.inputStream(), bytes.size.toLong())) return false
                bytes += it.readBytes()
            }
            return true
        }
        override fun writeWithProgress(documentUri: String, source: File, report: (Int) -> Unit) {
            fake.writeError?.let {
                fake.inspections[tree] = UserTreeInspection(UserTreeState.ProviderUnavailable)
                throw it
            }
            bytes = if (corruptWrite) "oops".toByteArray() else source.readBytes()
            report(100)
            if (closeFailure) throw IOException("Close failed")
        }
        override fun verifyDocument(documentUri: String, source: File, interrupted: Boolean) =
            bytes.contentEquals(source.readBytes())
    }
    private val publisher = SafDownloadDestinationPublisher(trees,
        SaveLocationCoordinator(SaveLocationStore(InMemoryPreferences()), FakeTreeUriGrantStore(), trees), { dir })

    private class Store(initial: Download, private val stop: PublicationPhase? = null,
        val base: DownloadTransferEngineTest.FakeDownloadRepository = DownloadTransferEngineTest.FakeDownloadRepository(listOf(initial)),
    ) : DownloadRepository by base, PublicationStore {
        val phases = mutableListOf<PublicationPhase>()
        override suspend fun savePublication(id: String, step: Publication): Download {
            val persisted = Publication.decode(step.encode())
            val next = get(id)!!.copy(publication = persisted)
            base.insert(next)
            phases += persisted.phase
            if (persisted.phase == stop) throw IOException("Simulated interruption")
            return next
        }
        override suspend fun completePublication(id: String, step: Publication, now: Long): Download {
            val current = get(id)!!
            assertEquals(step, current.publication)
            return current.finishPublication(now).also { base.insert(it) }
        }
    }

    @After fun cleanup() { dir.deleteRecursively() }

    private suspend fun resume(initial: Download): Download {
        val queued = initial.copy(state = DownloadState.QUEUED, error = null, failedAtEpochMillis = null)
        val store = Store(queued)
        val engine = DownloadTransferEngine(destinationPublisher = publisher,
            requestContext = { throw AssertionError("Should never load network credentials") })
        engine.executeTransfer(initial.id, initial.url, part, store)
        return store.get(initial.id)!!
    }

    @Test fun disconnectedUsbKeepsReceivedBytesAndSharedStatusUntilManualResume() = runBlocking {
        part.writeText("data")
        fake.inspections[tree] = UserTreeInspection(UserTreeState.Missing)
        val waiting = resume(record.copy(publication = Publication(PublicationPhase.RECEIVED, 4, false, null)))
        assertEquals(DownloadState.PAUSED, waiting.state)
        assertEquals(PublicationPhase.WAITING_USB, waiting.publication?.phase)
        assertEquals(tree, waiting.destinationTreeUri)
        assertEquals("data", part.readText())
        assertFalse(target.exists())
        assertTrue(fake.created.isEmpty())
        val view = com.espitman.sdm.ui.downloadPresentation(waiting, 100, 0, AutomaticRetrySettings(), null, false)
        assertEquals("Waiting for USB", view.card.trailing)
        assertEquals(view.card.trailing, view.status)
        assertEquals("resume", view.command)
        fake.inspections[tree] = UserTreeInspection(UserTreeState.Writable)
        assertEquals(DownloadState.COMPLETED, resume(waiting).state)
    }

    @Test fun disconnectDuringWritePreservesBothSourceAndDocumentIdentity() = runBlocking {
        part.writeText("data")
        fake.writeError = IOException("Disconnected")
        val waiting = resume(record.copy(publication = Publication(PublicationPhase.RECEIVED, 4, false, null)))
        assertEquals(DownloadState.PAUSED, waiting.state)
        assertEquals(PublicationPhase.WAITING_USB, waiting.publication?.phase)
        assertEquals(fake.created.single().documentUri, waiting.publication?.document)
        assertEquals("data", part.readText())
        assertFalse(target.exists())
    }

    @Test fun receivedAndWaitingRecoverWithoutNetworkOrSession() = runBlocking {
        for (phase in listOf(PublicationPhase.RECEIVED, PublicationPhase.WAITING, PublicationPhase.VERIFYING)) {
            part.writeText("data")
            val store = Store(record, phase)
            try {
                publishReceivedFile(record, store, part, publisher, Clock.SystemClock)
                fail("Expected interruption")
            } catch (_: IOException) {}
            assertEquals("data", part.readText())
            val restored = store.get(record.id)!!
            assertEquals(phase, restored.publication?.phase)
            val completed = resume(restored)
            assertEquals(DownloadState.COMPLETED, completed.state)
            assertNull(completed.publication)
            assertTrue(completed.destinationPath!!.startsWith("content:"))
            assertFalse(part.exists())
        }
        assertEquals(3, fake.created.size)
    }

    @Test fun interruptedCopyRestartsLocallyWithoutChangingOldDocument() = runBlocking {
        part.writeText("data")
        val pending = record.copy(publication = Publication(PublicationPhase.COPYING, 4, false, null,
            "content://old/test.bin", "test.bin"))
        bytes = "junk".toByteArray()
        val completed = resume(pending)
        assertEquals(DownloadState.COMPLETED, completed.state)
        assertNotEquals(pending.publication!!.document, completed.destinationPath)
        assertArrayEquals("data".toByteArray(), bytes)
        assertTrue(fake.deleted.isEmpty())
    }

    @Test fun matchingPartialDocumentAppendsOnlyMissingBytes() = runBlocking {
        part.writeText("data")
        bytes = "da".toByteArray()
        seekable = true
        val pending = record.copy(publication = Publication(PublicationPhase.COPYING, 4, false, null,
            "content://old/test.bin", "test.bin"))
        assertEquals(DownloadState.COMPLETED, resume(pending).state)
        assertArrayEquals("data".toByteArray(), bytes)
        assertTrue(fake.created.isEmpty())
        assertFalse(prefixMatches("data".byteInputStream(), "dx".byteInputStream(), 2))
        assertFalse(prefixMatches("data".byteInputStream(), "d".byteInputStream(), 2))
    }

    @Test fun closeFailureCannotPublishAndRetryUsesNonConflictingName() = runBlocking {
        staging = true
        closeFailure = true
        fake.inspections[tree] = UserTreeInspection(UserTreeState.Writable, "USB", setOf(target.name))
        part.writeText("data")
        val failed = resume(record.copy(publication = Publication(PublicationPhase.RECEIVED,4,false,null)))
        assertEquals(DownloadState.FAILED, failed.state)
        assertTrue(failed.publication!!.displayName!!.endsWith(".part"))
        assertTrue(part.exists())
        closeFailure = false
        val done = resume(failed)
        assertEquals(DownloadState.COMPLETED, done.state)
        assertNotEquals(target.name, done.fileName)
        assertTrue(done.destinationPath!!.startsWith("content://published/"))
        assertTrue(fake.deleted.isEmpty())
    }

    @Test fun providerWithoutRenameCommitsOnlyAfterVerification() = runBlocking {
        part.writeText("data")
        val store = Store(record, PublicationPhase.VERIFYING)
        try { publishReceivedFile(record, store, part, publisher, Clock.SystemClock); fail() } catch (_: IOException) {}
        val pending = store.get(record.id)!!
        assertNotEquals(DownloadState.COMPLETED, pending.state)
        assertEquals(target.name, pending.publication!!.displayName)
        assertTrue(part.exists())
        assertEquals(DownloadState.COMPLETED, resume(pending).state)
        assertEquals(1, fake.created.size)
    }

    @Test fun missingSourceNeverFallsThroughToHttp() = runBlocking {
        val pending = record.copy(publication = Publication(PublicationPhase.RECEIVED, 4, false, null))
        assertEquals(DownloadState.FAILED, resume(pending).state)
        assertTrue(fake.created.isEmpty())
    }

    @Test fun localMoveSurvivesProcessDeathBeforeCommit() = runBlocking {
        part.writeText("data")
        val local = record.copy(destinationTreeUri = null, destinationDisplayLabel = null)
        val store = Store(local, PublicationPhase.VERIFYING)
        try { publishReceivedFile(local, store, part, publisher, Clock.SystemClock); fail() } catch (_: IOException) {}
        assertEquals("data", target.readText())
        assertEquals(DownloadState.COMPLETED, resume(store.get(local.id)!!).state)
        assertEquals("data", target.readText())
    }

    @Test fun processRestartRespectsManualResumeAndRetainsRestartSource() = runBlocking {
        val checkpoint = Publication(PublicationPhase.RECEIVED, 4, true, null)
        checkpoint.source(target).writeText("data")
        val store = Store(record.copy(publication = checkpoint))
        DownloadInterruptionRecovery.recover(store, Clock.SystemClock, DownloadInterruptionTrigger.PROCESS_RESTART)
        val paused = store.get("save")!!
        assertEquals(DownloadState.PAUSED, paused.state)
        assertEquals(checkpoint, paused.publication)
        assertEquals(DownloadState.COMPLETED, resume(paused).state)
        assertFalse(checkpoint.source(target).exists())
    }

    @Test fun oneHttpRequestPersistsAllStepsIncludingUnknownLength() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setChunkedBody("data", 2))
            server.start()
            val initial = record.copy(state = DownloadState.QUEUED, downloadedBytes = 0, totalBytes = null,
                url = server.url("/file").toString())
            val store = Store(initial)
            DownloadTransferEngine(destinationPublisher = publisher).executeTransfer("save", initial.url, part, store)
            assertEquals(1, server.requestCount)
            assertEquals(listOf(PublicationPhase.RECEIVED, PublicationPhase.WAITING, PublicationPhase.COPYING, PublicationPhase.VERIFYING), store.phases)
            assertEquals(DownloadState.COMPLETED, store.get("save")!!.state)
            assertArrayEquals("data".toByteArray(), bytes)
        }
    }

    @Test fun equalSizeMismatchKeepsGoodSourceForNetworkFreeRetry() = runBlocking {
        part.writeText("data")
        corruptWrite = true
        val failed = resume(record.copy(publication = Publication(PublicationPhase.RECEIVED,4,false,null)))
        assertEquals(DownloadState.FAILED, failed.state)
        assertEquals("data", part.readText())
        corruptWrite = false
        assertEquals(DownloadState.COMPLETED, resume(failed).state)
        assertArrayEquals("data".toByteArray(), bytes)
    }

    @Test fun digestRejectsEqualLengthCorruptionAndTruncation() {
        fun compare(remote: String) = matchingSha256("good".byteInputStream(), remote.byteInputStream())
        assertTrue(compare("good"))
        assertFalse(compare("goof"))
        assertFalse(compare("goo"))
    }

    /** Opt in only with two disposable image mounts. The normal suite uses a small fixture. */
    @Test fun filesystemCopyAndRecovery() = runBlocking {
        val fat = System.getenv("SDM_TEST_FAT32")?.let(::File)
        val ex = System.getenv("SDM_TEST_EXFAT")?.let(::File)
        require((fat == null) == (ex == null))
        val size = if (fat == null) 1024L * 1024 + 17 else (1L shl 32) + 17
        val fixture = java.util.UUID.randomUUID().toString()
        val targetEx = File(ex ?: dir, fixture)
        val targetFat = fat?.let { File(it, fixture) }
        if (fat != null) {
            require(java.nio.file.Files.getFileStore(fat.toPath()).type() == "msdos")
            require(java.nio.file.Files.getFileStore(ex!!.toPath()).type() == "exfat")
        }
        java.io.RandomAccessFile(part, "rw").use {
            it.setLength(size)
            it.writeUTF("start")
            it.seek(size / 2)
            it.writeUTF("middle")
            it.seek(size - 8)
            it.writeUTF("end")
        }
        fun hash(file: File): String {
            val sha = java.security.MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    sha.update(buffer, 0, n)
                }
            }
            return sha.digest().joinToString("") { "%02x".format(it) }
        }
        val expected = hash(part)
        var requests = 0
        suspend fun transfer(file: File, initial: Download): Download {
            fake.inspections[requireNotNull(initial.destinationTreeUri)] = UserTreeInspection(UserTreeState.Writable, "USB")
            val volume = object : UserTreeAccess by fake {
                override fun writeWithProgress(documentUri: String, source: File, report: (Int) -> Unit) {
                    java.nio.file.Files.newOutputStream(file.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW).use { out ->
                        source.inputStream().use { copyReportingProgress(it, out, size, report) }
                    }
                }
                override fun verifyDocument(documentUri: String, source: File, interrupted: Boolean) =
                    file.length() == size && hash(file) == expected
            }
            val pub = SafDownloadDestinationPublisher(volume,
                SaveLocationCoordinator(SaveLocationStore(InMemoryPreferences()), FakeTreeUriGrantStore(), volume), { dir })
            val client = okhttp3.OkHttpClient.Builder().addInterceptor {
                requests++
                throw IOException("Unexpected HTTP request")
            }.build()
            val repo = Store(initial.copy(state = DownloadState.QUEUED, error = null, failedAtEpochMillis = null))
            DownloadTransferEngine(okHttpClient = client, destinationPublisher = pub)
                .executeTransfer(initial.id, initial.url, part, repo)
            return repo.get(initial.id)!!
        }
        var pending = record.copy(downloadedBytes = size, totalBytes = size,
            publication = Publication(PublicationPhase.RECEIVED, size, false, null))
        if (targetFat != null) {
            pending = transfer(targetFat, pending)
            println("FAT32 bytes=${targetFat.length()} state=${pending.state} error=${pending.error}")
            assertEquals(DownloadState.FAILED, pending.state)
            assertTrue(targetFat.length() in 1 until (1L shl 32))
            assertEquals(expected, hash(part))
            // The test explicitly selects the other volume and discards the old document reference.
            pending = pending.copy(destinationTreeUri = tree.replace("1234", "9999"),
                publication = Publication(PublicationPhase.RECEIVED, size, false, null))
        }
        val done = transfer(targetEx, pending)
        assertEquals(DownloadState.COMPLETED, done.state)
        assertFalse(part.exists())
        assertEquals(0, requests)
        val actual = hash(targetEx)
        assertEquals(expected, actual)
        println("bytes=$size source=$expected destination=$actual HTTP=$requests")
    }

    @Test fun streamVerificationRejectsTruncationOrExtraBytes() {
        fun compare(value: String) = identicalStreams(ByteArrayInputStream("file".toByteArray()), ByteArrayInputStream(value.toByteArray()))
        assertTrue(compare("file"))
        assertFalse(compare("fil"))
        assertFalse(compare("file!"))
        assertFalse(compare("fake"))
    }
}
