package com.espitman.sdm.ui

import com.espitman.sdm.data.DownloadGroup
import com.espitman.sdm.domain.*
import org.junit.Assert.*
import org.junit.Test

class GroupLayoutTest {
    private val a = Download(id="a", url="https://example.invalid/a",fileName="a",createdAtEpochMillis=1,
        state=DownloadState.COMPLETED, completedAtEpochMillis=1, totalBytes=100, downloadedBytes=100)
    private val b = a.copy(id="b", state=DownloadState.PAUSED, completedAtEpochMillis=null, totalBytes=900, downloadedBytes=100)
    private val groups = listOf(DownloadGroup("g","Season",listOf("b","a")))
    @Test fun orderAndWeightedProgressUseVisibleFilesOnly() {
        val all = groupLayout(listOf("a","b"),groups,listOf(a,b))
        assertEquals(listOf("b","a"),all.ids)
        assertEquals(20,all.headers.getValue("b").progress)
        assertEquals(100,groupLayout(listOf("a"),groups,listOf(a,b)).headers.getValue("a").progress)
        assertNull(groupLayout(listOf("a","b"),groups,listOf(a,b.copy(totalBytes=null))).headers.getValue("b").progress)
    }
}
