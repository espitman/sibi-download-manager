package com.espitman.sdm.torrent

import android.content.Context
import com.espitman.sdm.data.AppRepositories
import com.espitman.sdm.domain.DownloadState
import org.json.JSONArray
import org.json.JSONObject

internal fun canChangeSeed(record: com.espitman.sdm.domain.Download) =
    record.isTorrent && record.state != DownloadState.COMPLETED

internal class TorrentCommands(private val context: Context) {
    private val repository = AppRepositories.downloads(context)

    suspend fun seed(id: String, enabled: Boolean): TorrentSelection {
        val record = repository.get(id) ?: throw IllegalArgumentException("Download no longer exists")
        require(canChangeSeed(record)) { "Seeding cannot be changed for this download" }
        return TorrentStore(context).updateSelection(id) { it.copy(seed = enabled) }
    }

    suspend fun details(id: String): JSONObject {
        val record = repository.get(id) ?: throw IllegalArgumentException("Download no longer exists")
        require(record.isTorrent) { "This is not a torrent download" }
        val store = com.espitman.sdm.torrent.TorrentStore(context)
        val contents = com.espitman.sdm.torrent.TorrentStore.inspect(store.metadata(id))
        val selection = store.selection(id)
        val progress = com.espitman.sdm.torrent.TorrentRuntime.telemetry.value[id]?.fileProgress
            ?: store.progress(id)?.takeIf { it.downloaded == record.downloadedBytes }?.files.orEmpty()
        val info = com.frostwire.jlibtorrent.TorrentInfo(contents.metadata)
        return JSONObject().put("id", id).put("name", contents.name).put("magnet", contents.magnet)
            .put("hash", info.infoHashV1().toHex()).put("total", contents.files.sumOf { it.size })
            .put("selectedCount", selection.selected.size).put("fileCount", contents.files.size)
            .put("canSeed", canChangeSeed(record)).put("seed", selection.seed).put("trackers", JSONArray(info.trackers().take(200).map { it.url() }))
            .put("files", JSONArray(contents.files.map { JSONObject().put("index", it.index).put("path", it.path)
                .put("progress", com.espitman.sdm.ui.torrentFilePercent(record.state,
                    it.index in selection.selected, it.size, progress[it.index]) ?: JSONObject.NULL)
                .put("size", it.size).put("selected", it.index in selection.selected) }))
    }
}
