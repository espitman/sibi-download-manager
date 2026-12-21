package com.espitman.sdm.web

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.espitman.sdm.data.AppRepositories
import com.espitman.sdm.domain.DownloadState
import android.content.Intent
import com.espitman.sdm.storage.SdmTestDocumentsProvider
import com.espitman.sdm.storage.PersistableTreeUriGrants
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

import com.espitman.sdm.data.SiteProfiles
import com.espitman.sdm.data.settings.SettingsRepository
import com.espitman.sdm.domain.Download

@RunWith(AndroidJUnit4::class)
class WebParityDeviceTest {
    @Test fun panelAndNativeRepositoriesAgree() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        org.junit.Assume.assumeTrue(context.packageName.endsWith(".browserqa"))
        SiteProfiles.init(context)
        WebPanelRuntime.initialize(context)
        val access = WebPanelRuntime.access
        val (pending, ticket) = access.request("SDM web fixture test", "127.0.0.1")
        check(access.approve(pending.id))
        val secret = checkNotNull(access.collect(pending.id, ticket))
        val browser = access.authorize(secret)
        val bridge = WebAppBridge(context)
        val router = WebRouter(access, { "Fixture" }, { null }, bridge::handle)
        val repository = AppRepositories.downloads(context)
        repository.awaitInitialized()
        fun request(path: String, body: JSONObject? = null, bytes: ByteArray? = null, key: String = UUID.randomUUID().toString()): LanHttpServer.Response {
            val headers = mutableMapOf("authorization" to "Bearer $secret")
            if (body != null || bytes != null) {
                headers["idempotency-key"] = key
                headers["content-type"] = if (bytes == null) "application/json" else "application/x-bittorrent"
            }
            return router.handle(LanHttpServer.Request(if (body == null && bytes == null) "GET" else "POST", path, headers,
                bytes ?: body?.toString()?.toByteArray() ?: byteArrayOf(), "127.0.0.1"))
        }

