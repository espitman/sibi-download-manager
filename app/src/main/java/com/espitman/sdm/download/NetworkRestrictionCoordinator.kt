package com.espitman.sdm.download

import com.espitman.sdm.data.DownloadRepository
import com.espitman.sdm.domain.DownloadPauseCause
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class NetworkRestrictionCoordinator(
    private val repository: DownloadRepository,
    private val wifiOnly: () -> Boolean,
    private val connectivity: () -> ValidatedConnectivity,
    private val allowance: MutableTransferAllowance,
    private val scheduler: DownloadQueueScheduler,
    private val pauseActive: (String) -> Unit,
    private val clock: Clock = Clock.SystemClock,
    private val autoResume: () -> Boolean = { true },
    val batteryBlocked: () -> Boolean = { false },
    private val batteryResume: () -> Boolean = { true },
    private val pauseForBattery: (String) -> Unit = pauseActive,
    private val allowRoaming: () -> Boolean = { false },
) {
    private val mutex = Mutex()

    fun allowsTransfers(): Boolean = !batteryBlocked() && WifiOnlyPolicy.allowsTransfers(wifiOnly(), connectivity(), allowRoaming())

    fun syncAllowanceFromSnapshot() {
        allowance.setAllowed(allowsTransfers())
    }

    suspend fun apply() = mutex.withLock {
        applyLocked()
    }

    private suspend fun applyLocked() {
        val network = connectivity()
        val battery = batteryBlocked()
        val allowed = !battery && WifiOnlyPolicy.allowsTransfers(wifiOnly(), network, allowRoaming())
        allowance.setAllowed(allowed)
        repository.awaitInitialized()
        if (allowed) {
            if (autoResume()) {
                repository.requeueNetworkPolicyPaused(clock.currentTimeMillis())
            }
            if (batteryResume() && repository.downloads.value.any { it.pauseCause == DownloadPauseCause.BATTERY }) {
                repository.requeueBatteryPaused(clock.currentTimeMillis())
            }
            scheduler.schedule()
        } else if (battery || network.isValidated) {
            // A validated but disallowed transport (for example, cellular while Wi-Fi only
            // is enabled) is a policy pause. Losing connectivity alone is not: keep active
            // transfers visible until they fail or the user pauses them explicitly.
            repository.pauseQueuedPreservingOffsets(
                clock.currentTimeMillis(),
                if (battery) DownloadPauseCause.BATTERY else DownloadPauseCause.NETWORK_POLICY,
            )
            val activeIds = repository.schedulingSnapshot()
                .filter { it.state in DownloadQueuePolicy.OCCUPYING_STATES }
                .map { it.id }
            for (id in activeIds) {
                if (battery) pauseForBattery(id) else pauseActive(id)
            }
        }
    }
}

object NetworkRestrictionStartGuard {
    suspend fun blockStartIfDisallowed(
        allowed: Boolean,
        repository: DownloadRepository,
        downloadId: String,
        fileLengthBytes: Long,
        nowEpochMillis: Long,
        cause: DownloadPauseCause = DownloadPauseCause.NETWORK_POLICY,
    ): Boolean {
        if (allowed) return false
        repository.pauseRecordForNetworkPolicy(downloadId, fileLengthBytes, nowEpochMillis, cause)
        return true
    }
}
