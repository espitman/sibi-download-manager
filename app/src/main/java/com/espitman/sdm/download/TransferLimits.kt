package com.espitman.sdm.download

import com.espitman.sdm.storage.ExternalStorageVolume
import com.espitman.sdm.storage.SaveLocationDestinationAllocator
import java.io.*
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal object CopyLanes {
    private val lanes = ConcurrentHashMap<String, Mutex>()

    fun key(tree: String): String = ExternalStorageVolume.removableId(tree)?.lowercase()
        ?: runCatching { URI(tree).authority?.lowercase() }.getOrNull() ?: tree

    suspend fun <T> run(tree: String, work: suspend () -> T): T =
        lanes.computeIfAbsent(key(tree)) { Mutex() }.withLock { work() }
}

/** Shared by every HTTP worker, including segment writers, merges and fresh restarts. */
internal class StagingQuota(private val limit: Long) {
    private val reserved = mutableMapOf<File, Long>()

    @Synchronized fun reserve(directory: File, bytes: Int): Long {
        val existing = directory.listFiles() ?: throw IOException("Temporary storage unavailable")
        val pending = reserved[directory] ?: 0L
        val available = limit - existing.sumOf { it.length() } - pending
        if (available < bytes) throw IOException("Temporary storage limit reached. Finish pending copies and retry.")
        val grant = minOf(available, maxOf(bytes.toLong(), 8L * 1024 * 1024))
        reserved[directory] = pending + grant
        return grant
    }

    @Synchronized fun release(directory: File, bytes: Long) {
        val remaining = (reserved[directory] ?: 0L) - bytes
        if (remaining == 0L) reserved.remove(directory) else reserved[directory] = remaining
    }

    companion object {
        const val OVERSIZED = "File exceeds the 32 GiB temporary storage limit. Choose a local destination."
        const val LIMIT = 32L * 1024 * 1024 * 1024
        val shared = StagingQuota(LIMIT)
    }
}

internal class TransferOutput(
    file: File, append: Boolean = false, private val quota: StagingQuota = StagingQuota.shared,
) : OutputStream() {
    private val directory = file.absoluteFile.parentFile?.takeIf {
        it.name == SaveLocationDestinationAllocator.STAGING_DIRECTORY_NAME
    }
    private val stream = FileOutputStream(file, append)
    private var credit = 0L
    val fd get() = stream.fd

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
    override fun write(b: ByteArray, off: Int, len: Int) {
        if (directory == null || len <= 0) return stream.write(b, off, len)
        if (credit < len) {
            quota.release(directory, credit)
            credit = 0
            credit = quota.reserve(directory, len)
        }
        stream.write(b, off, len)
        credit -= len
        quota.release(directory, len.toLong())
    }
    override fun flush() = stream.flush()
    override fun close() {
        try { stream.close() } finally {
            if (directory != null) quota.release(directory, credit)
            credit = 0
        }
    }
}
