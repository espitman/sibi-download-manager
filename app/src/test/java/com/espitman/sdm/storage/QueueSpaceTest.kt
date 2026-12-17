package com.espitman.sdm.storage

import com.espitman.sdm.domain.*
import com.espitman.sdm.download.*
import com.espitman.sdm.ui.queueSpaceReport
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class QueueSpaceTest {
    private val record = Download(id = "a", fileName = "a.bin", url = "https://example.org/a",
        state = DownloadState.QUEUED, createdAtEpochMillis = 1, totalBytes = 100)
    private fun report(vararg files: QueueFile, slots: Int = 1) =
        estimateQueueSpace(files.toList(), slots, mapOf(PHONE_VOLUME to 300L, "usb" to 120L))

    @Test fun followsQueueMembershipEvenWithScheduledAndPausedItems() {
        val records = listOf(record, record.copy(id = "b", state = DownloadState.CONNECTING),
            record.copy(id = "c", state = DownloadState.DOWNLOADING), record.copy(id = "d", state = DownloadState.PAUSED),
            record.copy(id = "e", schedule = DownloadSchedule(DownloadSchedule.Kind.ONCE, 1000)))
        assertEquals(listOf("a", "b", "c"), queueMembers(records, 500).map { it.id })
        assertEquals(4, queueMembers(records, 1000).size)
    }

    @Test fun localRenameKeepsAlreadyAllocatedBytes() {
        val phone = report(QueueFile(100, 40), QueueFile(200, 20)).single()
        assertEquals(300L, phone.finalSize)
        assertEquals(240L, phone.additionalPeak)
        assertEquals(240L, phone.temporaryPeak)
    }

    @Test fun oneVolumeForTwoFoldersWithConcurrentStagingAndPartialCopy() {
        val first = QueueFile(100, 100, "usb", "folder-a", "Series", published = 40)
        val second = QueueFile(200, 10, "usb", "folder-b", "Movies")
        val third = QueueFile(90, 0, "usb", "folder-a", "Series")
        val rows = report(first, second, third)
        assertEquals(190L, rows.first().additionalPeak)
        assertEquals(300L, rows.first().temporaryPeak)
        assertEquals(280L, report(first, second, third, slots = 2).first().additionalPeak)
        val usb = rows.last()
        assertEquals(2, rows.size)
        assertEquals(0L, rows.first().finalSize)
        assertEquals(120L, usb.free)
        assertEquals(390L, usb.finalSize)
        assertEquals(350L, usb.additionalPeak)
        assertEquals(listOf("Series" to 190L, "Movies" to 200L), usb.folders)
        assertEquals("Short by 230 B", queueSpaceReport(QueueSpaceSnapshot(3, rows)).sections.last().warning)
    }

    @Test fun samePhoneTreeCopyAndSegmentMergeDoNotTripleCount() {
        val phone = report(QueueFile(100, 30, folder = "tree", segmented = true)).single()
        assertEquals(170L, phone.additionalPeak)
        assertEquals(200L, phone.temporaryPeak)
        assertEquals(100L, phone.finalSize)
        assertEquals(40L, report(QueueFile(100, 100, folder = "tree", published = 60)).single().additionalPeak)
    }

    @Test fun unknownAndOverflowNeverBecomeZeroOrGrantCapacity() {
        val rows = report(QueueFile(null, 50, "missing", "tree"), QueueFile(20, 0))
        assertNull(rows.first().additionalPeak)
        assertNull(rows.first().temporaryPeak)
        assertEquals(20L, rows.first().finalSize)
        assertNull(rows.last().free)
        assertNull(rows.last().finalSize)
        assertNull(rows.last().additionalPeak)
        assertNull(report(QueueFile(Long.MAX_VALUE, 0, segmented = true)).first().additionalPeak)
        assertNull(report(QueueFile(Long.MAX_VALUE, 0), QueueFile(1, 0)).first().finalSize)
    }

    @Test fun realSegmentsAndPartialMergeAreCreditedWithoutChangingFiles() {
        val directory = createTempDirectory().toFile()
        try {
            val destination = File(directory, "a.bin")
            val size = 2L * 1024 * 1024
            val download = record.copy(destinationPath = destination.path, totalBytes = size,
                downloadedBytes = 100, acceptsRanges = true, etag = "\"tag\"")
            val part = DownloadPartFile.forDestination(destination)
            val ranges = SegmentedTransferPolicy.plan(download, 0, 2)!!
            val pieces = ranges.map { FolderSegmentCheckpoint.file(part, it) }
            pieces.forEach { it.writeBytes(ByteArray(100)) }
            val legacy = httpQueueFile(download, 4, null)
            assertFalse(FolderSegmentCheckpoint.marker(part).exists())
            assertEquals(200L, legacy.existing)
            assertEquals(size * 2 - 200, report(legacy).first().additionalPeak)
            FolderSegmentCheckpoint.save(part, ranges, download)
            pieces.forEach { it.writeBytes(ByteArray((size / 2).toInt())) }
            part.writeBytes(ByteArray(500))
            assertEquals(size - 500, report(httpQueueFile(download, 4, null)).first().additionalPeak)
            assertEquals(500L, part.length())
        } finally { directory.deleteRecursively() }
    }

    @Test fun copyUsesStagedFileAndCountsOnlyRemainingDestinationBytes() {
        val item = httpQueueFile(record, 4, 45).copy(volume = "usb", folder = "tree")
        val rows = report(item)
        assertEquals(0L, rows.first().additionalPeak)
        assertEquals(55L, rows.last().additionalPeak)
    }
}
