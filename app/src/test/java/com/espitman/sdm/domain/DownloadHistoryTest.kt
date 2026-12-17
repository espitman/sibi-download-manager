package com.espitman.sdm.domain

import org.junit.Assert.*
import org.junit.Test

class DownloadHistoryTest {
    private val url = "https://example.org/file?a=1&b=2"
    private fun record(state: DownloadState) = Download(
        id = state.name, url = url, fileName = "file", state = state, createdAtEpochMillis = 1,
        downloadedBytes = if (state == DownloadState.COMPLETED) 100 else 0, totalBytes = 100,
        completedAtEpochMillis = if (state == DownloadState.COMPLETED) 2 else null,
        error = if (state == DownloadState.FAILED) "timeout" else null,
    )

    @Test fun currentStateOfEveryMatchingRecordIsReturnedOnce() {
        val records = DownloadState.entries.map(::record)
        val matches = matchDownloadHistory(listOf(url, url), records, false) { false }.getValue(url)
        assertEquals(records.map { it.state }, matches.map { it.state })
        assertEquals(records.map { it.id }, matches.map { it.id })
        assertTrue(matches.historyLabel().contains("Paused"))
    }

    @Test fun signaturesAndRedirectsArePreserved() {
        val original = "https://example.org/start"
        val redirected = record(DownloadState.FAILED).copy(sourceKey = sourceKey(original))
        val matches = matchDownloadHistory(listOf(original, url, url + "0", url.replace("a=1&b=2", "b=2&a=1")),
            listOf(redirected), false) { false }
        assertEquals(setOf(original, url), matches.keys)
        assertEquals("In history · Failed", matches.getValue(original).historyLabel())
    }

    @Test fun privateRequestsCannotMatchEachOtherOrPublicHistory() {
        val public = record(DownloadState.DOWNLOADING)
        val scoped = record(DownloadState.COMPLETED).copy(sourceKey = SESSION_ONLY)
        val records = listOf(public, scoped)
        assertTrue(matchDownloadHistory(listOf(url), records, true) { false }.isEmpty())
        assertTrue(matchDownloadHistory(listOf(url), records, false) { true }.isEmpty())
        assertEquals(listOf(public.id),
            matchDownloadHistory(listOf(url), records, false) { false }.getValue(url).map { it.id })
    }
}
