package com.espitman.sdm.data

import com.espitman.sdm.domain.Download
import com.espitman.sdm.domain.DownloadState
import com.espitman.sdm.download.GroupQueue
import org.junit.Assert.*
import org.junit.Test
import com.espitman.sdm.network.siteHeaders

class SiteProfilesTest {
    private val base = SiteProfile("Example.com", subdomains = true, slots = 1).checked()

    @Test fun domainBoundariesAndSpecificity() {
        val cdn = SiteProfile("cdn.example.com").checked()
        val rules = listOf(base, cdn)
        assertSame(cdn, rules.matchSite("https://CDN.example.com:8443/path"))
        assertSame(base, rules.matchSite("https://a.cdn.example.com/file"))
        assertSame(base, rules.matchSite("https://example.com./"))
        assertNull(rules.matchSite("https://badexample.com"))
        assertNull(rules.matchSite("https://example.com.attacker.net"))
        assertNull(rules.matchSite("https://example.com@attacker.net"))
        assertNull(listOf(cdn).matchSite("https://other.cdn.example.com"))
    }

    @Test fun invalidSettings() {
        for (invalid in listOf("https://example.com", "*.example.com", "com", "co.uk", "a..com", "example.com/path"))
            assertThrows(IllegalArgumentException::class.java) { base.copy(domain = invalid).checked() }
        for (invalid in listOf(base.copy(agent = "a\r\nCookie: abc"), base.copy(prefix = "../"),
            base.copy(referer = "https://user:password@example.com"), base.copy(slots = 0),
            base.copy(connections = 33), base.copy(retries = -1), base.copy(speedKiB = 0)))
            assertThrows(IllegalArgumentException::class.java) { invalid.checked() }
    }

    @Test fun portableProfilesExcludeLocalData() {
        val local = base.copy(folder = "content://secret", label = "secret", agent = "secret", referer = "https://example.com/secret")
        val export = SiteProfiles.encode(listOf(local))
        assertFalse(export.contains("secret"))
        assertEquals(listOf(base), SiteProfiles.decode(export))
        val privateJson = SiteProfiles.encode(listOf(local), true)
        assertEquals(listOf(local), SiteProfiles.decode(privateJson, true))
        assertEquals(listOf(base), SiteProfiles.decode(privateJson))
        assertThrows(IllegalArgumentException::class.java) { SiteProfiles.decode(SiteProfiles.encode(listOf(base, base))) }
    }

    @Test fun profileHeadersStayOnTheOriginalOrigin() {
        val site = base.copy(agent = "SDM test", referer = "https://example.com/ref")
        fun headers(url: String) = okhttp3.Request.Builder().url(url).apply {
            siteHeaders("https://example.com/start", url, site)
        }.build().headers
        assertEquals(site.agent, headers("https://example.com/file")["User-Agent"])
        assertEquals(site.referer, headers("https://example.com/file")["Referer"])
        for (target in listOf("https://cdn.example.com/", "http://example.com/", "https://example.com:8443/")) {
            assertNull(headers(target)["Referer"])
            assertNull(headers(target)["User-Agent"])
        }
    }

    @Test fun saturatedSiteDoesNotBlockAnother() {
        val rows = listOf("example.com", "cdn.example.com", "example.org").mapIndexed { i, host ->
            Download(id = "$i", fileName = "$i", url = "https://$host/$i", state = DownloadState.QUEUED, createdAtEpochMillis = 1)
        }
        fun pick(claims: Set<String>) = GroupQueue().select(rows, emptyList(), 3, claims, emptySet(), 1, listOf(base)).map { it.id }
        assertEquals(listOf("0", "2"), pick(emptySet()))
        assertEquals(listOf("2"), pick(setOf("0")))
    }
}
