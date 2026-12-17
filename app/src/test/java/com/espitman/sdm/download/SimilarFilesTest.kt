package com.espitman.sdm.download

import com.espitman.sdm.domain.*
import com.espitman.sdm.network.*
import com.espitman.sdm.storage.CompletedFileProbe
import com.espitman.sdm.storage.FilesystemCompletedFileProbe
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class SimilarFilesTest {
    private val hash = "ab".repeat(32)
    private val existing = Download(
        id = "old", url = "https://example.org/old", fileName = "movie.mkv",
        state = DownloadState.COMPLETED, createdAtEpochMillis = 1, completedAtEpochMillis = 2,
        downloadedBytes = 42, totalBytes = 42, destinationPath = "/old", referenceSha256 = hash,
    )
    private val newFile = DownloadMetadata("https://example.org/new", 42, suggestedFilename = "Movie.mkv")
    private val available = CompletedFileProbe { true }

    @Test fun matchingDigestWinsAcrossDifferentNames() {
        val metadata = newFile.copy(suggestedFilename = "other", referenceSha256 = hash)
        val match = similarFile(metadata, listOf(existing), available)!!
        assertEquals(FileEvidence.ReferenceHash, match.evidence)
        assertTrue(match.readable)
        assertNull(similarFile(metadata.copy(contentLength = 100), listOf(existing), available))
        assertEquals(FileEvidence.ReferenceHash, similarFile(metadata.copy(contentLength = null), listOf(existing), available)?.evidence)
    }

    @Test fun namesRequireKnownEqualSizeAndCannotOverrideConflictingDigests() {
        assertEquals(FileEvidence.NameAndSize, similarFile(newFile, listOf(existing), available)?.evidence)
        for (miss in listOf(newFile.copy(contentLength = null), newFile.copy(contentLength = 41),
            newFile.copy(referenceSha256 = "cd".repeat(32)), newFile.copy(suggestedFilename = "other"))) {
            assertNull(similarFile(miss, listOf(existing), available))
        }
    }

    @Test fun deletionAndDisconnectedStorageNeverReportReadable() {
        val file = File.createTempFile("sdm", ".mkv")
        try {
            file.writeBytes(ByteArray(42))
            val records = listOf(existing.copy(destinationPath = file.absolutePath))
            assertTrue(similarFile(newFile, records, FilesystemCompletedFileProbe)!!.readable)
            assertTrue(file.delete())
            assertFalse(similarFile(newFile, records, FilesystemCompletedFileProbe)!!.readable)
            val usb = existing.copy(destinationPath = "content://test/usb")
            val missing = similarFile(newFile, listOf(usb), CompletedFileProbe { throw SecurityException() })!!
            assertFalse(missing.readable)
            assertTrue(missing.label.contains("unavailable"))
        } finally { file.delete() }
    }

    @Test fun privateAndIncompleteRecordsAreNeverProbed() {
        val never = CompletedFileProbe { error("Unexpected probe") }
        val records = listOf(existing.copy(sourceKey = SESSION_ONLY),
            existing.copy(state = DownloadState.PAUSED, completedAtEpochMillis = null))
        assertNull(similarFile(newFile, records, never))
        assertNull(similarFile(newFile, listOf(existing), never) { true })
    }

    @Test fun failuresDoNotHideOtherBatchMatches() = runBlocking {
        val retriever = object : DownloadMetadataRetriever {
            override suspend fun retrieve(url: String): DownloadMetadataResult {
                if (url.endsWith("bad")) throw java.io.IOException()
                return DownloadMetadataResult.Success(newFile)
            }
        }
        val labels = reviewSimilarFiles(listOf(newFile.url, newFile.url + "bad"), listOf(existing), retriever, available).mapNotNull { it.message }
        assertTrue(labels.first().contains("Possible match"))
        assertTrue(labels.last().contains("Could not check"))
    }
}
