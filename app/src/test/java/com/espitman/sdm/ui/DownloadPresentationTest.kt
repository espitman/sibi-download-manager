package com.espitman.sdm.ui

import com.espitman.sdm.domain.*
import org.junit.Assert.*
import org.junit.Test

class DownloadPresentationTest {
    private val retry = AutomaticRetrySettings()
    private fun record(state: DownloadState) = Download(
        id = state.name, url = "https://example.org/a", fileName = state.name,
        state = state, createdAtEpochMillis = 1, totalBytes = 100,
        downloadedBytes = if (state == DownloadState.COMPLETED) 100 else 5,
        completedAtEpochMillis = if (state == DownloadState.COMPLETED) 100 else null,
        error = if (state == DownloadState.FAILED) "HTTP 503" else null,
    )

    @Test fun tabsAndSearchUseExactlyTheNativeOrderAndCounts() {
        val records = DownloadState.entries.map(::record) + listOf(
            record(DownloadState.QUEUED).copy(id = "first", priority = 5),
            record(DownloadState.QUEUED).copy(id = "later", schedule = DownloadSchedule(DownloadSchedule.Kind.ONCE, 5000))
        )
        for (now in listOf(2000L, 6000L)) for (query in listOf("", "que", "nothing")) {
            val cards = records.map { downloadPresentation(it, now, 0, retry, null, false).card }
            val result = downloadTabs(records, cards, query)
            for (category in DownloadCategory.entries) {
                val native = orderDownloadCards(orderedDownloads(records, category).map { mapDownloadToCard(it, now, 0, retry) })
                assertEquals(filterDownloadCards(native, category, query).map { it.id }, result.ids[category])
                assertEquals(downloadTabCounts(native)[category], result.counts[category])
            }
        }
    }

    @Test fun actionsEtaCopyAndRetryAreComputedOnPhone() {
        fun view(state: DownloadState, rate: Long = 0, copy: Int? = null, seed: Boolean = false) =
            downloadPresentation(record(state), 1000, rate, retry, copy, seed)
        assertEquals("00:10", view(DownloadState.DOWNLOADING, 10).eta)
        assertEquals("—", view(DownloadState.DOWNLOADING).eta)
        assertEquals("Copying · 45%", view(DownloadState.DOWNLOADING, copy = 45).status)
        assertEquals("pause", view(DownloadState.FAILED).command)
        assertEquals("pause", view(DownloadState.COMPLETED, seed = true).command)
        assertNull(view(DownloadState.COMPLETED).command)
    }

    @Test fun mixedSelectionUsesNativeEligibleIds() {
        val records = DownloadState.entries.map(::record)
        val ids = records.map { it.id }.toSet()
        val selection = downloadSelectionPresentation(records, ids, retry, 1000, emptySet())
        assertEquals("pause", selection.action)
        assertEquals(downloadsSelectionPauseIds(records, ids, retry), selection.ids)
        assertFalse(selection.refresh)
        val closed = record(DownloadState.QUEUED).copy(schedule = DownloadSchedule(DownloadSchedule.Kind.ONCE, 5000))
        assertTrue(downloadSelectionPresentation(listOf(closed), ids, retry, 1000, emptySet()).ids.isEmpty())
        assertNull(downloadPresentation(closed, 1000, 0, retry, null, false).command)
    }

    @Test fun torrentFileProgressHandlesMissingAndPartialTelemetry() {
        assertNull(torrentFilePercent(DownloadState.COMPLETED, false, 100, null))
        assertEquals(100.0, torrentFilePercent(DownloadState.COMPLETED, true, 100, null))
        assertEquals(30.0, torrentFilePercent(DownloadState.DOWNLOADING, true, 100, 30))
        assertEquals(100.0, torrentFilePercent(DownloadState.DOWNLOADING, true, 100, 120))
    }

    @Test fun publicationPhasesAndBatteryPausesMatchThePhone() {
        val active = record(DownloadState.DOWNLOADING).copy(downloadedBytes = 100)
        for (phase in PublicationPhase.entries) {
            val item = active.copy(publication = Publication(phase, 100, false, null, "content://fixture/a", "a"))
            val view = downloadPresentation(item, 2000, 0, retry, 42, false)
            assertEquals(publicationLabel(item, 42), view.status)
            if (phase == PublicationPhase.COPYING) assertEquals("Copying · 42%", view.status)
        }
        val paused = record(DownloadState.PAUSED).copy(pauseCause = DownloadPauseCause.BATTERY)
        assertEquals("Paused · Battery", downloadPresentation(paused, 2000, 0, retry, null, false).status)
    }
}
