package com.espitman.sdm.storage

import com.espitman.sdm.domain.*
import com.espitman.sdm.domain.PublicationPhase.*
import com.espitman.sdm.download.recheckUsb
import com.espitman.sdm.ui.downloadPresentation
import org.junit.Assert.*
import org.junit.Test

class UsbDestinationTest {
    private val row = Download(id="usb", url="https://example.invalid/x", fileName="x", createdAtEpochMillis=1,
        state=DownloadState.PAUSED, downloadedBytes=10, destinationDisplayLabel="Series",
        destinationTreeUri="content://com.android.externalstorage.documents/tree/1234-ABCD%3ASeries",
        publication=Publication(WAITING_USB,10,false,null))
    private var uuid = "1234-abcd"
    private var mount = "mounted"
    private var grant = true
    private var free = 10L
    private val probe = UsbDestination({ listOf(UsbVolume(uuid,false,mount)) }, { grant }, { free },
        { _, _ -> UserTreeState.Writable })

    @Test fun wrongVolumeCannotResumeEvenWithSameFolderName() {
        uuid = "9999-ABCD"
        assertEquals(WAITING_USB, probe.issue(row))
        assertEquals(row, row.recheckUsb(probe.issue(row), true, 2))
    }

    @Test fun eachBlockerHasDistinctSharedAction() {
        fun expect(phase: PublicationPhase, action: String) {
            assertEquals(phase, probe.issue(row))
            val next = row.recheckUsb(phase, true, 2)
            val view = downloadPresentation(next,2,0,AutomaticRetrySettings(),null,false)
            assertEquals(view.status,view.card.trailing)
            assertTrue(view.status.contains(action))
            assertEquals(DownloadState.PAUSED,next.state)
        }
        mount="mounted_ro"; expect(USB_READ_ONLY,"Enable writing")
        mount="mounted"; grant=false; expect(USB_ACCESS,"Regrant")
        grant=true; free=9; expect(USB_SPACE,"Free up space")
        free=10; assertNull(probe.issue(row))
    }

    @Test fun reattachHonorsManualModeAndDoesNotWakeOrdinaryPauses() {
        assertEquals(USB_READY,row.recheckUsb(null,false,2).publication?.phase)
        val ready = row.recheckUsb(null,true,2)
        assertEquals(DownloadState.QUEUED,ready.state)
        val manual = ready.copy(state=DownloadState.PAUSED)
        assertEquals(manual,manual.recheckUsb(null,true,3))
    }
}
