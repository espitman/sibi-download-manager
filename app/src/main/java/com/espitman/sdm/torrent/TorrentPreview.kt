package com.espitman.sdm.torrent

import com.frostwire.jlibtorrent.TorrentHandle
import com.frostwire.jlibtorrent.TorrentInfo
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap

internal fun previewMime(path: String) = when (path.substringAfterLast('.').lowercase()) {
    "mp4", "m4v" -> "video/mp4"
    "webm" -> "video/webm"
    "mkv" -> "video/x-matroska"
    "mp3" -> "audio/mpeg"
    "m4a" -> "audio/mp4"
    "ogg" -> "audio/ogg"
    else -> null
}

internal fun verifiedReadSize(position: Long, length: Long, offset: Long, pieceSize: Int, requested: Int): Int {
    if (position !in 0 until length) return -1
    return minOf(length - position, pieceSize - (offset + position) % pieceSize, requested.toLong()).toInt()
}

/** One transient playback request per transfer. Never persist a player's priority override. */
internal object TorrentPreviews {
    private val sources = ConcurrentHashMap<String, PreviewSource>()
    fun attach(id: String, source: PreviewSource) { sources[id] = source }
    fun detach(id: String) { sources.remove(id)?.stop() }
    fun source(id: String) = requireNotNull(sources[id]) { "Start the torrent to preview it" }
}

internal class PreviewSource(private val handle: TorrentHandle, private val info: TorrentInfo,
                            private val root: File, private val files: List<TorrentFile>, selected: Set<Int>) {
    private var allowed = selected
    private var playback: Playback? = null
    private var touched = 0L
    @Synchronized fun select(indices: Set<Int>) {
        allowed = indices
        if (playback?.file?.index !in indices) stop()
    }
    @Synchronized fun stop() { playback = null }
    @Synchronized fun active(): Playback? {
        if (System.nanoTime() - touched > 60_000_000_000L) stop()
        return playback
    }
    @Synchronized fun start(index: Int, owner: String): Playback {
        val file = requireNotNull(files.find { it.index == index && index in allowed })
        require(previewMime(file.path) != null && file.size > 0) { "Unsupported media file" }
        require(active() == null || playback?.owner == owner) { "Preview already in use" }
        touched = System.nanoTime()
        return Playback(this, file, owner, info.files().fileOffset(index), info.pieceLength()).also { playback = it }
    }
    @Synchronized fun get(owner: String, token: String): Playback =
        requireNotNull(active()?.takeIf { it.owner == owner && it.token == token }) { "Preview closed" }
    @Synchronized fun close(owner: String, token: String) {
        if (playback?.owner == owner && playback?.token == token) stop()
    }
    @Synchronized fun ready(request: Playback, piece: Int): File? {
        if (active() !== request) throw IOException("Preview closed")
        touched = System.nanoTime()
        if (!handle.isValid || !handle.havePiece(piece)) return null
        return TorrentPaths.resolve(root, request.file.path).takeIf { it.isFile }
    }
}

internal class Playback(private val source: PreviewSource, val file: TorrentFile, val owner: String,
                        private val offset: Long, private val pieceSize: Int) : java.io.Closeable {
    val token = java.util.UUID.randomUUID().toString()
    override fun close() = source.close(owner, token)
    fun read(position: Long, bytes: ByteArray, start: Int, length: Int): Int {
        val count = verifiedReadSize(position, file.size, offset, pieceSize, length)
        if (count <= 0) return count
        val piece = ((offset + position) / pieceSize).toInt()
        repeat(150) {
            val path = source.ready(this, piece)
            if (path != null && path.length() >= position + count) {
                RandomAccessFile(path, "r").use { it.seek(position); it.readFully(bytes, start, count) }
                if (source.ready(this, piece) != null) return count
            }
            Thread.sleep(100)
        }
        throw IOException("Waiting for verified data")
    }
}
