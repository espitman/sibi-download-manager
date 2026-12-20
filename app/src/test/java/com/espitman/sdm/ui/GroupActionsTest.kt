package com.espitman.sdm.ui

import com.espitman.sdm.domain.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class GroupActionsTest {
    @Test fun actionsSkipIneligibleRowsAndReportIndividualFailures() = runBlocking {
        val first = Download(id="a",fileName="one",url="https://example.invalid/a",
            createdAtEpochMillis=1,state=DownloadState.PAUSED)
        val rows = listOf(first,first.copy(id="b"),first.copy(id="c",state=DownloadState.CANCELLED))
        val retry = AutomaticRetrySettings()
        val result = runEligible(GroupAction.RESUME,rows,retry) { if (it.id=="a") error("offline") }
        assertEquals(listOf("b"),result.accepted)
        assertTrue(result.errors.single().contains("one"))
        assertFalse(GroupAction.RETRY.eligible(first,retry))
        assertTrue(GroupAction.PAUSE.eligible(first.copy(state=DownloadState.QUEUED),retry))
        assertFalse(GroupAction.REFRESH.eligible(first.copy(publication=Publication(PublicationPhase.RECEIVED,1,false,null)),retry))
    }
}
