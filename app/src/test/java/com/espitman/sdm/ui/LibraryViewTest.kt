package com.espitman.sdm.ui

import com.espitman.sdm.data.DownloadGroup
import com.espitman.sdm.domain.*
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class LibraryViewTest {
    private val today = LocalDate.of(2026,12,22)
    private val first = Download(id="a",url="https://video.example/a",fileName="z.mp4",state=DownloadState.PAUSED,
        destinationDisplayLabel="USB",totalBytes=500,createdAtEpochMillis=today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli())
    private val second = first.copy(id="b",fileName="A.pdf",totalBytes=null,state=DownloadState.FAILED,error="Failed",createdAtEpochMillis=1)
    private val rows = listOf(first,second)
    @Test fun viewOrderDoesNotRewriteQueue() {
        for(order in listOf("Name A–Z","Oldest first","Status")) {
            assertEquals(rows.reversed(),LibraryView(mapOf("Order" to order)).select(rows,emptyList()))
        }
        for(order in listOf("Largest first","Smallest first","Newest first","Name Z–A")) {
            assertEquals(rows,LibraryView(mapOf("Order" to order)).select(rows,emptyList()))
        }
        assertSame(rows,LibraryView().select(rows,emptyList()))
    }
    @Test fun combineSearchAndFiltersIncludingDescendants() {
        val groups=listOf(DownloadGroup("1","Shows",emptyList()),DownloadGroup("2","Season",listOf("a"),parent="1"))
        val rules=mapOf("Group" to "Shows","Status" to "Paused","Domain" to "video.example","Type" to "Video",
            "Added" to "Today","Filename" to "Z.","Folder" to "USB")
        assertEquals(listOf(first),LibraryView(rules).select(rows,groups,today))
        for(key in rules.keys-"Added") assertTrue(LibraryView(rules+(key to "missing")).select(rows,groups,today).isEmpty())
        assertEquals(listOf(second),LibraryView(mapOf("Status" to "Failed")).select(rows,groups,today))
        assertTrue(LibraryView(rules).select(rows,groups,today.plusDays(1)).isEmpty())
    }
}
