package com.espitman.sdm.web

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CompanionTest {
    private var time = 10L
    private val access = WebAccess { time }
    private var commands = 0
    private val router = WebRouter(access, { "Phone" }, { "application/zip" to byteArrayOf(1) }) { request, browser ->
        assertTrue(browser.linksOnly)
        assertEquals("/api/companion/send", request.path)
        commands++
        WebRouter.json(value = JSONObject().put("id", "from-phone"))
    }
    private fun call(path: String, token: String? = null, body: JSONObject = JSONObject(), method: String = "POST"): LanHttpServer.Response {
        val headers = mutableMapOf("content-type" to "application/json")
        if (token != null) headers["authorization"] = "Bearer $token"
        val request = LanHttpServer.Request(method, "/api/$path", headers, body.toString().toByteArray(), "192.168.1.1")
        return router.preflight(request) ?: router.handle(request)
    }
    private fun pair(): String {
        val pending = JSONObject(String(call("companion/request").body))
        assertEquals(202, call("companion/approval", body = pending).status)
        assertTrue(access.requests.value.single().linksOnly)
        assertTrue(access.approve(pending.getString("id")))
        assertEquals(401, call("approval", body = pending).status)
        val grant = call("companion/approval", body = pending)
        assertFalse(grant.headers.containsKey("Set-Cookie"))
        assertEquals(401, call("companion/approval", body = pending).status)
        return JSONObject(String(grant.body)).getString("session")
    }
    @Test fun limitedGrantCannotReadPanelOrExecuteFullCommands() {
        val token = pair()
        for (path in listOf("state", "browsers", "extension/chromium.zip", "files"))
            assertEquals(401, call(path, token, method = "GET").status)
        for (path in listOf("downloads/add", "revoke", "panel/control", "settings"))
            assertEquals(401, call(path, token).status)
        assertEquals(200, call("companion/send", token).status)
        assertEquals(200, call("companion/disconnect", token).status)
        assertEquals(401, call("companion/send", token).status)
        assertEquals(1, commands)
    }
    @Test fun ephemeralGrantNeverRestoresAsFullAccessAndExpires() {
        var saved = emptyList<StoredWebBrowser>()
        access.initialize(object : WebSessionStore {
            override fun load() = saved
            override fun save(sessions: List<StoredWebBrowser>) { saved = sessions }
        })
        val token = pair()
        val full = access.pair(access.regenerateCode().value, "Browser", "192.168.1.5")
        assertEquals(full, saved.single().secret)
        assertEquals(401, call("companion/send", full).status)
        assertEquals(401, call("extension/firefox.zip", method = "GET").status)
        assertEquals(404, call("extension/firefox.zip", full, method = "GET").status)
        time += 86_400_000
        assertEquals(401, call("companion/send", token).status)
        assertEquals(200, call("extension/chromium.zip", full, method = "GET").status)
        assertEquals(0, commands)
    }
    @Test fun deniedOrRevokedAccessCannotBeCollected() {
        val pending = JSONObject(String(call("companion/request").body))
        access.deny(pending.getString("id"))
        assertEquals(401, call("companion/approval", body = pending).status)
        val token = pair()
        access.revoke(access.browsers.value.single().id)
        assertEquals(401, call("companion/send", token).status)
    }

    @Test fun discoveryExposesOnlyServiceAndDeviceToExtensionOrigins() {
        val origin = "chrome-extension://" + "a".repeat(32)
        fun info(from: String) = router.handle(LanHttpServer.Request("GET", "/api/companion/info",
            mapOf("origin" to from), byteArrayOf(), "192.168.1.1"))
        val reply = info(origin)
        assertEquals(200, reply.status)
        assertEquals(origin, reply.headers["Access-Control-Allow-Origin"])
        val data = JSONObject(String(reply.body))
        assertEquals(2, data.length())
        assertEquals("SDM Companion", data.getString("service"))
        assertEquals("Phone", data.getString("device"))
        assertNull(info("https://example.org").headers["Access-Control-Allow-Origin"])
        assertTrue(access.requests.value.isEmpty())
    }

    @Test fun packageUsesListenerPortAndNeverCarriesSessionData() {
        val template = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(template).use {
            it.putNextEntry(java.util.zip.ZipEntry("manifest.json"))
            it.write("{}".toByteArray())
        }
        val host = java.net.InetAddress.getByName("10.0.0.7") as java.net.Inet4Address
        for (port in listOf(8081, 9090)) {
            val result = com.espitman.sdm.data.CompanionPackage.forListener(template.toByteArray(), host, port)
            java.util.zip.ZipInputStream(result.inputStream()).use {
                assertEquals("manifest.json", it.nextEntry.name)
                assertEquals("{}", String(it.readBytes()))
                assertEquals("phone.json", it.nextEntry.name)
                val config = JSONObject(String(it.readBytes()))
                assertEquals(1, config.length())
                assertEquals("http://10.0.0.7:$port", config.getString("address"))
                assertNull(it.nextEntry)
            }
        }
    }
}
