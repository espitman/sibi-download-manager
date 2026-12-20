package com.espitman.sdm.notification

import com.espitman.sdm.domain.Download
import com.espitman.sdm.domain.DownloadState
import com.espitman.sdm.ui.RecentTransferSpeedTracker
import com.espitman.sdm.ui.decimalSpeedDisplay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferNotificationAggregateTest {
    @Test
    fun progressIncludesOnlyActiveTransfersWhileStatusCountsAllPending() {
        val snapshot = TransferNotificationAggregate.from(listOf(
            record("active", DownloadState.DOWNLOADING, 40L, 100L),
            record("queued", DownloadState.QUEUED, 10L, 100L),
            record("paused", DownloadState.PAUSED, 50L, 200L),
            record("done", DownloadState.COMPLETED, 100L, 100L),
        ))

        assertEquals(3, snapshot.pendingCount)
        assertEquals("1 active | 1 queued | 1 paused", snapshot.statusText)
        assertFalse(snapshot.progress.indeterminate)
        assertEquals(40, snapshot.progress.percent)
        assertEquals("40 B / 100 B", snapshot.progress.text)
        assertEquals("0 MB/s", snapshot.speedText)
        assertEquals("0 MB/s | 40 B / 100 B | 1 active | 1 queued | 1 paused", snapshot.compactText())
        assertFalse(snapshot.compactText().contains('\n'))
        assertTrue(snapshot.compactText().startsWith(snapshot.speedText))
    }

    @Test
    fun unknownQueuedSizeAndLargePausedFileDoNotDistortActiveProgress() {
        val snapshot = TransferNotificationAggregate.from(listOf(
            record("a", DownloadState.DOWNLOADING, 20, 100),
            record("b", DownloadState.DOWNLOADING, 180, 300),
            record("paused", DownloadState.PAUSED, 900_000_000, 12_830_000_000),
            record("queued", DownloadState.QUEUED, 500, null),
        ))
        assertEquals(50, snapshot.visibleProgress?.percent)
        assertEquals("200 B / 400 B", snapshot.visibleProgress?.text)
    }

    @Test
    fun compactTextIsSingleLineWithSpeedVolumeAndCounts() {
        val snapshot = TransferNotificationAggregate.from(
            downloads = listOf(record("active", DownloadState.DOWNLOADING, 40L, 100L)),
            bytesPerSecond = 1_500_000L,
        )
        assertEquals("2 MB/s", snapshot.speedText)
        assertEquals("2 MB/s | 40 B / 100 B | 1 active", snapshot.compactText())
        assertFalse(snapshot.compactText().contains('\n'))
        assertTrue(snapshot.compactText().startsWith("2 MB/s"))
        assertEquals(
            "2 MB/s | 40 B / 100 B | 1 active | 2 completed | 1 stalled",
            snapshot.compactText(completedSinceStart = 2, stalledCount = 1),
        )
    }

    @Test
    fun unknownSizeMakesAggregateProgressIndeterminate() {
        val snapshot = TransferNotificationAggregate.from(listOf(
            record("active", DownloadState.CONNECTING, 5L, null),
            record("queued", DownloadState.QUEUED, 0L, 100L),
        ))

        assertEquals("1 active | 1 queued", snapshot.statusText)
        assertTrue(snapshot.progress.indeterminate)
        assertEquals("5 B", snapshot.progress.text)
        assertEquals("0 MB/s | 5 B | 1 active | 1 queued", snapshot.compactText())
        assertFalse(snapshot.compactText().contains('\n'))
    }

    @Test
    fun liveSpeedAndStaleDecayUseSharedTrackerAndDecimalDisplay() {
        val tracker = RecentTransferSpeedTracker()
        val first = record("live", DownloadState.DOWNLOADING, 0L, 2_000_000L)
            .copy(updatedAtEpochMillis = 1_000L)
        assertEquals(0L, tracker.aggregateBytesPerSecond(listOf(first), 1_000L))

        val progressing = first.copy(downloadedBytes = 1_000_000L, updatedAtEpochMillis = 2_000L)
        val liveRate = tracker.aggregateBytesPerSecond(listOf(progressing), 2_000L)
        assertEquals(1_000_000L, liveRate)
        val live = TransferNotificationAggregate.from(listOf(progressing), liveRate)
        assertEquals(decimalSpeedDisplay(1_000_000L).formatted, live.speedText)
        assertEquals("1 MB/s | 976.56 KB / 1.91 MB | 1 active", live.compactText())
        assertFalse(live.compactText().contains('\n'))
        assertTrue(live.compactText().startsWith(live.speedText))

        val held = tracker.aggregateBytesPerSecond(
            listOf(progressing),
            2_000L + RecentTransferSpeedTracker.DEFAULT_STALE_WINDOW_MILLIS,
        )
        assertEquals(1_000_000L, held)
        val stale = tracker.aggregateBytesPerSecond(
            listOf(progressing),
            2_000L + RecentTransferSpeedTracker.DEFAULT_STALE_WINDOW_MILLIS + 1L,
        )
        assertEquals(0L, stale)
        assertEquals("0 MB/s", TransferNotificationAggregate.from(listOf(progressing), stale).speedText)
    }

    @Test
    fun terminalDownloadsDoNotKeepAnOngoingSummary() {
        val snapshot = TransferNotificationAggregate.from(listOf(
            record("done", DownloadState.COMPLETED, 100L, 100L),
            record("failed", DownloadState.FAILED, 3L, 100L),
        ))
        assertEquals(0, snapshot.pendingCount)
        assertEquals("", snapshot.statusText)
    }

    @Test fun idleSummaryOmitsSpeedAndProgressEvenWithUnknownSize() {
        val idle = TransferNotificationAggregate.from(listOf(
            record("paused", DownloadState.PAUSED, 0, 100),
            record("queued", DownloadState.QUEUED, 0, null),
        ))
        assertEquals(null, idle.visibleProgress)
        assertEquals("1 queued | 1 paused", idle.compactText())
        val active = TransferNotificationAggregate.from(listOf(record("live", DownloadState.DOWNLOADING, 20, 100)))
        assertEquals(20, active.visibleProgress?.percent)
    }

    @Test
    fun etaRoundsUpAndExcludesInactiveFiles() {
        val active = record("active", DownloadState.DOWNLOADING, 9, 100)
        val paused = record("paused", DownloadState.PAUSED, 50, 900)
        val snapshot = TransferNotificationAggregate.from(listOf(active, paused), 10)
        assertEquals(10L, snapshot.etaSeconds)
        assertEquals(null, snapshot.copy(bytesPerSecond = 0).etaSeconds)
        assertEquals(null, snapshot.copy(remainingBytes = null).etaSeconds)
        assertEquals(null, snapshot.copy(remainingBytes = 0).etaSeconds)
    }

    @Test
    fun repeatedTicksAndProgressBurstsDoNotRepostButActionsAndAlertsAreImmediate() {
        val updates = TransferNotificationUpdates()
        val live = record("active", DownloadState.DOWNLOADING, 20, 100)
        fun snapshot(bytes: Long) = TransferNotificationAggregate.from(listOf(live.copy(downloadedBytes = bytes)))
        assertTrue(updates.shouldPost(snapshot(20), 0))
        assertFalse(updates.shouldPost(snapshot(21), 100))
        assertTrue(updates.shouldPost(snapshot(25), 1000))
        assertFalse(updates.shouldPost(snapshot(25), 2000))
        assertTrue(updates.shouldPost(snapshot(25), 2001, force = true))
        val paused = TransferNotificationAggregate.from(listOf(live.copy(state = DownloadState.PAUSED)))
        assertTrue(updates.shouldPost(paused, 2020))
        assertTrue(updates.shouldPost(snapshot(26), 2040))
        assertTrue(updates.shouldPost(snapshot(100), 2060))
    }

    private fun record(id: String, state: DownloadState, downloaded: Long, total: Long?) = Download(
        id = id,
        url = "https://example.com/$id",
        fileName = "$id.bin",
        destinationPath = "/downloads/$id.bin",
        totalBytes = total,
        downloadedBytes = downloaded,
        state = state,
        error = if (state == DownloadState.FAILED) "failed" else null,
        createdAtEpochMillis = 1L,
        updatedAtEpochMillis = 1L,
        startedAtEpochMillis = null,
        completedAtEpochMillis = if (state == DownloadState.COMPLETED) 2L else null,
    )
}
