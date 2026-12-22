package com.espitman.sdm.data

import android.database.sqlite.SQLiteDatabase
import com.espitman.sdm.domain.Download
import com.espitman.sdm.domain.DownloadState
import com.espitman.sdm.domain.PublicationPhase
import java.util.Locale

internal enum class TransferStage { QUEUE, CONNECT, RECEIVE, COPY, RETRY, IDLE }

internal fun Download.stage(): TransferStage = when (state) {
    DownloadState.QUEUED -> TransferStage.QUEUE
    DownloadState.CONNECTING -> TransferStage.CONNECT
    DownloadState.DOWNLOADING -> when (publication?.phase) {
        null -> TransferStage.RECEIVE
        PublicationPhase.COPYING -> TransferStage.COPY
        else -> TransferStage.IDLE
    }
    DownloadState.FAILED -> TransferStage.RETRY
    else -> TransferStage.IDLE
}

/** Only numeric counters leave the repository. No identifiers, paths or failure strings. */
internal data class TimingTotals(
    val since: Long, val queue: Long = 0, val connect: Long = 0, val receive: Long = 0,
    val copy: Long = 0, val retry: Long = 0, val retries: Long = 0,
) {
    fun advance(stage: TransferStage, now: Long, automatic: Boolean = false): TimingTotals {
        val elapsed = (now - since).coerceAtLeast(0)
        val next = copy(since = now)
        return when (stage) {
            TransferStage.QUEUE -> next.copy(queue = queue + elapsed)
            TransferStage.CONNECT -> next.copy(connect = connect + elapsed)
            TransferStage.RECEIVE -> next.copy(receive = receive + elapsed)
            TransferStage.COPY -> next.copy(copy = copy + elapsed)
            TransferStage.RETRY -> if (automatic) next.copy(retry = retry + elapsed, retries = retries + 1) else next
            TransferStage.IDLE -> next
        }
    }

    fun report(): String {
        fun seconds(ms: Long) = String.format(Locale.US, "%.2f s", ms / 1000.0)
        return listOf("Queue time" to seconds(queue), "Connecting" to seconds(connect),
            "Receiving" to seconds(receive), "Retry wait" to seconds(retry),
            "Copying" to seconds(copy), "Automatic retries" to retries.toString())
            .joinToString("\n") { (label, value) -> "$label: $value" }
    }
}

internal fun SQLiteDatabase.timings(id: String): TimingTotals? = rawQuery(
    "SELECT since,queued,connecting,receiving,copying,retrying,retries FROM transfer_times WHERE id=?",
    arrayOf(id)
).use { if (!it.moveToFirst()) null else TimingTotals(it.getLong(0), it.getLong(1), it.getLong(2),
    it.getLong(3), it.getLong(4), it.getLong(5), it.getLong(6)) }

internal fun SQLiteDatabase.recordStage(old: Download, next: Download, now: Long) {
    if (old.stage() == next.stage()) return
    val current = timings(old.id) ?: TimingTotals(if (old.state == DownloadState.QUEUED) old.createdAtEpochMillis else now)
    val t = current.advance(old.stage(), now, next.automaticRetryCount > old.automaticRetryCount)
    execSQL("INSERT OR REPLACE INTO transfer_times(id,since,queued,connecting,receiving,copying,retrying,retries) VALUES(?,?,?,?,?,?,?,?)",
        arrayOf(old.id, t.since, t.queue, t.connect, t.receive, t.copy, t.retry, t.retries))
}
