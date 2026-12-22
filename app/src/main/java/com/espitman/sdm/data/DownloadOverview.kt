package com.espitman.sdm.data

import android.content.Context
import com.espitman.sdm.data.settings.*
import com.espitman.sdm.domain.DownloadState
import com.espitman.sdm.download.HttpConnectionTelemetry
import com.espitman.sdm.ui.*
import org.json.JSONArray
import org.json.JSONObject

internal class DownloadOverview(private val context: Context,
    private val repository: DownloadRepository = AppRepositories.downloads(context),
) {
    private val after = AfterDownload.get(context)
    private val speeds = RecentTransferSpeedTracker()

    suspend fun snapshot(input: JSONObject? = null): JSONObject {
        val today = com.espitman.sdm.ui.transferredBytesForLocalDayOrZero {
            repository.transferredBytesForLocalDay(System.currentTimeMillis(), java.time.ZoneId.systemDefault())
        }
        com.espitman.sdm.storage.LibraryAvailability.refresh(context,repository.downloads.value)
        return snapshotData(input, today)
    }

    @Synchronized private fun snapshotData(input: JSONObject?, today: Long): JSONObject {
        val now = System.currentTimeMillis()
        val hidden = com.espitman.sdm.ui.CompletedDownloadsVisibility(context).hiddenIds()
        val records = repository.downloads.value.filterNot { it.state == DownloadState.COMPLETED && it.id in hidden }
        val rates = speeds.bytesPerSecondById(records, now)
        val settings = SettingsRepository.get(context).settings.value
        val telemetry = com.espitman.sdm.torrent.TorrentRuntime.telemetry.value
        val copying = com.espitman.sdm.storage.CopyProgress.percentages.value
        val retry = settings.automaticRetry()
        val cards = mutableListOf<DownloadCardModel>()
        val downloads = JSONArray(records.map { download ->
            val torrent = telemetry[download.id]
            val savedTorrent = if (download.isTorrent && torrent == null)
                com.espitman.sdm.torrent.TorrentStore(context).progress(download.id)?.takeIf { it.downloaded == download.downloadedBytes } else null
            val uploaded = torrent?.uploaded ?: savedTorrent?.uploaded ?: 0L
            val rate = torrent?.downloadRate?.toLong() ?: rates[download.id] ?: 0L
            val view = downloadPresentation(download, now, rate, retry, copying[download.id], torrent?.seeding == true)
            val copyStats = copying[download.id]?.let {
                com.espitman.sdm.ui.copyDetails(com.espitman.sdm.storage.CopyProgress.measurements.value[download.id], it)
            }
            val problem = com.espitman.sdm.storage.LibraryAvailability.messages.value[download.id]
            cards += view.card
            JSONObject().put("id", download.id).put("name", download.fileName).put("state", download.state.name)
                .put("suggestOpen", problem==null && after.suggest(download)).put("afterMessage",problem ?: after.summary(download))
                .put("readyToStart", view.card.readyToStart)
                .put("command", view.command ?: JSONObject.NULL).put("commandLabel", view.label)
                .put("canRefresh", view.canRefresh).put("movable", view.movable).put("canCancel", view.movable)
                .put("status", problem ?: if (torrent?.checking == true) "Checking files" else view.status).put("eta", copyStats?.remaining ?: view.eta)
                .put("copySpeed", copyStats?.let { if (it.speed == "—") "—" else "${it.speed} ${it.unit}" } ?: JSONObject.NULL)
                .put("scheduleSummary", scheduleSummary(download.schedule, now))
                .put("percent", (view.card.progress * 100).toInt())
                .put("downloaded", download.downloadedBytes).put("total", download.totalBytes ?: JSONObject.NULL)
                .put("speed", rate)
                .put("connections", if (download.state in setOf(DownloadState.CONNECTING, DownloadState.DOWNLOADING)) HttpConnectionTelemetry.active.value[download.id] ?: 0 else 0)
                .put("torrent", download.isTorrent).put("peers", torrent?.peers ?: 0).put("seeds", torrent?.seeds ?: 0)
                .put("uploadRate", torrent?.uploadRate ?: 0).put("seeding", torrent?.seeding ?: false)
                .put("uploaded", uploaded).put("ratio", torrent?.ratio ?: if (download.downloadedBytes > 0) uploaded.toDouble() / download.downloadedBytes else 0.0)
                .put("checking", torrent?.checking ?: false)
                .put("torrentRevision", if (download.isTorrent) com.espitman.sdm.torrent.TorrentStore.revision.value else 0L)
                .put("fileProgress", JSONObject((torrent?.fileProgress ?: savedTorrent?.files.orEmpty()).mapKeys { it.key.toString() }))
                .put("peerDetails", JSONArray(torrent?.peerDetails.orEmpty().map { JSONObject().put("address", it.address)
                    .put("client", it.client).put("downloadRate", it.downloadRate).put("uploadRate", it.uploadRate).put("progress", it.progress) }))
                .put("trackers", JSONArray(torrent?.trackers.orEmpty().map { JSONObject().put("url", it.url).put("verified", it.verified) }))
                .put("priority", download.priority).put("order", download.sortOrder).put("createdAt", download.createdAtEpochMillis)
                .put("schedule", com.espitman.sdm.domain.ScheduleCodec.encode(download.schedule)).put("retryAt", settings.automaticRetry().dueAt(download) ?: JSONObject.NULL)
                .put("technical", JSONObject()
                    .put("source", com.espitman.sdm.ui.detailsSourceHost(download.url))
                    .put("savePath", com.espitman.sdm.ui.detailsDestinationDisplay(download))
                    .put("security", com.espitman.sdm.ui.detailsSecurityLabel(download.url))
                    .put("resume", com.espitman.sdm.ui.detailsResumeSupportLabel(download))
                    .put("headersAvailable", false).put("segmentsAvailable", false))
                .put("error", download.error ?: JSONObject.NULL).put("speedLimit", download.speedLimitBytesPerSecond ?: JSONObject.NULL)
                .put("referenceSha256", download.referenceSha256 ?: JSONObject.NULL)
        })
        val query = input?.optString("query").orEmpty()
        val selected = input?.optJSONArray("selected")
        val ids = if (selected == null) emptySet() else (0 until selected.length()).map { selected.getString(it) }.toSet()
        val view = LibraryViews.get(context).current.value
        val groups = DownloadGroups.get(context).groups.value
        val filtered = view.cards(records,groups,cards)
        val tabs = downloadTabs(records, filtered, query)
        val active = cards.filter { it.category == DownloadCategory.Active }.mapTo(hashSetOf()) { it.id }
        val selection = downloadSelectionPresentation(records, ids, retry, now, telemetry.filterValues { it.seeding }.keys)
        val bulk = JSONObject().put("action", selection.action).put("ids", JSONArray(selection.ids))
            .put("refresh", selection.refresh).put("top", selection.top)
            .put("completed", selection.completed).put("incomplete", selection.incomplete)
        val running = (0 until downloads.length()).map { downloads.getJSONObject(it) }.filter { it.getString("id") in active }
        val stats = downloadStatusCardValues(records, today, running.sumOf { it.getLong("speed") }, settings.connections)
        val tree = com.espitman.sdm.data.GroupTree(com.espitman.sdm.data.DownloadGroups.get(context).groups.value)
        val byDownloadId = records.associateBy { it.id }
        val defaultLocation = AppRepositories.saveLocation(context).current().displayLabel
        val panelTabs = JSONArray(DownloadCategory.entries.map { category ->
            val idsForTab = tabs.ids.getValue(category)
            val ordered = if (view.sorted) {
                val visible = idsForTab.toSet()
                filtered.map { it.id }.filter { it in visible }
            } else idsForTab
            val layout = groupLayout(ordered, if(view.sorted) emptyList() else groups, records)
            JSONObject().put("headers", JSONObject(layout.banners.mapValues { (_, headers) -> JSONArray(headers.map { h ->
                JSONObject().put("id", h.id).put("name", h.name).put("summary", h.summary).put("ancestors", JSONArray(h.ancestors))
                    .put("progress", h.progress?.let { "$it%" } ?: "—")
            }) })).put("owners", JSONObject(layout.owners.mapValues { JSONArray(it.value) })).put("key", category.label.lowercase()).put("label", category.label)
                .put("count", tabs.counts.getValue(category)).put("ids", JSONArray(layout.ids))
        })
        return JSONObject().put("version", 1).put("appVersion", context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0.1.0")
            .put("license", JSONObject().put("id", SdmLicense.id).put("copyright", SdmLicense.copyright).put("url", SdmLicense.url))
            .put("time", now).put("device", android.os.Build.MODEL)
            .put("networkPolicy", if (settings.wifiOnly) "Wi-Fi only" else "Phone network policy applies")
            .put("customView", view.custom).put("tabs", panelTabs).put("selection", bulk).put("query", query)
            .put("queueIds", JSONArray(orderedDownloads(records, DownloadCategory.Queued)
                .filter { com.espitman.sdm.download.DownloadQueuePolicy.readyToStart(it, now) }.map { it.id }))
            .put("stats", JSONObject().put("active", stats.activeCount).put("remaining", stats.remaining)
                .put("speedLabel", stats.speedValue + " " + stats.speedUnit)
                .put("connections", stats.connections).put("today", stats.downloadedToday))
            .put("saveLocation", defaultLocation)
            .put("groupFolders", JSONArray(com.espitman.sdm.data.savedGroupFolders(context).map {
                JSONObject().put("id", it.first).put("name", it.third)
            }))
            .put("completedIds", JSONArray(records.filter { it.state == DownloadState.COMPLETED }.map { it.id }))
            .put("groupPaths", JSONArray(tree.ordered().map(tree::path)))
            .put("groups", JSONArray(tree.ordered().map { group ->
                val members = tree.members(group).mapNotNull(byDownloadId::get)
                val effective = tree.resolved(group)
                val option = group.parent?.let { tree.folderOption(group, defaultLocation) }
                group.copy(members = group.members.filter(byDownloadId::containsKey)).json()
                    .put("path", tree.path(group)).put("depth", tree.chain(group).size)
                    .put("canCreate", tree.chain(group).size < com.espitman.sdm.data.GROUP_DEPTH)
                    .put("targets", JSONArray((listOf(null) + tree.rows).filter { tree.canMove(group, it) }.map {
                        JSONObject().put("id", it?.id.orEmpty()).put("path", it?.let(tree::path) ?: "Top level")
                    }))
                    .put("folderOptionTitle", option?.first).put("folderOptionPath", option?.second)
                    .put("effectiveFolder", effective.folderLabel.ifBlank { "Default" })
                    .put("effectiveSpeed", com.espitman.sdm.data.speedDraft(effective.speed).ifBlank { "Unlimited" })
                    .put("effectiveSchedule", scheduleSummary(effective.schedule))
                    .put("speedDraft", com.espitman.sdm.data.speedDraft(group.speed))
                    .put("actions", JSONArray(GroupAction.entries.map { action ->
                        JSONObject().put("operation", action.name).put("label", action.label)
                            .put("count", members.count { action.eligible(it, retry) })
                    }))
            }))
            .put("zone", java.time.ZoneId.systemDefault().id).put("downloads", downloads).put("settings", JSONObject()
                .put("adaptiveConnections", settings.adaptiveConnections)
                .put("connections", settings.connections).put("simultaneous", settings.simultaneous)
                .put("wifiOnly", settings.wifiOnly).put("retryCount", settings.retryCount).put("retryDelaySeconds", settings.retryDelaySeconds)
                .put("autoResume", settings.autoResume).put("verifyCopies", settings.verifyCopies).put("allowRoaming", settings.allowRoaming)
                .put("chargingOnly", settings.battery.chargingOnly).put("pauseLow", settings.battery.pauseLow)
                .put("threshold", settings.battery.threshold).put("batteryResume", settings.battery.resume)
                .put("week", JSONArray(WeeklySchedule.week.map { JSONObject().put("id", it.name).put("label", WeeklySchedule.label(it)) }))
                .put("windows", JSONArray(settings.schedules.map { row ->
                    JSONObject().put("id", row.id).put("name", row.name).put("enabled", row.enabled)
                        .put("label", row.dayLabel).put("days", JSONArray(WeeklySchedule.week.filter(row::includes).map { it.name }))
                        .put("start", WeeklySchedule.time(row.start)).put("end", WeeklySchedule.time(row.end))
                }))
                .apply {
                    settings.weeklySchedules?.let { rows ->
                        put("weeklySchedules", JSONArray(rows.map { row ->
                            val key = "schedule.${row.id}."
                            put(key + "enabled", row.enabled).put(key + "start", row.start).put(key + "end", row.end)
                            JSONObject().put("key", key).put("name", row.name).put("days", row.dayLabel)
                        }))
                    }
                }
                .put("dailyBulkScheduleEnabled", settings.dailyBulkScheduleEnabled).put("dailyResumeMinute", settings.dailyResumeMinute).put("dailyPauseMinute", settings.dailyPauseMinute)
                .put("unlimitedSpeed", settings.unlimitedSpeed).put("speedLimitMbps", settings.speedLimitMbps).put("speedLimitWifiOnly", settings.speedLimitWifiOnly).put("theme", settings.theme))
    }
}
