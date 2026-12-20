package com.espitman.sdm.ui

import android.content.Context
import com.espitman.sdm.data.AppRepositories
import com.espitman.sdm.data.settings.SettingsRepository
import com.espitman.sdm.data.settings.automaticRetry
import com.espitman.sdm.domain.*
import com.espitman.sdm.download.DownloadTransferService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class GroupAction(val label: String) {
    PAUSE("Pause"), RESUME("Resume"), RETRY("Retry failed"), REFRESH("Refresh links");

    fun eligible(row: Download, retry: AutomaticRetrySettings): Boolean = when (this) {
        PAUSE -> downloadsSelectionPauseEligible(row.state) || row.state == DownloadState.QUEUED || retry.dueAt(row) != null
        RESUME -> row.state == DownloadState.PAUSED
        RETRY -> row.state == DownloadState.FAILED
        REFRESH -> !row.isTorrent && row.publication == null && row.state != DownloadState.COMPLETED
    }
}

internal data class GroupReport(val accepted: List<String>, val errors: List<String>) {
    val message get() = (listOf("${accepted.size} accepted · ${errors.size} failed") + errors).joinToString("\n")
}

internal suspend fun runEligible(action: GroupAction, rows: List<Download>, retry: AutomaticRetrySettings,
    perform: suspend (Download) -> Unit): GroupReport {
    val accepted = mutableListOf<String>()
    val failed = mutableListOf<String>()
    for (row in rows.filter { action.eligible(it, retry) }) {
        try {
            perform(row)
            accepted += row.id
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed += "${row.fileName} · ${ErrorReportSanitizer.sanitize(e.message ?: "Unavailable", 100)}"
        }
    }
    return GroupReport(accepted, failed)
}

internal suspend fun performGroupAction(context: Context, action: GroupAction, members: List<String>) =
    withContext(Dispatchers.IO) {
        val repo = AppRepositories.downloads(context)
        val rows = repo.schedulingSnapshot().associateBy { it.id }
        val retry = SettingsRepository.get(context).settings.value.automaticRetry()
        val report = runEligible(action, members.mapNotNull(rows::get), retry) { row ->
            val current = repo.get(row.id) ?: error("Download removed")
            check(action.eligible(current, retry)) { "State changed" }
            val now = maxOf(System.currentTimeMillis(), current.updatedAtEpochMillis)
            when (action) {
                GroupAction.REFRESH -> Unit
                GroupAction.PAUSE -> if (current.state == DownloadState.QUEUED) {
                    repo.transition(current.id, DownloadState.PAUSED, now)
                } else DownloadTransferService.pauseTransfer(context, current.id)
                GroupAction.RESUME, GroupAction.RETRY -> {
                    resumeBlockReason(current, now, AppRepositories.networkRestriction(context).allowsTransfers())?.let { error(it) }
                    val result = if (action == GroupAction.RETRY) repo.retryFailed(current.id, false, now)
                        else repo.resumePaused(current.id, now)
                    checkNotNull(result) { "State changed" }
                }
            }
        }
        if (action != GroupAction.REFRESH && report.accepted.isNotEmpty()) AppRepositories.queueScheduler(context).schedule()
        report
    }
