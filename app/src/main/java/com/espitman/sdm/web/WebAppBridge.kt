package com.espitman.sdm.web


import android.content.Context
import com.espitman.sdm.torrent.TorrentPreviews
import com.espitman.sdm.domain.PanelControl
import com.espitman.sdm.torrent.TorrentResolver
import com.espitman.sdm.torrent.TorrentStore
import com.espitman.sdm.domain.selectionSummary
import com.espitman.sdm.domain.torrentSelection
import com.espitman.sdm.data.AppRepositories
import com.espitman.sdm.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

/** Commands always use the application's authoritative repositories and coordinators. */
class WebAppBridge(context: Context) {
    private val context = context.applicationContext
    private val repository = AppRepositories.downloads(this.context)
    private val submissions = com.espitman.sdm.data.LinkSubmissionCommands(this.context)
    private val overview = com.espitman.sdm.data.DownloadOverview(this.context)
    private val torrentCommands = com.espitman.sdm.torrent.TorrentCommands(this.context)
    private val torrents = WebTorrentDrafts()
    private val profiles = com.espitman.sdm.data.ProfileCommands(this.context)
    private val library = com.espitman.sdm.data.LibraryCommands(this.context)
    private val folders = WebFolders(this.context)
    private val batch = com.espitman.sdm.data.BatchCommands(this.context)
    private val storageSettings = WebStorageSettings(this.context, folders)
    private val backups = WebBackups(this.context)
    private val linkRefresh = WebLinkRefresh(this.context)
    private val bulkLinkRefresh = WebBulkLinkRefresh(this.context)
    fun expireDrafts() { val approved = WebPanelRuntime.access.browsers.value.map { it.id }.toSet(); library.expire(approved); torrents.expire(approved); folders.expire(approved); linkRefresh.expire(approved); bulkLinkRefresh.expire(approved); backups.expire(approved); WebPanelRuntime.backupApproval.expire(approved); WebPanelRuntime.folderAccess.expire(); WebPanelRuntime.fileHandoff.expire() }
    fun close() { batch.close(); torrents.close() }
    fun handle(request: LanHttpServer.Request, browser: WebAccess.Browser): LanHttpServer.Response = runBlocking(Dispatchers.IO) {
        library.initialize()
        if (request.method == "POST" && request.path in setOf("/api/batch/inspect", "/api/batch/generate",
            "/api/batch/preview", "/api/batch/check", "/api/batch/cancel")) return@runBlocking handleBatch(request, browser)
        if (request.method == "POST" && request.path in setOf("/api/torrent/selection", "/api/files/selection")) {
            val body = WebRouter.body(request)
            val ids = body.getJSONArray("selected")
            return@runBlocking WebRouter.json(value = if (request.path == "/api/torrent/selection")
                torrents.ready(browser.id, body.getString("id")).selectionSummary(
                    torrentSelection(ids, allowEmpty = true))
            else WebFiles(context).selection(repository.downloads.value, List(ids.length()) { ids.getString(it) }.toSet()))
        }
        if (request.method == "POST") {
            val result = when (request.path) {
                "/api/profiles/list" -> profiles.list(WebRouter.body(request).optString("query"))
                "/api/profiles/test" -> profiles.preview(WebRouter.body(request)) { folders.resolve(browser.id, it).name }
                "/api/archive/export" -> library.export(WebRouter.body(request))
                "/api/settings/search" -> com.espitman.sdm.data.settings.searchSections(WebRouter.body(request))
                else -> null
            }
            if (result != null) return@runBlocking WebRouter.json(value = result)
        }
        if (request.method == "POST" && request.path == "/api/backup/status") {
            return@runBlocking WebRouter.json(value = WebPanelRuntime.backupApproval.status(browser.id, WebRouter.body(request).getString("approval")))
        }
        // Read-only previews must not evict idempotency keys of actual commands.
        if (request.method == "POST" && request.path in setOf("/api/files/view", "/api/view", "/api/schedule/preview", "/api/downloads/removal-preview")) {
            val body = WebRouter.body(request)
            if (request.path == "/api/files/view") return@runBlocking WebRouter.json(
                value = WebFiles(context).list(repository.downloads.value, body.optString("query")))
            if (request.path == "/api/view") return@runBlocking WebRouter.json(value = overview.snapshot(body))
            if (request.path == "/api/downloads/removal-preview") {
                val ids = body.getJSONArray("ids")
                val targets = downloadsSelectionDeleteTargets(repository.downloads.value,
                    (0 until ids.length()).map { ids.getString(it) }.toSet())
                return@runBlocking WebRouter.json(value = JSONObject().put("completed", targets.completedIds.size)
                    .put("incomplete", targets.incompleteIds.size))
            }
            val schedule = WebSchedule.decode(body.get("schedule"))
            return@runBlocking WebRouter.json(value = JSONObject().put("summary", scheduleSummary(schedule)))
        }
        if (request.method == "POST") {
            val key = request.headers["idempotency-key"] ?: throw IllegalArgumentException("Command key is required")
            val fingerprint = java.security.MessageDigest.getInstance("SHA-256")
                .digest((request.path + "\n").toByteArray() + request.body).joinToString("") { "%02x".format(it) }
            WebPanelRuntime.commands.execute(browser.id, key, fingerprint) {
                if (WebPanelRuntime.access.browsers.value.none { it.id == browser.id }) throw AccessDenied()
                dispatch(request, browser)
            }
        } else dispatch(request, browser)
    }
    private suspend fun handleBatch(request: LanHttpServer.Request, browser: WebAccess.Browser) =
        WebRouter.json(value = batch.perform(browser.id, request.path.substringAfterLast('/'), WebRouter.body(request)) { id ->
            val folder = folders.resolve(browser.id, id)
            com.espitman.sdm.download.BatchDestination(folders.allocator(browser.id, id), folder.tree,
                folder.document?.toString(), folder.file)
        })

