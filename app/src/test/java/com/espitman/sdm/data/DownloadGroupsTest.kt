package com.espitman.sdm.data

import org.junit.Assert.*
import org.junit.Test

class DownloadGroupsTest {
    @Test fun membershipAndOrderSurviveReopen() {
        var disk = "[]"
        val store = DownloadGroups(disk) { disk = it }
        val group = store.assign("Season 1", listOf("a","b","a"))
        store.assign("season 1", listOf("c"))
        store.move(group.id, "c", -1)
        store.edit(group.id) { it.copy(name = "North") }
        val restored = DownloadGroups(disk) { disk = it }
        assertEquals(listOf("a","c","b"), restored.named("North")!!.members)
        restored.assign("Other", listOf("b"))
        assertEquals(listOf("a","c"), restored.named("North")!!.members)
        restored.delete(group.id)
        assertEquals(listOf("b"), restored.groups.value.single().members)
        assertThrows(IllegalArgumentException::class.java) { restored.assign(" ", emptyList()) }
    }
}
