package com.espitman.sdm.torrent

import android.content.Context
import android.util.AtomicFile
import com.espitman.sdm.data.AppRepositories
import com.espitman.sdm.data.DownloadRepository
import com.espitman.sdm.data.settings.SettingsRepository
import com.espitman.sdm.domain.DownloadPauseCause
import com.espitman.sdm.domain.DownloadState
import com.espitman.sdm.domain.ErrorReportSanitizer
import com.frostwire.jlibtorrent.*
import com.frostwire.jlibtorrent.alerts.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max

/** Native state is owned by the process; saved metadata/pieces survive process death. */
data class TorrentTelemetry(val peers: Int = 0, val seeds: Int = 0, val downloadRate: Int = 0,
    val uploadRate: Int = 0, val uploaded: Long = 0, val ratio: Double = 0.0, val seeding: Boolean = false,
    val checking: Boolean = false, val fileProgress: Map<Int, Long> = emptyMap(),
    val peerDetails: List<TorrentPeer> = emptyList(), val trackers: List<TorrentTracker> = emptyList())

data class TorrentPeer(val address: String, val client: String, val downloadRate: Int, val uploadRate: Int, val progress: Float)
data class TorrentTracker(val url: String, val verified: Boolean)

object TorrentRuntime {
    private var session: SessionManager? = null
    private var users = 0
    private var privateUsers = 0
    private val state = MutableStateFlow<Map<String, TorrentTelemetry>>(emptyMap())
    val telemetry: StateFlow<Map<String, TorrentTelemetry>> = state
    @Synchronized internal fun configure(config: TorrentNetwork) {
        session?.applySettings(TorrentSessionSettings.settings(config))
    }
    @Synchronized internal fun acquire(context: Context, privateTorrent: Boolean): SessionManager {
        val manager = session ?: SessionManager().also {
            val settings = TorrentSessionSettings.create(TorrentSessionSettings.network(context))
            if (privateTorrent) TorrentSessionSettings.incoming(false, settings)
            it.start(SessionParams(settings))
            TorrentSessionSettings.applyRateClassToAllPeers(it)
            session = it
        }
        // The shared session owns the global connection and bandwidth budgets.
        if (privateTorrent) {
            if (users > 0 && privateUsers == 0) manager.applySettings(TorrentSessionSettings.incoming(false))
            privateUsers++
        }
        users++
        return manager
    }
    @Synchronized internal fun release(id: String, privateTorrent: Boolean) {
        state.value = state.value - id
        if (privateTorrent && --privateUsers == 0 && users > 1) session?.applySettings(TorrentSessionSettings.incoming(true))
        if (--users == 0) { session?.stop(); session = null }
    }
    @Synchronized internal fun update(id: String, telemetry: TorrentTelemetry) { state.value = state.value + (id to telemetry) }
}

