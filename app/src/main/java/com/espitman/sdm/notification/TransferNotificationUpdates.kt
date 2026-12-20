package com.espitman.sdm.notification

/** Repository events and the one-second timer share this gate under the notification lock. */
internal class TransferNotificationUpdates {
    private var posted: TransferNotificationAggregate? = null
    private var postedAt = 0L

    fun shouldPost(next: TransferNotificationAggregate, nowMs: Long, force: Boolean = false): Boolean {
        val last = posted
        if (!force && last != null) {
            if (last == next) return false
            val sameState = last.activeCount == next.activeCount &&
                last.queuedCount == next.queuedCount && last.pausedCount == next.pausedCount &&
                last.progress.indeterminate == next.progress.indeterminate
            if (sameState && nowMs - postedAt < 1_000L && next.progress.percent != 100) return false
        }
        posted = next
        postedAt = nowMs
        return true
    }
}
