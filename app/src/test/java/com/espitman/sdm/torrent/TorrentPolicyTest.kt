package com.espitman.sdm.torrent

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TorrentPolicyTest {
    private val files = listOf(TorrentFile(0,"one",200), TorrentFile(2,"two",100), TorrentFile(3,"three",500))
    private val original = TorrentSelection(setOf(0, 3))
    private fun draft(): JSONObject {
        val fields = original.fields(files, emptyList(), TorrentNetwork())
        return JSONObject().apply {
            repeat(fields.length()) { i ->
                val field = fields.getJSONObject(i)
                put(field.getString("key"),field.getString("value"))
            }
        }
    }

    @Test fun oldJobsAndLiveSelectionRoundTrip() {
        assertEquals(TorrentPolicy(), TorrentPolicy.read(JSONObject()))
        assertEquals("Normal", original.choice(0))
        assertEquals("Skip", original.choice(2))
        val next = original.editFiles(files,draft().put("file-0","Skip").put("file-2","Low").put("file-3","High"))
        assertEquals(setOf(2,3),next.selected)
        val restored = next.copy(policy = TorrentPolicy.read(JSONObject(next.policy.json().toString())))
        assertEquals(next,restored)
        assertEquals("High",restored.choice(3))
        assertEquals("Low",restored.choice(2))
        assertEquals("Skip",restored.choice(0))
    }

    @Test fun invalidChangesFailBeforeSaving() {
        assertThrows(IllegalArgumentException::class.java) { original.editFiles(files,draft().put("file-0","Skip").put("file-3","Skip")) }
        assertThrows(IllegalArgumentException::class.java) { original.editFiles(files,draft().put("file-2","bad")) }
        assertEquals(setOf(0,3),original.selected)
    }

    @Test fun previewReadsNeverCrossPieceOrFileBoundaries() {
        assertEquals(2,verifiedReadSize(0,100,14,16,32))
        assertEquals(16,verifiedReadSize(2,100,14,16,32))
        assertEquals(1,verifiedReadSize(99,100,14,16,32))
        assertEquals(-1,verifiedReadSize(100,100,14,16,32))
        assertEquals(null,previewMime("file.html"))
        assertEquals("video/mp4",previewMime("file.MP4"))
    }

    @Test fun seedLimitsAreIndependentAndInclusive() {
        val policy = original.policy.limits(draft().put("ratio","1.5").put("minutes","2")
            .put("uploadMiB","1").put("rateKiB","250"))
        assertFalse(policy.reached(149,100,119_999))
        assertTrue(policy.reached(150,100,119_999))
        assertTrue(policy.reached(0,100,120_000))
        assertTrue(policy.reached(1048576,2000000,1))
        assertFalse(TorrentPolicy().reached(Long.MAX_VALUE,1,Long.MAX_VALUE))
        assertEquals(policy, TorrentPolicy.read(policy.json()))
        for ((key,value) in listOf("ratio" to "NaN","minutes" to "-1","rateKiB" to "2147483647","uploadMiB" to "1.5"))
            assertThrows(IllegalArgumentException::class.java) { original.policy.limits(draft().put(key,value)) }
    }

    @Test fun trackerValidationAndNetworkOptions() {
        val urls = trackerList("udp://tracker.example:8080\nhttps://example.com/a\nhttps://example.com/a")
        assertEquals(2, urls.size)
        assertEquals(emptyList<String>(),trackerList(""))
        listOf("file:///data", "udp://tracker.example","https://user:pass@tracker.example").forEach {
            assertThrows(IllegalArgumentException::class.java) { trackerList(it) }
        }
        val state = TorrentPolicy(trackers = urls, recheck = true)
        assertEquals(state, TorrentPolicy.read(state.json()))
        assertEquals(TorrentNetwork(), TorrentNetwork.parse(draft()))
        assertThrows(IllegalArgumentException::class.java) { TorrentNetwork.parse(draft().put("peers","0")) }
        assertThrows(IllegalArgumentException::class.java) { TorrentNetwork.parse(draft().put("encryption","other")) }
        val privateFields = original.fields(files, null, TorrentNetwork()).toString()
        assertFalse(privateFields.contains("trackers"))
        assertFalse(privateFields.contains("DHT"))
    }
}
