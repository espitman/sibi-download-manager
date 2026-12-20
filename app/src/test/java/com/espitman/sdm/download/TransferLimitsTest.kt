package com.espitman.sdm.download

import com.espitman.sdm.domain.*
import com.espitman.sdm.storage.SaveLocationDestinationAllocator
import java.io.*
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class TransferLimitsTest {
    private val tree = "content://com.android.externalstorage.documents/tree/1234-ABCD%3ASeries"
    private val other = tree.replace("1234", "5678")
    private val sub = tree.replace("Series", "Films")

    @Test fun oneWriterPerVolumeAndOtherVolumesCanProceed() = runBlocking {
        val events = mutableListOf<String>()
        CopyLanes.run(tree) {
            launch(start = CoroutineStart.UNDISPATCHED) { CopyLanes.run(sub) { events.add("same") } }
            CopyLanes.run(other) { events.add("other") }
            assertEquals(listOf("other"), events)
        }
        yield()
        assertEquals(listOf("other","same"), events)
    }

    @Test fun fullNetworkQueueAndPendingCopiesAreIndependent() {
        val active = Download(id="a", url="https://example.invalid/a",fileName="a",createdAtEpochMillis=1,
            state=DownloadState.DOWNLOADING,destinationTreeUri=tree,publication=Publication(PublicationPhase.RECEIVED,4,false,null))
        val same = active.copy(id="b", state=DownloadState.QUEUED, destinationTreeUri=sub)
        val different = same.copy(id="c", destinationTreeUri=other)
        val network = same.copy(id="d", destinationTreeUri=null, publication=null)
        val rows = listOf(active,same,different,network)
        assertEquals(setOf("c","d"),DownloadQueuePolicy.select(rows,1).map { it.id }.toSet())
        assertEquals(listOf("c"),DownloadQueuePolicy.select(rows,1, setOf("d")).map { it.id })
        assertTrue(DownloadQueuePolicy.select(rows,1,setOf("c","d")).isEmpty())
    }

    @Test fun oversizedStagedFileIsRejectedBeforeHttp() = runBlocking {
        val root = createTempDirectory().toFile()
        try {
            val file = File(root,"large")
            val row = Download(id="large",url="https://example.invalid/large",fileName="large",
                destinationPath=file.path, destinationTreeUri=tree, totalBytes=StagingQuota.LIMIT+1,
                state=DownloadState.QUEUED, createdAtEpochMillis=1)
            val repo = DownloadTransferEngineTest.FakeDownloadRepository(listOf(row))
            DownloadTransferEngine().executeTransfer(row.id,row.url,DownloadPartFile.forDestination(file),repo)
            assertEquals(StagingQuota.OVERSIZED,repo.get(row.id)!!.error)
        } finally { root.deleteRecursively() }
    }

    @Test fun capIncludesExistingPartsAndUnknownLengthStreamsButNotLocalDownloads() {
        val root = createTempDirectory().toFile()
        try {
            val staging = SaveLocationDestinationAllocator.stagingDirectory(root)
            val previous = File(staging,"existing.part").apply { writeText("123") }
            val quota = StagingQuota(7)
            TransferOutput(File(staging,"another.part"),false,quota).use { writer ->
                writer.write(ByteArray(4))
                assertThrows(IOException::class.java) { writer.write(1) }
            }
            assertEquals("123",previous.readText())
            TransferOutput(File(root,"local"),false,quota).use { it.write(ByteArray(12)) }
            previous.delete()
            TransferOutput(File(staging,"segment"),false,quota).use { it.write(ByteArray(3)) }
        } finally { root.deleteRecursively() }
    }
}
