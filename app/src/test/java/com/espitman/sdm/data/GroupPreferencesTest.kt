package com.espitman.sdm.data

import com.espitman.sdm.domain.*
import org.junit.Assert.*
import org.junit.Test

class GroupPreferencesTest {
    @Test fun shareRebalancesWithActiveMembersAndHonorsIndividualLimits() {
        val a = Download(id="a",fileName="a",url="https://example.invalid/a",createdAtEpochMillis=1,state=DownloadState.DOWNLOADING)
        val b = a.copy(id="b",speedLimitBytesPerSecond=1000)
        val group = DownloadGroup("g","Season",listOf("a","b"),speed=groupSpeed("2.5"))
        assertEquals(1250000L,effectiveLimit("a",listOf(a,b),listOf(group)))
        assertEquals(1000L,effectiveLimit("b",listOf(a,b),listOf(group)))
        assertEquals(2500000L,effectiveLimit("a",listOf(a,b.copy(state=DownloadState.PAUSED)),listOf(group)))
        assertNull(groupSpeed(""))
        assertThrows(IllegalArgumentException::class.java) { groupSpeed("-1") }
    }

    @Test fun preferencesSurviveReloadWithoutExposingUri() {
        var disk = "[]"
        val store = DownloadGroups(disk) { disk = it }
        val group = store.assign("Season",emptyList())
        store.edit(group.id) { it.copy(folder="content://example",folderLabel="Movies",speed=1234,
            schedule=DownloadSchedule(DownloadSchedule.Kind.ONCE,startEpochMillis=300)) }
        val loaded = DownloadGroups(disk) {}.groups.value.single()
        assertEquals(store.groups.value.single(),loaded)
        assertFalse(loaded.json().has("folder"))
    }
}