class TorrentTransferEngine(private val context: Context, private val capacity: com.espitman.sdm.storage.StorageCapacityProbe = com.espitman.sdm.storage.AndroidStorageCapacityProbe(context)) {
    suspend fun execute(id: String, repository: DownloadRepository, pauseRequested: () -> Boolean,
        pauseCause: () -> DownloadPauseCause?) = withContext(Dispatchers.IO) {
        val initial = repository.get(id) ?: return@withContext
        val store = TorrentStore(context)
        var manager: SessionManager? = null
        var privateTorrent = false
        var handle: TorrentHandle? = null
        var listener: AlertListener? = null
        val resumeSignal = AtomicReference(CountDownLatch(0))
        val resumeSaved = java.util.concurrent.atomic.AtomicBoolean(true)
        fun checkpoint(flush: Boolean): Boolean {
            // Never let an older alert acknowledge a newer flush request.
            if (!resumeSignal.get().await(5, TimeUnit.SECONDS)) return false
            val signal = CountDownLatch(1)
            resumeSignal.set(signal)
            resumeSaved.set(false)
            if (flush) handle!!.saveResumeData(TorrentHandle.FLUSH_DISK_CACHE) else handle!!.saveResumeData()
            return signal.await(5, TimeUnit.SECONDS) && resumeSaved.get()
        }
        var verified = initial.downloadedBytes
        var verifiedFiles = emptyMap<Int, Long>()
        fun now() = max(System.currentTimeMillis(), initial.updatedAtEpochMillis)
        try {
            repository.transition(id, DownloadState.CONNECTING, now())
            val contents = TorrentStore.inspect(store.metadata(id))
            var selection = store.selection(id)
            var selectedFiles = contents.files.filter { it.index in selection.selected }
            require(selectedFiles.isNotEmpty() && selectedFiles.size == selection.selected.size) { "Torrent selection is unavailable" }
            val directory = File(initial.destinationPath ?: error("Missing torrent folder"))
            require(directory.isDirectory && directory.canWrite()) { "Torrent storage is unavailable" }
            selectedFiles.forEach { TorrentPaths.resolve(directory, it.path) }
            store.updateWorkingDirectory(id, directory)
            val selectedSize = selectedFiles.sumOf { it.size }
            if (initial.totalBytes != selectedSize) repository.resizeTorrent(id, selectedSize)
            val required = (selectedFiles.sumOf { it.size } - initial.downloadedBytes).coerceAtLeast(0L)
            capacity.queryLocalPath(directory).availableBytes?.let { check(it >= required) { "Not enough storage for selected torrent files" } }
            initial.destinationTreeUri?.let { tree -> capacity.queryTree(tree).availableBytes?.let { check(it >= selectedFiles.sumOf { file -> file.size }) { "Not enough storage in the selected folder" } } }
            val info = TorrentInfo(contents.metadata)
            fun filePriorities() = Array(info.numFiles()) { index ->
                when (selection.choice(index)) {
                    "High" -> Priority.SEVEN
                    "Normal" -> Priority.FOUR
                    "Low" -> Priority.NORMAL // jlibtorrent NORMAL is numeric priority 1
                    else -> Priority.IGNORE
                }
            }
            val priorities = filePriorities()
            privateTorrent = info.isPrivate
            val session = TorrentRuntime.acquire(context, privateTorrent).also { manager = it }
            val resumeFile = File(store.directory(id), "resume.data")
            val restrictions = TorrentFlags.DISABLE_DHT.or_(TorrentFlags.DISABLE_PEX).or_(TorrentFlags.DISABLE_LSD)
            val flags = if (info.isPrivate) TorrentFlags.PAUSED.or_(restrictions) else TorrentFlags.PAUSED
            session.download(info, directory, resumeFile.takeIf { it.exists() }, priorities, null, flags)
            withTimeout(15_000) {
                while (handle == null) { handle = session.find(info)?.takeIf { it.isValid }; if (handle == null) delay(100) }
            }
            val torrent = handle!!
            if (info.isPrivate) torrent.setFlags(restrictions)
            fun replaceTrackers() {
                require(!info.isPrivate)
                val entries = selection.policy.trackers?.map { AnnounceEntry(it) } ?: info.trackers()
                torrent.replaceTrackers(entries)
                if (entries.isNotEmpty()) torrent.forceReannounce()
            }
            if (!info.isPrivate && selection.policy.trackers != null) replaceTrackers()
            val hash = torrent.infoHash().toHex()
            listener = object : AlertListener {
                override fun types() = intArrayOf(AlertType.SAVE_RESUME_DATA.swig(), AlertType.SAVE_RESUME_DATA_FAILED.swig())
                override fun alert(alert: Alert<*>) {
                    if (alert !is TorrentAlert<*> || alert.handle().infoHash().toHex() != hash) return
                    try {
                        if (alert is SaveResumeDataAlert) {
                            val atomic = AtomicFile(resumeFile)
                            val output = atomic.startWrite()
                            try { output.write(AddTorrentParams.writeResumeData(alert.params()).bencode()); atomic.finishWrite(output); resumeSaved.set(true) }
                            catch (failure: Exception) { atomic.failWrite(output) }
                        }
                    } finally { resumeSignal.get().countDown() }
                }
            }
            session.addListener(listener)
            torrent.unsetFlags(TorrentFlags.AUTO_MANAGED)
            session.applySettings(SettingsPack().downloadRateLimit(AppRepositories.torrentRateLimit(context)))
            torrent.setUploadLimit(selection.policy.rateKiB * 1024)
            val preview = PreviewSource(torrent, info, directory, contents.files, selection.selected)
            TorrentPreviews.attach(id, preview)
            var playing: Int? = null
            fun applyPlayback() {
                val prioritiesNow = filePriorities()
                val index = playing
                if (index != null) prioritiesNow[index] = Priority.SEVEN
                if (index != null || selection.policy.sequential) {
                    torrent.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
                } else torrent.unsetFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
                torrent.prioritizeFiles(prioritiesNow)
            }
            applyPlayback()
            torrent.resume()
            repository.transition(id, DownloadState.DOWNLOADING, now())
            var checkpointAt = System.currentTimeMillis()
            while (true) {
                currentCoroutineContext().ensureActive()
                if (pauseRequested()) throw CancellationException("Torrent paused")
                val record = repository.get(id) ?: return@withContext
                if (record.state !in setOf(DownloadState.CONNECTING, DownloadState.DOWNLOADING)) return@withContext
                val updated = torrentLock(id).withLock { store.selection(id) }
                if (updated.policy.generation != selection.policy.generation) {
                    val previous = selection
                    selection = updated
                    if (!info.isPrivate && previous.policy.trackers != updated.policy.trackers) replaceTrackers()
                    torrent.setUploadLimit(selection.policy.rateKiB * 1024)
                    selectedFiles = contents.files.filter { it.index in selection.selected }
                    preview.select(selection.selected)
                    playing = preview.active()?.file?.index
                    applyPlayback()
                    delay(100)
                    continue
                }
                if (updated.policy.recheck) {
                    preview.stop()
                    torrent.forceRecheck()
                    store.updateSelection(id) { latest ->
                        if (latest.policy.generation != updated.policy.generation) latest
                        else latest.copy(policy = latest.policy.copy(recheck = false))
                    }
                    delay(500)
                    continue
                }
                val requested = preview.active()?.file?.index
                if (playing != requested) {
                    playing = requested
                    applyPlayback()
                }
                val status = torrent.status(true)
                val error = status.errorCode()
                check(error.value() == 0) { "Torrent error: ${error.message()}" }
                val checking = status.state() in setOf(TorrentStatus.State.CHECKING_FILES, TorrentStatus.State.CHECKING_RESUME_DATA)
                val complete = status.isFinished || status.isSeeding
                val progress = torrent.fileProgress(TorrentHandle.PIECE_GRANULARITY)
                if (!checking) {
                    verifiedFiles = selectedFiles.associate { it.index to progress.getOrElse(it.index) { 0L }.coerceIn(0L, it.size) }
                    verified = verifiedFiles.values.sum()
                    torrentLock(id).withLock {
                        if (store.selection(id).policy.generation == updated.policy.generation) {
                            if (verified < record.downloadedBytes) repository.alignDownloadedBytes(id, verified, now())
                            else if (verified > record.downloadedBytes) repository.updateProgress(id, verified, now())
                        }
                    }
                }
                val uploaded = status.allTimeUpload()
                val seed = updated.seed && !updated.policy.reached(uploaded, verified, status.finishedDuration())
                TorrentRuntime.update(id, TorrentTelemetry(status.numPeers(), status.numSeeds(), status.downloadRate(),
                    status.uploadRate(), uploaded, if (verified > 0) uploaded.toDouble() / verified else 0.0,
                    seeding = complete && seed, checking = checking,
                    fileProgress = selectedFiles.associate { it.index to progress.getOrElse(it.index) { 0L }.coerceIn(0L, it.size) },
                    peerDetails = torrent.peerInfo().take(200).map { TorrentPeer(it.ip(), it.client(), it.downSpeed(), it.upSpeed(), it.progress()) },
                    trackers = torrent.trackers().take(200).map { TorrentTracker(it.url(), it.isVerified) }))
                torrent.setDownloadLimit(com.espitman.sdm.data.DownloadGroups.get(context).limit(id, repository.downloads.value)?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt() ?: 0)
                session.applySettings(SettingsPack().downloadRateLimit(AppRepositories.torrentRateLimit(context)))
                if (complete && !checking && verified == record.totalBytes && !seed) {
                    torrentLock(id).withLock {
                        if (store.selection(id) != updated) return@withLock
                        TorrentPreviews.detach(id)
                        torrent.pause()
                        check(checkpoint(true)) { "Unable to flush torrent files; resume to retry" }
                        val published = TorrentPublisher.publish(context, record, contents, store)
                        repository.updateDestination(id, published, record.destinationTreeUri, record.destinationDisplayLabel, record.fileName, now())
                        repository.transition(id, DownloadState.COMPLETED, now())
                        return@withContext
                    }
                    continue
                }
                if (System.currentTimeMillis() - checkpointAt >= 5_000) {
                    if (!checking) store.saveProgress(id, TorrentProgressCheckpoint(verified, uploaded, verifiedFiles))
                    checkpoint(false); checkpointAt = System.currentTimeMillis()
                }
                delay(500)
            }
        } catch (timeout: TimeoutCancellationException) {
            repository.transition(id, DownloadState.FAILED, now(), "Torrent engine did not start; try again")
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                val record = repository.get(id)
                if (record?.state in setOf(DownloadState.CONNECTING, DownloadState.DOWNLOADING)) {
                    if (record != null && record.totalBytes == verified && TorrentRuntime.telemetry.value[id]?.seeding == true) {
                        try {
                            handle?.pause()
                            check(checkpoint(true)) { "Unable to flush torrent files; resume to retry" }
                            val published = TorrentPublisher.publish(context, record, TorrentStore.inspect(store.metadata(id)), store)
                            repository.updateDestination(id, published, record.destinationTreeUri, record.destinationDisplayLabel, record.fileName, now())
                            repository.transition(id, DownloadState.COMPLETED, now())
                        } catch (failure: Exception) {
                            repository.transition(id, DownloadState.FAILED, now(), ErrorReportSanitizer.sanitize(failure.message ?: "Torrent publication failed"))
                        }
                    } else repository.pauseAtExactOffset(id, verified, now(), pauseCause())
                }
            }
            throw cancelled
        } catch (failure: Exception) {
            val record = repository.get(id)
            if (record?.state in setOf(DownloadState.CONNECTING, DownloadState.DOWNLOADING))
                repository.transition(id, DownloadState.FAILED, now(), ErrorReportSanitizer.sanitize(failure.message ?: "Torrent download failed"))
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                TorrentPreviews.detach(id)
                handle?.let { torrent ->
                    runCatching {
                        torrent.pause()
                        checkpoint(true)
                    }
                    runCatching { manager?.remove(torrent) }
                }
                listener?.let { runCatching { manager?.removeListener(it) } }
                if (verifiedFiles.isNotEmpty()) runCatching { store.saveProgress(id, TorrentProgressCheckpoint(verified,
                    TorrentRuntime.telemetry.value[id]?.uploaded ?: 0L, verifiedFiles)) }
                if (manager != null) TorrentRuntime.release(id, privateTorrent)
                val final = repository.get(id)
                if (final?.state == DownloadState.COMPLETED && com.espitman.sdm.storage.DownloadDestinationRef.isContentUri(final.destinationPath.orEmpty()))
                    runCatching { store.cleanupWorkingFiles(id) }
            }
        }
    }
}
