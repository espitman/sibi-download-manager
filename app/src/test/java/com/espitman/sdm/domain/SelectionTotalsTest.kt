package com.espitman.sdm.domain

import com.espitman.sdm.torrent.TorrentContents
import com.espitman.sdm.torrent.TorrentFile
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class SelectionTotalsTest {
    @Test fun folderAndPartialSelectionFollowTheSameFilesAsTheSheet() {
        val contents = TorrentContents("root","",byteArrayOf(),listOf(
            TorrentFile(0,"root/season/a",10),TorrentFile(1,"root/season/b",20),TorrentFile(2,"root/c",5)))
        for (indexes in listOf(emptySet(),setOf(0),setOf(0,1),setOf(0,1,2))) {
            val result = contents.selectionSummary(indexes)
            assertEquals(contents.selectionTotals(indexes).bytes, result.getLong("bytes"))
            val folder = result.getJSONObject("folders").getJSONObject("season")
            assertEquals(30,folder.getInt("bytes"))
            assertEquals(indexes.size == 1,folder.getBoolean("partial"))
            assertEquals(indexes.size >= 2,folder.getBoolean("all"))
        }
        assertThrows(IllegalArgumentException::class.java) { torrentSelection(JSONArray("[0,0]"),true) }
        assertThrows(IllegalArgumentException::class.java) { torrentSelection(JSONArray("[0.1]"),true) }
    }
}
