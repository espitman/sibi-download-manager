package com.espitman.sdm.ui

import com.espitman.sdm.data.AfterRule
import com.espitman.sdm.domain.*
import com.espitman.sdm.storage.*
import org.junit.Assert.*
import org.junit.Test

class LibraryCompletionTest {
    @Test fun onlySuccessfulTransfersTriggerActions() {
        for(state in DownloadState.entries) {
            val row=Download(url="https://example.com/a",fileName="a",createdAtEpochMillis=1,state=state,
                completedAtEpochMillis=if(state==DownloadState.COMPLETED) 2L else null,
                error=if(state==DownloadState.FAILED) "Failed" else null)
            assertFalse(AfterRule().applies(row))
            assertEquals(state==DownloadState.COMPLETED,AfterRule("app").applies(row))
            assertEquals(state==DownloadState.COMPLETED,AfterRule(suggest=true).applies(row))
        }
    }

    @Test fun missingRequiresAnAccessibleDestination() {
        for(presence in CompletedDestinationPresence.entries) {
            assertEquals("Storage disconnected",availabilityMessage(false,false,presence))
            assertEquals("Storage unavailable",availabilityMessage(true,false,presence))
        }
        assertEquals("File deleted",availabilityMessage(true,true,CompletedDestinationPresence.Missing))
        assertEquals("Folder missing",availabilityMessage(true,true,CompletedDestinationPresence.Missing,true))
        assertEquals("Storage unavailable",availabilityMessage(true,true,CompletedDestinationPresence.AccessUnavailable))
        assertNull(availabilityMessage(true,true,CompletedDestinationPresence.Readable))
    }
}
