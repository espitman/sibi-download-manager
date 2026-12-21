package com.espitman.sdm.domain

import com.espitman.sdm.torrent.TorrentResolver
import com.espitman.sdm.torrent.TorrentStore
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PanelParityTest {
    @Test fun panelPortMustBeAnIntegerInRange() {
        for (port in listOf(1024, 8080, 65535)) assertEquals(port, PanelControl.port(port.toString()))
        for (text in listOf("", "1023", "65536", "8080.5", "1e4", "NaN", "-8080", "+8080"))
            assertNull(text, PanelControl.port(text))
    }

    @Test fun panelChangesRequireConfirmationAndFreshStateBeforeTestingAvailability() {
        val body = JSONObject().put("action", "port").put("port", "9090").put("expectedPort", 8080)
        val probes = mutableListOf<Int>()
        fun change(port: Int = 8080) = PanelControl.prepare(body, true, port, "http://192.168.1.5:$port") { host, next ->
            assertEquals("192.168.1.5", host)
            probes.add(next)
            require(next != 9091)
        }
        assertThrows(IllegalArgumentException::class.java) { change() }
        body.put("confirmed", true)
        assertThrows(IllegalArgumentException::class.java) { change(8888) }
        assertTrue(probes.isEmpty())
        assertEquals("http://192.168.1.5:9090", change().address)
        body.put("port", 9091)
        assertThrows(IllegalArgumentException::class.java) { change() }
        body.put("action", "stop")
        assertEquals(8080, change().port)
        assertEquals(listOf(9090, 9091), probes)
    }

    @Test fun bothInterfacesUseTheSameQueueAndStartModes() {
        for (now in listOf(true, false)) {
            val mode = SubmissionStart.decode(JSONObject().put("startMode", if (now) "now" else "queue"))
            assertEquals(SubmissionStart.fromChoice(now), mode)
            assertFalse(mode.hold)
            assertEquals(now, mode.startNow)
        }
        val legacy = JSONObject().put("startNow", false)
        assertTrue(SubmissionStart.decode(legacy).hold)
        assertThrows(IllegalArgumentException::class.java) { SubmissionStart.decode(legacy.put("startMode", "now")) }
        assertThrows(IllegalArgumentException::class.java) { SubmissionStart.decode(JSONObject().put("startMode", "unknown")) }
    }

    @Test fun torrentInputAndMetadataLimitsAreShared() {
        val url = "https://example.org/file.torrent"
        assertEquals(url, TorrentResolver.checkedLink(" $url "))
        for (bad in listOf("file:///tmp/test", "magnet:", "", url + "a".repeat(8192)))
            assertThrows(IllegalArgumentException::class.java) { TorrentResolver.checkedLink(bad) }
        TorrentStore.validateMetadataSize(1)
        TorrentStore.validateMetadataSize(TorrentStore.MAX_METADATA_BYTES)
        for (size in listOf(0, TorrentStore.MAX_METADATA_BYTES + 1))
            assertThrows(IllegalArgumentException::class.java) { TorrentStore.validateMetadataSize(size) }
    }

    @Test fun replacementLinksPreserveOrderAndRejectPartialInput() {
        val url = "https://example.org/file"
        assertEquals(listOf(url, url), DownloadLinkRefresh.links(" $url\n\n$url ", false))
        assertThrows(IllegalArgumentException::class.java) { DownloadLinkRefresh.links("$url\n$url", true) }
        assertThrows(IllegalArgumentException::class.java) { DownloadLinkRefresh.links("$url\ninvalid", false) }
    }
}
