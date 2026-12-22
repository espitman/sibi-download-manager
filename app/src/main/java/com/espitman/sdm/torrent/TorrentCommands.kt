package com.espitman.sdm.torrent

import android.content.Context
import com.espitman.sdm.data.AppRepositories
import com.espitman.sdm.domain.DownloadState
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

internal fun canChangeSeed(record: com.espitman.sdm.domain.Download) =
    record.isTorrent && record.state != DownloadState.COMPLETED

// Serialize edits with publication so the file list cannot change during a copy.
private val torrentLocks = Array(64) { kotlinx.coroutines.sync.Mutex() }
internal fun torrentLock(id: String) = torrentLocks[id.hashCode() and 63]

internal class TorrentCommands(private val context: Context,
    private val repository: com.espitman.sdm.data.DownloadRepository = AppRepositories.downloads(context)) {

    suspend fun seed(id: String, enabled: Boolean): TorrentSelection = torrentLock(id).withLock {
        val record = repository.get(id) ?: throw IllegalArgumentException("Download no longer exists")
        require(canChangeSeed(record)) { "Seeding cannot be changed for this download" }
        return TorrentStore(context).updateSelection(id) { it.copy(seed = enabled) }
    }

    fun controls(selection: TorrentSelection, contents: TorrentContents): JSONArray {
        val info = com.frostwire.jlibtorrent.TorrentInfo(contents.metadata)
        val trackers = if (info.isPrivate) null else selection.policy.trackers ?: info.trackers().map { it.url() }
        return selection.fields(contents.files, trackers, TorrentSessionSettings.network(context))
    }

    suspend fun configure(id: String, draft: JSONObject): TorrentSelection = torrentLock(id).withLock {
        val record = requireNotNull(repository.get(id))
        require(canChangeSeed(record)) { "Torrent is no longer editable" }
        val store = TorrentStore(context)
        val contents = TorrentStore.inspect(store.metadata(id))
        val before = store.selection(id)
        require(before.policy.generation == draft.getLong("generation")) { "Torrent changed. Reopen settings." }
        val changed = before.editFiles(contents.files, draft)
        val info = com.frostwire.jlibtorrent.TorrentInfo(contents.metadata)
        val network = TorrentNetwork.parse(draft)
        val original = info.trackers().map { it.url() }
        val raw = draft.optString("trackers")
        val trackers = when {
            info.isPrivate -> { require(!draft.has("trackers")) { "Private trackers cannot be changed" }; null }
            raw == original.joinToString("\n") -> null
            else -> trackerList(raw)
        }
        val next = changed.copy(seed = draft.optBoolean("seed", before.seed), policy = changed.policy.limits(draft).copy(trackers = trackers,
            sequential = draft.getString("sequential") == "On",
            recheck = draft.getString("check") == "Yes"))
        val selected = contents.files.filter { it.index in next.selected }
        if (next.selected != before.selected) {
            require(before.published.isEmpty() && before.rootDocument == null) { "Files are being saved" }
            val folder = java.io.File(requireNotNull(record.destinationPath))
            selected.forEach { TorrentPaths.resolve(folder, it.path) }
            val extra = selected.filterNot { it.index in before.selected }.sumOf { it.size }
            val capacity = AppRepositories.storageCapacityProbe(context)
            capacity.queryLocalPath(folder).availableBytes?.let { require(it >= extra) { "Not enough storage" } }
            record.destinationTreeUri?.let { tree ->
                capacity.queryTree(tree).availableBytes?.let { require(it >= selected.sumOf { file -> file.size }) { "Not enough destination storage" } }
            }
        }
        val saved = store.updateSelection(id) { latest ->
            require(latest == before) { "Torrent changed. Reopen settings." }
            next
        }
        try {
            if (network != TorrentSessionSettings.network(context)) TorrentSessionSettings.save(context, network)
            if (saved.selected != before.selected) repository.resizeTorrent(id, selected.sumOf { it.size })
        } catch (failure: Exception) {
            store.updateSelection(id) { if (it == saved) before else it }
            throw failure
        }
        return saved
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
            .put("generation", selection.policy.generation)
            .put("controls", if (canChangeSeed(record)) controls(selection, contents) else JSONArray())
            .put("hash", info.infoHashV1()?.toHex() ?: info.infoHashV2().toHex()).put("total", contents.files.sumOf { it.size })
            .put("selectedCount", selection.selected.size).put("fileCount", contents.files.size)
            .put("canSeed", canChangeSeed(record)).put("seed", selection.seed).put("trackers", JSONArray(selection.policy.trackers ?: info.trackers().take(200).map { it.url() }))
            .put("files", JSONArray(contents.files.map { JSONObject().put("index", it.index).put("path", it.path)
                .put("progress", com.espitman.sdm.ui.torrentFilePercent(record.state,
                    it.index in selection.selected, it.size, progress[it.index]) ?: JSONObject.NULL)
                .put("preview", if (it.index in selection.selected && record.state == DownloadState.DOWNLOADING) previewMime(it.path) else null)
                .put("size", it.size).put("selected", it.index in selection.selected) }))
    }
}
