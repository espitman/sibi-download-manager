package com.espitman.sdm.web

import org.json.JSONArray
import org.json.JSONObject

/** Stable API boundary; transport and browser credentials are independent from Android UI. */
class WebRouter(
    private val access: WebAccess,
    private val deviceName: () -> String,
    private val asset: (String) -> Pair<String, ByteArray>?,
    private val commands: (LanHttpServer.Request, WebAccess.Browser) -> LanHttpServer.Response,
) {
    private val pairingPaths = setOf("/api/pair", "/api/request", "/api/approval",
        "/api/companion/request", "/api/companion/approval")

    private fun authenticate(request: LanHttpServer.Request): WebAccess.Browser {
        val scoped = request.method == "POST" && request.path in setOf("/api/companion/send", "/api/companion/disconnect")
        if (scoped && request.headers["authorization"] == null) throw AccessDenied()
        return access.authorize(credential(request), scoped)
    }

    fun handle(request: LanHttpServer.Request): LanHttpServer.Response = try {
        route(request)
    } catch (_: AccessDenied) { json(401, JSONObject().put("error", "Access required")) }
    catch (_: PairingRateLimited) { json(429, JSONObject().put("error", "Wait one minute before trying again")) }
    catch (_: org.json.JSONException) { json(400, JSONObject().put("error", "Invalid request data")) }
    catch (e: IllegalArgumentException) { json(400, JSONObject().put("error", e.message ?: "Invalid request")) }
    catch (_: IllegalStateException) { json(409, JSONObject().put("error", "Operation is unavailable in the current state")) }

    /** Authenticate and apply route limits before transport allocates or reads the body. */
    fun preflight(request: LanHttpServer.Request): LanHttpServer.Response? {
        val path = request.path
        val public = request.method == "GET" && path in setOf("/api/info", "/api/companion/info") ||
            request.method == "POST" && path in pairingPaths
        if (path.startsWith("/api/") && !public) {
            try { authenticate(request) }
            catch (_: AccessDenied) { return json(401, JSONObject().put("error", "Access required")) }
        }
        if (!path.startsWith("/api/") && request.method !in setOf("GET", "HEAD"))
            return json(405, JSONObject().put("error", "Method not supported"))
        val limit = when {
            request.method in setOf("GET", "HEAD") -> 0
            public -> 4096
            path == "/api/torrent/upload" -> LanHttpServer.MAX_BODY_BYTES
            path.startsWith("/api/batch/") -> 4 * 1024 * 1024
            path in setOf("/api/backup/review", "/api/archive/preview", "/api/profiles/import") -> 5 * 1024 * 1024
            else -> 256 * 1024
        }
        if ((request.headers["content-length"]?.toLongOrNull() ?: 0) > limit)
            return json(413, JSONObject().put("error", "Request body too large"))
        return null
    }

    private fun route(request: LanHttpServer.Request): LanHttpServer.Response {
        val path = request.path
        if (!path.startsWith("/api/")) {
            if (request.method !in setOf("GET", "HEAD")) return json(405, JSONObject().put("error", "Method not supported"))
            val allowed = when (path) {
                "/", "/index.html" -> "web/index.html"
                "/panel.css" -> "web/panel.css"
                "/panel.js" -> "web/panel.js"
                "/icons.svg" -> "web/icons.svg"
                "/font-regular.ttf" -> "web/font-regular.ttf"
                "/font-semibold.ttf" -> "web/font-semibold.ttf"
                else -> return json(404, JSONObject().put("error", "Not found"))
            }
            val resource = asset(allowed) ?: return json(404, JSONObject().put("error", "Not found"))
            return LanHttpServer.Response(contentType = resource.first, body = resource.second)
        }
        if (request.method == "GET" && path == "/api/companion/info") {
            val origin = request.headers["origin"]
            val headers = if (origin != null && isExtensionOrigin(origin))
                mapOf("Access-Control-Allow-Origin" to origin, "Vary" to "Origin") else emptyMap()
            return json(value = JSONObject().put("service", "SDM Companion").put("device", deviceName()))
                .copy(headers = headers)
        }
        if (request.method == "GET" && path == "/api/info") {
            return json(200, JSONObject().put("version", 1).put("device", deviceName()).put("authenticated", runCatching {
                access.authorize(credential(request))
            }.isSuccess))
        }
        if (request.method == "POST" && path in pairingPaths) {
            val body = body(request)
            val companion = path.startsWith("/api/companion/")
            return when (path) {
                "/api/pair" -> grant(access.pair(body.getString("code"), body.getString("browser"), request.peer))
                "/api/request", "/api/companion/request" -> {
                    val (pending, ticket) = access.request(if (companion) "SDM Companion" else body.getString("browser"), request.peer, companion)
                    json(202, JSONObject().put("id", pending.id).put("ticket", ticket).put("expiresAt", pending.expiresAt))
                }
                else -> {
                    val session = access.collect(body.getString("id"), body.getString("ticket"), companion)
                    if (session == null) json(202, JSONObject().put("pending", true)) else if (companion) json(200, JSONObject().put("session", session)) else grant(session)
                }
            }
        }
        val browser = authenticate(request)
        if (browser.linksOnly) {
            if (path == "/api/companion/disconnect") {
                access.revoke(browser.id)
                return json(200, JSONObject().put("ok", true))
            }
            return commands(request, browser)
        }
        if (request.method == "GET" && path == "/api/extension/chromium.zip") {
            val file = path.substringAfterLast('/')
            val resource = asset("companion/$file") ?: return json(404, JSONObject().put("error", "Package unavailable"))
            return LanHttpServer.Response(contentType = "application/zip", body = resource.second,
                headers = mapOf("Content-Disposition" to "attachment; filename=sdm-$file", "Cache-Control" to "no-store"))
        }
        if (path.startsWith("/api/extension/")) return json(404, JSONObject().put("error", "Package unavailable"))
        if (request.method == "GET" && path == "/api/browsers") {
            return json(200, JSONObject().put("appLock", if (com.espitman.sdm.data.AppLock.options.value.enabled) "On" else "Off").put("current", browser.id).put("browsers", JSONArray(access.browsers.value.map {
                JSONObject().put("id", it.id).put("browser", it.browser).put("address", it.address).put("approvedAt", it.approvedAt).put("linksOnly", it.linksOnly)
                    .put("lastAccess",it.lastAccess).put("activity",access.activity(it)).put("scope",it.scopeLabel)
            })))
        }
        if (request.method == "POST" && path == "/api/revoke") {
            val id = body(request).getString("id")
            access.disconnect(id)
            return json(200, JSONObject().put("ok", true))
        }
        return commands(request, browser)
    }
    private fun grant(session: String): LanHttpServer.Response = json(200, JSONObject().put("session", session)).copy(
        // HttpOnly cookie permits native browser file streaming without putting credentials in URLs.
        headers = mapOf("Set-Cookie" to "sdm_session=$session; Path=/api/; HttpOnly; SameSite=Strict; Max-Age=315360000"),
    )
    private fun credential(request: LanHttpServer.Request): String? {
        request.headers["authorization"]?.let { value ->
            if (!value.startsWith("Bearer ")) throw AccessDenied()
            return value.removePrefix("Bearer ")
        }
        val matches = request.headers["cookie"].orEmpty().split(';').map { it.trim() }
            .filter { it.startsWith("sdm_session=") }
        if (matches.size > 1) throw AccessDenied()
        return matches.singleOrNull()?.substringAfter('=')
    }
    companion object {
        private val extensionOrigin = Regex("chrome-extension://[a-p]{32}")
        internal fun isExtensionOrigin(origin: String?) = origin != null && extensionOrigin.matches(origin)

        fun body(request: LanHttpServer.Request): JSONObject {
            require(request.headers["content-type"]?.substringBefore(';')?.trim() == "application/json") { "JSON content type required" }
            require(request.body.size <= (if (request.path.startsWith("/api/batch/")) 4 * 1024 * 1024 else 256 * 1024)) { "JSON body too large" }
            return JSONObject(request.body.toString(Charsets.UTF_8))
        }
        fun json(status: Int = 200, value: JSONObject): LanHttpServer.Response =
            LanHttpServer.Response(status, body = value.toString().toByteArray(Charsets.UTF_8))
    }
}
