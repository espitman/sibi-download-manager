package com.espitman.sdm.domain

object PauseQueuedMutation {
    fun apply(
        current: Download,
        nowEpochMillis: Long,
        pauseCause: DownloadPauseCause? = null,
    ): Download? {
        // An explicit Pause all supersedes a temporary battery hold.
        if (pauseCause == null && current.pauseCause == DownloadPauseCause.BATTERY) {
            return current.copy(pauseCause = null, updatedAtEpochMillis = maxOf(nowEpochMillis, current.updatedAtEpochMillis))
        }
        if (current.state != DownloadState.QUEUED) return null
        return DownloadStateMachine.transition(
            current,
            DownloadState.PAUSED,
            maxOf(nowEpochMillis, current.updatedAtEpochMillis),
        ).copy(pauseCause = pauseCause)
    }
}
