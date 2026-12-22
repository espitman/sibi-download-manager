package com.espitman.sdm.data

import org.junit.Assert.*
import org.junit.Test

class DownloadDiagnosticsTest {
    @Test fun separatesStagesWithoutIncludingPausedOrManualWait() {
        val t = TimingTotals(0).advance(TransferStage.QUEUE, 1000)
            .advance(TransferStage.CONNECT, 1500).advance(TransferStage.RECEIVE, 3500)
            .advance(TransferStage.RETRY, 5500, true).advance(TransferStage.IDLE, 10500)
            .advance(TransferStage.RECEIVE, 11500).advance(TransferStage.COPY, 12000)
            .advance(TransferStage.RETRY, 15000)
        assertEquals(TimingTotals(15000, 1000, 500, 3000, 500, 2000, 1), t)
        assertTrue(t.report().contains("Receiving: 3.00 s"))
        assertTrue(t.report().contains("Automatic retries: 1"))
    }
}