        fun read(path: String, data: JSONObject? = null): JSONObject {
            val response = request("/api/$path", data)
            assertEquals(path, 200, response.status)
            return JSONObject(response.body.decodeToString())
        }
        fun state() = read("state")
        val settings = SettingsRepository.get(context)
        val before = settings.settings.value
        val domain = "test-${UUID.randomUUID()}.example.com"
        val id = UUID.randomUUID().toString()
        val link = "https://$domain/file.zip"
        try {
            for (field in listOf("speedAlerts", "downloadComplete")) {
                assertFalse(state().getJSONObject("settings").has(field))
                assertEquals(400, request("/api/settings", JSONObject().put(field, true)).status)
            }
            read("settings", JSONObject().put("threshold", 81).put("pauseLow", true).put("chargingOnly", true)
                .put("batteryResume", false).put("allowRoaming", true))
            val current = settings.settings.value
            assertEquals(before.copy(battery = before.battery.copy(threshold = 81, pauseLow = true,
                chargingOnly = true, resume = false), allowRoaming = true), current)
            assertEquals(400, request("/api/settings", JSONObject().put("threshold", 96)).status)
            assertEquals(current, settings.settings.value)
            val edit = JSONObject().put("name","QA").put("enabled",false).put("start","23:00")
                .put("end","01:00").put("days",JSONArray().put("SATURDAY"))
            read("settings", JSONObject().put("scheduleEdit",edit))
            val row = settings.settings.value.schedules.last()
            assertTrue(row.overnight)
            edit.put("id", row.id).put("name","New name")
            read("settings", JSONObject().put("scheduleEdit",edit))
            assertEquals("New name", settings.settings.value.schedules.last().name)
            read("settings", JSONObject().put("scheduleEdit",edit.put("delete",true)))
            assertEquals(before.schedules, settings.settings.value.schedules)
            val mutation = JSONObject().put("revision",read("profiles/list",JSONObject()).getString("revision"))
                .put("profile", JSONObject().put("domain",domain).put("subdomains",true)
                    .put("slots",1).put("agent","PrivateAgent").put("prefix","Show"))
            read("profiles/change", mutation)
            assertEquals(400,request("/api/profiles/change",mutation).status)
            assertEquals("PrivateAgent",SiteProfiles.match(link)?.agent)
            val result = read("profiles/test",JSONObject().put("links",JSONArray().put(link)))
            assertEquals(domain,result.getString("domain"))
            assertEquals(1,result.getInt("slots"))
            val export = read("profiles/export").getString("text")
            assertFalse(export.contains("PrivateAgent"))
            assertFalse(read("profiles/list",JSONObject()).toString().contains("PrivateAgent"))
            assertEquals(400,request("/api/profiles/import",bytes=export.toByteArray()).status)
            repository.insert(Download(id=id,url=link,fileName="test.zip",state=DownloadState.PAUSED,
                createdAtEpochMillis=System.currentTimeMillis(),totalBytes=100,downloadedBytes=100))
            val selection = JSONObject().put("all",false).put("ids",JSONArray().put(id)).put("save",true)
            assertEquals(link+"\n",read("archive/export",selection).getString("text"))
            val preview = JSONObject(request("/api/archive/preview", bytes="$link\nbad\nhttps://example.org/a".toByteArray()).body.decodeToString())
            assertEquals(1,preview.getInt("invalid"))
            assertEquals(1,preview.getInt("duplicates"))
            read("archive/confirm",preview.put("cancel",true))
            assertEquals(400,request("/api/archive/confirm",preview.put("cancel",false)).status)
            assertEquals(400, request("/api/downloads/add",JSONObject().put("links",JSONArray().put(link))).status)
            val tabs = state().getJSONArray("tabs")
            assertEquals(4,tabs.length())
            for (i in 0 until 4) {
                val tab = tabs.getJSONObject(i)
                assertEquals(tab.getInt("count"),tab.getJSONArray("ids").length())
            }
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            val grant = SdmTestDocumentsProvider.treeUri()
            val grants = PersistableTreeUriGrants(context.contentResolver)
            val prefs = context.getSharedPreferences("saved_download_folders", 0)
            try {
                context.grantUriPermission(context.packageName, grant, flags or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
                grants.takeReadWrite(grant.toString())
                val roots = read("folders").getJSONArray("folders")
                val token = List(roots.length()) { roots.getJSONObject(it) }.first { it.getString("kind") == "selected" }.getString("id")
                assertFalse(prefs.contains(grant.toString()))
                read("saved", JSONObject().put("token", token))
                val saved = read("saved").getJSONArray("rows").getJSONObject(0)
                assertTrue(prefs.contains(grant.toString()))
                assertTrue(saved.has("token"))
                val test = JSONObject().put("links", JSONArray().put(link)).put("folder", saved.getString("token"))
                for (batch in listOf(false, true)) {
                    assertTrue(read("profiles/test", test.put("batch", batch)).getJSONArray("destinations").getString(0).contains(saved.getString("name")))
                }
                assertTrue(read("queue/storage").getJSONArray("sections").length() > 1)
                grants.releaseReadWrite(grant.toString())
                assertFalse(read("saved").getJSONArray("rows").getJSONObject(0).has("token"))
                assertEquals(400, request("/api/profiles/test",test).status)
                assertEquals(1, read("queue/storage").getJSONArray("sections").length())
                grants.takeReadWrite(grant.toString())
                assertTrue(read("saved").getJSONArray("rows").getJSONObject(0).has("token"))
                assertTrue(read("queue/storage").getJSONArray("sections").length() > 1)
                read("saved",JSONObject().put("remove",saved.getString("id")))
                assertFalse(prefs.contains(grant.toString()))
                assertTrue(grants.hasReadWrite(grant.toString()))
            } finally {
                prefs.edit().remove(grant.toString()).commit()
                grants.releaseReadWrite(grant.toString())
                context.revokeUriPermission(grant, flags)
            }
            val remove = selection.put("completedOnly",true).put("confirmed",true).put("deleteFiles",true)
            assertFalse(read("downloads/remove",remove).getJSONArray("results").getJSONObject(0).getBoolean("removed"))
            assertNotNull(repository.get(id))
        } finally {
            settings.update { before }
            repository.delete(id)
            SiteProfiles.change(context,domain,emptyList())
            access.revoke(browser.id)
            bridge.close()
        }
    }
}
