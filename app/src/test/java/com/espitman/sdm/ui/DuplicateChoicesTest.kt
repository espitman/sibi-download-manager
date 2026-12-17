package com.espitman.sdm.ui

import com.espitman.sdm.domain.*
import com.espitman.sdm.download.FileEvidence
import com.espitman.sdm.download.SimilarFile
import com.espitman.sdm.storage.CompletedFileProbe
import org.junit.Assert.*
import org.junit.Test

class DuplicateChoicesTest {
    private val url = "https://example.org/a"
    private val paused = Download(id = "a", fileName = "a", url = url, state = DownloadState.PAUSED,
        createdAtEpochMillis = 1, destinationPath = "content://test/a", totalBytes = 10)
    private val completed = paused.copy(state = DownloadState.COMPLETED, completedAtEpochMillis = 10, downloadedBytes = 10)
    private fun actions(record: Download, readable: Boolean = true) = duplicateChoices(
        listOf(record), listOf(HistoryMatch(record.id, record.state)), null, CompletedFileProbe { readable }, 100,
    ).single().actions

    @Test fun completedFilesOnlyOpenWhenReadable() {
        assertEquals(listOf(DuplicateAction.View, DuplicateAction.Open, DuplicateAction.Skip, DuplicateAction.Copy), actions(completed))
        assertFalse(DuplicateAction.Open in actions(completed, false))
        assertFalse(DuplicateAction.Open in actions(completed.copy(destinationPath = null)))
    }

    @Test fun onlyEligibleTransfersCanResume() {
        assertTrue(DuplicateAction.Resume in actions(paused))
        assertTrue(DuplicateAction.Refresh in actions(paused))
        assertTrue(DuplicateAction.Resume in actions(paused.copy(state = DownloadState.FAILED, error = "HTTP 503")))
        assertFalse(DuplicateAction.Resume in actions(paused.copy(state = DownloadState.DOWNLOADING)))
        assertFalse(DuplicateAction.Resume in actions(paused.copy(schedule = DownloadSchedule(DownloadSchedule.Kind.ONCE, 1000))))
    }

    @Test fun skipPreservesOtherLinesAndRemovesRepeatedForms() {
        assertEquals("invalid\nhttps://example.org/b", withoutDuplicate("$url\ninvalid\n[a]($url)\nhttps://example.org/b", url))
    }

    @Test fun approvalIsBoundToCurrentIds() {
        val history = listOf(HistoryMatch("a", DownloadState.COMPLETED))
        assertTrue(requiresCopyDecision(history, emptySet()))
        assertFalse(requiresCopyDecision(history, setOf("a")))
        assertTrue(requiresCopyDecision(history + HistoryMatch("b", DownloadState.PAUSED), setOf("a")))
    }

    @Test fun similarityAndHistoryReferToOneRecordAndDoNotExposePrivateRecords() {
        val match = SimilarFile("a", "a", FileEvidence.NameAndSize, true)
        val history = listOf(HistoryMatch("a", DownloadState.COMPLETED))
        val probe = CompletedFileProbe { true }
        assertEquals(1, duplicateChoices(listOf(completed), history, match, probe).size)
        assertTrue(duplicateChoices(listOf(completed.copy(sourceKey = SESSION_ONLY)), history, match, probe).isEmpty())
    }
}