    private suspend fun dispatch(request: LanHttpServer.Request, browser: WebAccess.Browser): LanHttpServer.Response {
        return when {
            request.method == "GET" && request.path == "/api/queue/storage" -> {
                val report = loadQueueSpace(context)
                WebRouter.json(value = JSONObject().put("summary", report.summary)
                    .put("sections", JSONArray(report.sections.map { section ->
                        JSONObject().put("title", section.title).put("warning", section.warning)
                            .put("values", JSONArray(section.values.map { (label, value) ->
                                JSONObject().put("label", label).put("value", value)
                            }))
                    })))
            }
            request.method == "GET" && request.path == "/api/saved" -> WebRouter.json(value = profiles.folders { uri, label ->
                folders.treeToken(browser.id, uri, label)
            })
            request.method == "POST" && request.path == "/api/saved" -> WebRouter.json(value = profiles.changeFolder(WebRouter.body(request)) {
                folders.grantedRoot(browser.id, it)
            })
            request.method == "POST" && request.path == "/api/profiles/change" -> WebRouter.json(value = profiles.change(WebRouter.body(request)))
            request.method == "POST" && request.path == "/api/profiles/import" -> WebRouter.json(value = profiles.importProfiles(request.body.decodeToString()))
            request.method == "GET" && request.path == "/api/profiles/export" -> WebRouter.json(value = JSONObject()
                .put("text", com.espitman.sdm.data.SiteProfiles.encode(com.espitman.sdm.data.SiteProfiles.rows.value)))
            request.method == "POST" && request.path == "/api/archive/preview" -> WebRouter.json(value = library.preview(browser.id, request.body.decodeToString()))
            request.method == "POST" && request.path == "/api/archive/confirm" -> WebRouter.json(value = library.confirm(browser.id, WebRouter.body(request)))
            request.method == "POST" && request.path == "/api/library/bulk" -> WebRouter.json(value = library.bulk(WebRouter.body(request).getString("action")))
            request.method == "GET" && request.path == "/api/downloads/after" ->
                WebRouter.json(value = com.espitman.sdm.data.AfterDownload.get(context).form())
            request.method == "POST" && request.path == "/api/downloads/after" -> {
                val body = WebRouter.body(request)
                val store = com.espitman.sdm.data.AfterDownload.get(context)
                val suggest = body.getBoolean("suggest")
                WebRouter.json(value = if (body.has("folder"))
                    store.saveSelection(browser.id, folders, body.getString("folder"), suggest)
                else store.save(com.espitman.sdm.data.AfterRule(body.getString("destination"), suggest)))
            }
            request.method == "GET" && request.path == "/api/downloads/view" ->
                WebRouter.json(value = com.espitman.sdm.ui.LibraryViews.get(context).form())
            request.method == "POST" && request.path == "/api/downloads/view" ->
                WebRouter.json(value = com.espitman.sdm.ui.LibraryViews.get(context).change(WebRouter.body(request)))
            request.method == "GET" && request.path == "/api/state" -> WebRouter.json(value = overview.snapshot())
            request.method == "GET" && request.path == "/api/panel" -> {
                val status = WebPanelRuntime.status.value
                WebRouter.json(value = JSONObject().put("port", status.port).put("running", status.running)
                    .put("minimumPort", PanelControl.MIN_PORT).put("maximumPort", PanelControl.MAX_PORT)
                    .put("address", status.address ?: JSONObject.NULL).put("error", status.error ?: JSONObject.NULL))
            }
            request.method == "POST" && request.path == "/api/panel/control" -> {
                val body = WebRouter.body(request)
                val change = WebPanelRuntime.prepareChange(body)
                val sent = java.util.concurrent.atomic.AtomicBoolean()
                WebRouter.json(value = JSONObject().put("accepted", true).put("action", change.action)
                    .put("address", change.address).put("previousAddress", change.previousAddress)).copy(afterSent = {
                    if (sent.compareAndSet(false, true) && WebPanelRuntime.access.browsers.value.any { it.id == browser.id })
                        WebPanelRuntime.applyChange(context, change)
                })
            }
            request.method == "GET" && request.path.startsWith("/api/torrent/details/") -> {
                val id = request.path.removePrefix("/api/torrent/details/")
                WebRouter.json(value = torrentCommands.details(id))
            }
            request.method == "POST" && request.path == "/api/torrent/preview" -> {
                val body = WebRouter.body(request)
                val source = TorrentPreviews.source(body.getString("id"))
                if (body.has("close")) {
                    source.close(browser.id, body.getString("close"))
                    WebRouter.json(value = JSONObject().put("ok", true))
                } else {
                    val playback = source.start(body.getInt("index"), browser.id)
                    WebRouter.json(value = JSONObject().put("token", playback.token))
                }
            }
            request.method == "GET" && request.path.startsWith("/api/torrent/media/") -> {
                val (id, token) = request.path.removePrefix("/api/torrent/media/").split('/')
                val playback = TorrentPreviews.source(id).get(browser.id, token)
                val range = request.headers["range"]
                val span = WebFileRange.parse(range, playback.file.size)
                    ?: return LanHttpServer.Response(416, headers = mapOf("Content-Range" to "bytes */${playback.file.size}"))
                val headers = mutableMapOf("Accept-Ranges" to "bytes", "Cache-Control" to "no-store")
                if (range != null) headers["Content-Range"] = "bytes ${span.start}-${span.end}/${playback.file.size}"
                LanHttpServer.Response(if (range == null) 200 else 206,
                    requireNotNull(com.espitman.sdm.torrent.previewMime(playback.file.path)),
                    headers = headers, length = span.length, stream = object : java.io.InputStream() {
                        private var position = span.start
                        override fun read(): Int {
                            val one = ByteArray(1)
                            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 255
                        }
                        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                            if (WebPanelRuntime.access.browsers.value.none { it.id == browser.id }) throw AccessDenied()
                            if (position > span.end) return -1
                            return playback.read(position, buffer, offset, minOf(length.toLong(), span.end - position + 1).toInt())
                                .also { if (it > 0) position += it }
                        }
                    })
            }
            request.method == "POST" && request.path == "/api/torrent/configure" -> {
                val body = WebRouter.body(request)
                torrentCommands.configure(body.getString("id"), body)
                WebRouter.json(value = JSONObject().put("ok", true))
            }
            request.method == "POST" && request.path == "/api/torrent/seed" -> {
                val body = WebRouter.body(request)
                val id = body.getString("id")
                val seed = torrentCommands.seed(id, body.getBoolean("seed")).seed
                WebRouter.json(value = JSONObject().put("seed", seed))
            }
            request.method == "POST" && request.path == "/api/torrent/resolve" -> {
                val link = TorrentResolver.checkedLink(WebRouter.body(request).getString("link"))
                val id = torrents.start(browser.id) { com.espitman.sdm.torrent.TorrentResolver.link(context, link) }
                WebRouter.json(202, JSONObject().put("id", id))
            }
            request.method == "POST" && request.path == "/api/torrent/upload" -> {
                require(request.headers["content-type"] == "application/x-bittorrent") { "Torrent content type required" }
                TorrentStore.validateMetadataSize(request.body.size)
                val id = torrents.start(browser.id) {
                    com.espitman.sdm.torrent.TorrentNativeRuntime.prepare(context)
                    com.espitman.sdm.torrent.TorrentStore.inspect(request.body)
                }
                WebRouter.json(202, JSONObject().put("id", id))
            }
            request.method == "GET" && request.path.startsWith("/api/torrent/draft/") ->
                WebRouter.json(value = torrents.status(browser.id, request.path.removePrefix("/api/torrent/draft/")))
            request.method == "POST" && request.path == "/api/torrent/cancel" -> {
                torrents.remove(browser.id, WebRouter.body(request).getString("id"))
                WebRouter.json(value = JSONObject().put("ok", true))
            }
            request.method == "POST" && request.path == "/api/torrent/submit" -> {
                val body = WebRouter.body(request)
                val id = body.getString("id")
                val array = body.getJSONArray("selected")
                val selected = torrentSelection(array, allowEmpty = false)
                val start = com.espitman.sdm.domain.SubmissionStart.decode(body)
                val download = torrents.submit(browser.id, id) { contents ->
                    com.espitman.sdm.torrent.TorrentSubmission.submit(context, contents, selected,
                        body.getBoolean("seed"), start.startNow,
                        deferUntilResumed = start.hold,
                        destinationAllocatorOverride = body.optString("folder").takeIf { it.isNotBlank() }?.let { folders.allocator(browser.id, it) })
                }
                WebRouter.json(value = JSONObject().put("id", download.id).put("name", download.fileName))
            }
            request.method == "GET" && request.path == "/api/settings/storage" -> WebRouter.json(value = storageSettings.snapshot())
            request.method == "POST" && request.path == "/api/settings/storage/request" -> {
                storageSettings.requireAvailable()
                val body = WebRouter.body(request)
                WebRouter.json(value = WebPanelRuntime.folderAccess.create(browser.id, body.optString("category").takeIf { it.isNotBlank() }))
            }
            request.method == "GET" && request.path.startsWith("/api/settings/storage/request/") ->
                WebRouter.json(value = WebPanelRuntime.folderAccess.status(browser.id, request.path.substringAfterLast('/')))
            request.method == "POST" && request.path == "/api/settings/storage/request/cancel" -> {
                WebPanelRuntime.folderAccess.cancel(browser.id, WebRouter.body(request).getString("id"))
                WebRouter.json(value = JSONObject().put("cancelled", true))
            }
            request.method == "POST" && request.path == "/api/settings/storage/rename" ->
                WebRouter.json(value = storageSettings.rename(WebRouter.body(request)))
            request.method == "POST" && request.path == "/api/settings/storage" -> {
                val body = WebRouter.body(request)
                WebRouter.json(value = storageSettings.save(browser.id, body))
            }
            request.method == "GET" && request.path == "/api/files" -> WebRouter.json(value = WebFiles(context).list(repository.downloads.value))
            request.method == "GET" && request.path == "/api/folders" -> WebRouter.json(value = folders.list(browser.id, null))
            request.method == "GET" && request.path.startsWith("/api/folders/") -> WebRouter.json(value = folders.list(browser.id, request.path.removePrefix("/api/folders/")))
            request.method == "POST" && request.path == "/api/folders/create" -> {
                val body = WebRouter.body(request)
                WebRouter.json(value = folders.createFolder(browser.id, body.getString("parent"), body.getString("name")))
            }
            request.method == "POST" && request.path == "/api/files/phone" -> {
                val body=WebRouter.body(request)
                val download=repository.get(body.getString("id")) ?: throw IllegalArgumentException("File no longer exists")
                val identity=WebFiles(context).identity(download,body.getString("index")) ?: throw IllegalArgumentException("File is unavailable")
                val action=when(body.getString("action")) {
                    "open" -> com.espitman.sdm.storage.CompletedFileAction.Open
                    "share" -> com.espitman.sdm.storage.CompletedFileAction.Share
                    else -> throw IllegalArgumentException("Unknown file action")
                }
                val pending=WebPanelRuntime.fileHandoff.request(browser.id,browser.browser,identity,action,body.getString("index"))
                WebRouter.json(value=JSONObject().put("id",pending.id).put("message","Open SDM on your phone to confirm this file request"))
            }
            request.method == "POST" && request.path == "/api/files/move" -> {
                WebRouter.json(value = library.move(WebRouter.body(request), { WebFiles(context).canAccess(it, "main") }) { id ->
                    val folder = folders.resolve(browser.id, id)
                    com.espitman.sdm.storage.CompletedFileMoveCoordinator.Target(folder.file, folder.tree, folder.document, folder.name)
                })
            }
            request.method == "POST" && request.path in setOf("/api/files/rename", "/api/downloads/rename") -> {
                val body = WebRouter.body(request)
                val id = body.getString("id")
                val result = library.rename(id, body.getString("name"), request.path == "/api/files/rename") {
                    WebFiles(context).canAccess(it, "main")
                }
                when (result) {
                    is com.espitman.sdm.download.DownloadRenameResult.Success -> WebRouter.json(value = JSONObject().put("name", result.download.fileName))
                    is com.espitman.sdm.download.DownloadRenameResult.Failure -> WebRouter.json(409, JSONObject().put("error", result.message))
                    is com.espitman.sdm.download.DownloadRenameResult.PauseRequired -> WebRouter.json(409, JSONObject().put("error", result.message))
                }
            }
            request.method == "POST" && request.path == "/api/files/delete" -> {
                WebRouter.json(value = library.deleteFiles(WebRouter.body(request)))
            }
            request.method == "POST" && request.path == "/api/downloads/remove" -> {
                WebRouter.json(value = library.remove(WebRouter.body(request)))
            }
            request.method in setOf("GET", "HEAD") && request.path.startsWith("/api/files/") -> {
                val match = Regex("/api/files/([A-Za-z0-9-]+)/(main|[0-9]+)/(download|preview)").matchEntire(request.path)
                    ?: return WebRouter.json(404, JSONObject().put("error", "File not found"))
                val (id, index, operation) = match.destructured
                val download = repository.get(id) ?: return WebRouter.json(404, JSONObject().put("error", "File not found"))
                WebFiles(context).stream(download, index, operation == "preview", request.headers["range"], browser)
            }
            request.method == "POST" && request.path == "/api/downloads/existing" -> {
                val body = WebRouter.body(request)
                runExistingAction(context, body.getString("id"), DuplicateAction.valueOf(body.getString("action")))
                WebRouter.json(value = JSONObject().put("accepted", true))
            }
            request.method == "POST" && request.path == "/api/downloads/review" -> {
                val links = submissions.lines(WebRouter.body(request))
                WebRouter.json(value = WebHttpReview.inspect(
                    links, AppRepositories.metadataRetriever(), repository.downloads.value,
                    com.espitman.sdm.storage.ContentResolverCompletedFileProbe(context),
                ))
            }
            request.method == "POST" && request.path == "/api/batch/add" -> handleBatch(request, browser)
            request.method == "POST" && request.path == "/api/groups" ->
                WebRouter.json(value = com.espitman.sdm.data.GroupCommands(context).perform(WebRouter.body(request)))
            request.method == "POST" && request.path == "/api/companion/send" ->
                WebRouter.json(value = submissions.sendLinks(WebRouter.body(request)))
            request.method == "POST" && request.path == "/api/downloads/add" -> {
                val body = WebRouter.body(request)
                val destination = body.optString("folder").takeIf { it.isNotBlank() }?.let { id ->
                    folders.resolve(browser.id, id)
                    folders.allocator(browser.id, id)
                }
                val schedule = if (body.has("schedule")) WebSchedule.decode(body.get("schedule")) else null
                val limit = if (body.isNull("speedLimit")) null else com.espitman.sdm.data.readSpeedLimit(body.getJSONObject("speedLimit"))
                WebRouter.json(value = submissions.add(body, destination, schedule, limit))
            }
            request.method == "POST" && request.path == "/api/backup/export" -> {
                val body = WebRouter.body(request)
                WebRouter.json(value = backups.beginExport(browser,body.getBoolean("downloads"),body.getBoolean("settings"),body.optBoolean("encrypt")))
            }
            request.method in setOf("GET", "HEAD") && request.path.startsWith("/api/backup/export/") ->
                backups.download(browser.id, request.path.removePrefix("/api/backup/export/"))
            request.method == "POST" && request.path == "/api/backup/review" -> {
                require(request.headers["content-type"]?.substringBefore(';') in setOf("application/json", "application/octet-stream")) { "Choose an SDM JSON backup" }
                WebRouter.json(value = backups.beginReview(browser, request.body))
            }
            request.method == "POST" && request.path == "/api/backup/cancel" -> {
                backups.cancel(browser.id, WebRouter.body(request).getString("review"))
                WebRouter.json(value = JSONObject().put("ok", true))
            }
            request.method == "POST" && request.path == "/api/backup/restore" -> {
                val body = WebRouter.body(request)
                WebRouter.json(value = backups.restore(browser.id, body.getString("review"), body.optBoolean("settings", true), body.optBoolean("confirmed", false)))
            }
            request.method == "GET" && request.path.startsWith("/api/download/diagnostics/") -> {
                val report = repository.diagnostics(request.path.removePrefix("/api/download/diagnostics/"))
                    ?: return WebRouter.json(404, JSONObject().put("error", "Download no longer exists"))
                WebRouter.json(value = JSONObject().put("report", report))
            }
            request.method == "GET" && request.path.startsWith("/api/download/link/") -> {
                val id = request.path.removePrefix("/api/download/link/")
                val record = repository.get(id) ?: return WebRouter.json(404, JSONObject().put("error", "Download no longer exists"))
                WebRouter.json(value = JSONObject().put("url", record.url))
            }
            request.method == "POST" && request.path == "/api/download/link/bulk/check" -> {
                val body=WebRouter.body(request);val ids=body.getJSONArray("ids");val links=body.getJSONArray("links")
                WebRouter.json(value=bulkLinkRefresh.check(browser.id,(0 until ids.length()).map { ids.getString(it) },(0 until links.length()).map { links.getString(it).trim() }))
            }
            request.method == "POST" && request.path == "/api/download/link/bulk/apply" -> {
                val body=WebRouter.body(request)
                WebRouter.json(value=bulkLinkRefresh.apply(browser.id,body.getString("review"),body.getJSONArray("mappings")))
            }
            request.method == "POST" && request.path == "/api/download/link/bulk/cancel" -> {
                bulkLinkRefresh.cancel(browser.id,WebRouter.body(request).getString("review"))
                WebRouter.json(value=JSONObject().put("ok",true))
            }
            request.method == "POST" && request.path == "/api/download/link/check" -> {
                val body = WebRouter.body(request)
                WebRouter.json(value = linkRefresh.check(browser.id, body.getString("id"), body.getString("url")))
            }
            request.method == "POST" && request.path == "/api/download/link/apply" -> {
                val body = WebRouter.body(request)
                WebRouter.json(value = linkRefresh.apply(browser.id, body.getString("review"), body.optBoolean("restartConfirmed", false)))
            }
            request.method == "POST" && request.path == "/api/download/link/cancel" -> {
                linkRefresh.cancel(browser.id, WebRouter.body(request).getString("review"))
                WebRouter.json(value = JSONObject().put("ok", true))
            }
            request.method == "POST" && request.path == "/api/download/checksum" -> {
                val body = WebRouter.body(request)
                val id = body.getString("id")
                val result = library.checksum(id, body.optString("expected"), { WebFiles(context).canAccess(it, "main") }) {
                    if (WebPanelRuntime.access.browsers.value.none { it.id == browser.id }) throw AccessDenied()
                } ?: return WebRouter.json(404, JSONObject().put("error", "Download no longer exists"))
                WebRouter.json(value = result)
            }
            request.method == "POST" && request.path in setOf("/api/settings", "/api/settings/reset") -> {
                WebSettingsPatch.save(context, WebRouter.body(request), reset = request.path.endsWith("/reset"))
                WebRouter.json(value = JSONObject().put("ok", true))
            }
            request.method == "POST" && request.path == "/api/download/schedule" -> {
                val updated = library.schedule(WebRouter.body(request))
                    ?: return WebRouter.json(404, JSONObject().put("error", "Download no longer exists"))
                WebRouter.json(value = JSONObject().put("id", updated.id).put("schedule", WebSchedule.encode(updated.schedule)))
            }
            request.method == "POST" && request.path == "/api/download/limit" -> {
                val updated = library.limit(WebRouter.body(request))
                    ?: return WebRouter.json(404, JSONObject().put("error", "Download no longer exists"))
                WebRouter.json(value = JSONObject().put("id", updated.id).put("speedLimit", updated.speedLimitBytesPerSecond ?: JSONObject.NULL))
            }
            request.method == "POST" && request.path == "/api/download/action" -> {
                WebRouter.json(value = library.action(WebRouter.body(request)))
            }
            request.method == "POST" && request.path == "/api/queue/reorder" -> {
                WebRouter.json(value = library.reorder(WebRouter.body(request)))
            }
            else -> WebRouter.json(404, JSONObject().put("error", "Endpoint not found"))
        }
    }
}
