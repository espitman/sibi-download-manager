package com.espitman.sdm.data

import com.espitman.sdm.domain.*
import com.espitman.sdm.storage.privateGroupFolder
import com.espitman.sdm.ui.groupLayout
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class GroupTreeTest {
    private var disk = """[{"id":"root","name":"Series","members":[]}]"""
    private val store = DownloadGroups(disk) { disk = it }
    private val path = "Series › Breaking Bad › Season 1"
    private val a = Download(id="a", url="https://example.invalid/a", fileName="a", createdAtEpochMillis=1,
        state=DownloadState.DOWNLOADING, totalBytes=100, downloadedBytes=50)
    private val b = a.copy(id="b", totalBytes=900, downloadedBytes=150)

    @Test fun pickerCreatesPathsAndRejectsDuplicatesAndExcessDepth() {
        val show = store.createForPicker("root", "Berlin")
        val id = store.named(show)!!.id
        val season = store.createForPicker(id, "s01")
        assertEquals("Series › Berlin › s01", season)
        assertThrows(IllegalArgumentException::class.java) { store.createForPicker(id, "S01") }
        assertThrows(IllegalArgumentException::class.java) { store.createForPicker(store.named(season)!!.id, "episode") }
        assertThrows(IllegalArgumentException::class.java) { store.createForPicker(null, "invalid › path") }
        assertEquals("Movies", store.createForPicker(null, " Movies "))
    }

    @Test fun upgradePathsAndRecency() {
        val one = store.assign(path, listOf("a"))
        val two = store.assign("Series › Dark › Season 1", listOf("b"))
        assertNotEquals(one.id, two.id)
        store.assign(path.lowercase(), listOf("c"))
        val tree = GroupTree(DownloadGroups(disk) {}.groups.value)
        assertEquals(path, tree.path(tree.recent().first()))
        assertEquals(listOf("a","c","b"), tree.members(tree.get("root")))
        assertThrows(IllegalArgumentException::class.java) { store.assign("$path › Episode", emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { store.delete("root") }
    }

    @Test fun moveWholeBranchWithoutCycleOrFourthLevel() {
        val leaf = store.assign(path, listOf("a"))
        val show = leaf.parent!!
        val other = store.assign("Other", emptyList())
        assertThrows(IllegalArgumentException::class.java) { store.edit("root") { it.copy(parent = other.id) } }
        assertThrows(IllegalArgumentException::class.java) { store.edit(show) { it.copy(parent = leaf.id) } }
        store.edit(show) { it.copy(parent = other.id) }
        assertEquals(leaf, store.named("Other › Breaking Bad › Season 1"))
    }

    @Test fun independentFolderCutsMirroringWithoutLosingTimeOrSharedSpeed() {
        val leaf = store.assign(path, listOf("a"))
        store.assign("Series › Dark", listOf("b"))
        val time = DownloadSchedule(DownloadSchedule.Kind.ONCE, startEpochMillis=123)
        store.edit("root") { it.copy(folder="phone", speed=10000, schedule=time, mirror=true) }
        val tree = GroupTree(store.groups.value)
        assertEquals(listOf("Series","Breaking Bad","Season 1"), tree.directories(leaf))
        assertEquals("phone", tree.resolved(leaf).folder)
        store.edit(leaf.id) { it.copy(folder="usb", inheritFolder=false) }
        val changed = GroupTree(DownloadGroups(disk) {}.groups.value)
        val current = changed.get(leaf.id)
        assertEquals("usb", changed.resolved(current).folder)
        assertTrue(changed.directories(current).isEmpty())
        assertEquals(time, changed.resolved(current).schedule)
        assertEquals(5000L,store.limit("a", listOf(a,b)))
        store.edit(leaf.id) { it.copy(inheritSpeed=false,inheritSchedule=false) }
        assertNull(store.limit("a", listOf(a,b)))
        assertNull(GroupTree(store.groups.value).resolved(store.named(path)!!).schedule)
        assertEquals(10000L,store.limit("b", listOf(a,b)))
    }

    @Test fun nestedHeadersFoldIndependentlyAndUseByteTotals() {
        val leaf = store.assign(path,listOf("a"))
        store.assign("Series › Breaking Bad › Season 2",listOf("b"))
        val layout = groupLayout(listOf("b","a"),store.groups.value,listOf(a,b))
        assertEquals(listOf(20,20,50),layout.banners.getValue("a").map { it.progress })
        assertEquals(1,layout.visibleHeaders("a",setOf("root")).size)
        assertTrue(layout.visibleHeaders("b",setOf("root")).isEmpty())
        assertTrue(layout.hidden("a", setOf(leaf.id)))
        assertFalse(layout.hidden("b", setOf(leaf.id)))
    }

    @Test fun directoryCreationIsRepeatableAndContained() {
        val root = Files.createTempDirectory("tree").toFile()
        try {
            val names = listOf("Series","Breaking Bad","Season 1")
            val folder = privateGroupFolder(root,names)
            assertTrue(folder.isDirectory)
            assertEquals(folder,privateGroupFolder(root,names))
            for (bad in listOf("..",".","a/b","a\\b",".sdm-saf-staging")) {
                assertThrows(IllegalArgumentException::class.java) { privateGroupFolder(root,listOf(bad)) }
            }
        } finally { root.deleteRecursively() }
    }
}
