package com.espitman.sdm.download

import com.espitman.sdm.domain.*
import com.espitman.sdm.data.DownloadGroup
import org.junit.Assert.*
import org.junit.Test

class GroupQueueTest {
    private val rows = listOf("a","b","c","d").map { id ->
        Download(id=id, fileName=id, url="https://example.invalid/$id", state=DownloadState.QUEUED,createdAtEpochMillis=1)
    }
    private val high = DownloadGroup("one","Series",listOf("b","a"),priority=3,sequential=true)
    private val low = DownloadGroup("two","Audio",listOf("c","d"),priority=1)
    private val groups = listOf(high,low)
    private val scheduler = GroupQueue()

    @Test fun preservesOrderAndGroupLimitWithClaimsAndOtherGroups() {
        val batch = scheduler.select(rows,groups,3,emptySet(),emptySet(),5)
        assertEquals(listOf("b","c","d"),batch.map { it.id })
        assertEquals(listOf("c"),scheduler.select(rows,groups,2,setOf("b"),emptySet(),5).map { it.id })
        assertTrue(scheduler.select(rows,groups,1,setOf("a"),emptySet(),5).isEmpty())
    }

    @Test fun lowerPriorityStillGetsSlotsWithOneGlobalSlot() {
        val starts = List(12) { scheduler.select(rows,groups,1,emptySet(),emptySet(),10).single().id }
        assertEquals(9,starts.count { it=="b" })
        assertEquals(3,starts.count { it=="c" })
    }

    @Test fun skipsClosedWindowsAndHonorsIndependentLimits() {
        val future = rows[1].copy(schedule=DownloadSchedule(DownloadSchedule.Kind.ONCE,startEpochMillis=200))
        val batch = scheduler.select(rows.map { if(it.id=="b") future else it },
            listOf(high,low.copy(parallel=1)),4,emptySet(),emptySet(),5)
        assertEquals(listOf("a","c"),batch.map { it.id })
    }
}
