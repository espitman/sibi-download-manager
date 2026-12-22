package com.espitman.sdm.data

import android.content.Context
import com.espitman.sdm.data.settings.SettingsRepository
import com.espitman.sdm.network.BrowserRequestContextRegistry
import com.espitman.sdm.domain.DownloadPauseCause
import com.espitman.sdm.download.AggregateSpeedLimiter
import com.espitman.sdm.download.AndroidValidatedConnectivityMonitor
import com.espitman.sdm.download.Clock
import com.espitman.sdm.download.DownloadInterruptionRecovery
import com.espitman.sdm.download.DownloadInterruptionTrigger
import com.espitman.sdm.download.DownloadPartFile
import com.espitman.sdm.download.DownloadQueueScheduler
import com.espitman.sdm.download.DownloadScheduleCoordinator
import com.espitman.sdm.download.DownloadRecoveryOnceGate
import com.espitman.sdm.download.DownloadSubmissionCoordinator
import com.espitman.sdm.download.DownloadTransferEngine
import com.espitman.sdm.download.DownloadTransferService
import com.espitman.sdm.download.MutableTransferAllowance
import com.espitman.sdm.download.NetworkRestrictionCoordinator
import com.espitman.sdm.download.SpeedLimitPolicy
import com.espitman.sdm.network.DownloadMetadataRetriever
import com.espitman.sdm.network.HttpDownloadMetadataRetriever
import com.espitman.sdm.storage.AndroidStorageCapacityProbe
import com.espitman.sdm.storage.AppSpecificDownloadsDirectory
import com.espitman.sdm.storage.DocumentsContractTreeAccess
import com.espitman.sdm.storage.DownloadDestinationRef
import com.espitman.sdm.storage.PersistableTreeUriGrants
import com.espitman.sdm.storage.SafDownloadDestinationPublisher
import com.espitman.sdm.storage.SaveLocationCoordinator
import com.espitman.sdm.storage.SaveLocationDestinationAllocator
import com.espitman.sdm.storage.SaveLocationStorageCapacity
import com.espitman.sdm.storage.SaveLocationStore
import com.espitman.sdm.storage.StorageCapacityProbe
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import com.espitman.sdm.data.settings.automaticRetry

/** Application-owned dependencies; never retain an Activity. */
object AppRepositories {
    @Volatile private var retryCoordinator: com.espitman.sdm.download.AutomaticRetryCoordinator? = null
    @Volatile private var retryCollectorStarted = false

    fun automaticRetry(context: Context): com.espitman.sdm.download.AutomaticRetryCoordinator {
        ensureNetworkRestriction(context)
        return retryCoordinator!!
    }
    @Volatile private var downloadRepository: DownloadRepository? = null
    @Volatile private var metadataRetriever: DownloadMetadataRetriever? = null
    @Volatile private var transferEngine: DownloadTransferEngine? = null
    @Volatile private var speedLimiter: AggregateSpeedLimiter? = null
    @Volatile private var queueScheduler: DownloadQueueScheduler? = null
    @Volatile private var scheduleCoordinator: DownloadScheduleCoordinator? = null
    @Volatile private var scheduleCollectorStarted = false
    @Volatile private var transferAllowance: MutableTransferAllowance? = null
    @Volatile private var networkRestriction: NetworkRestrictionCoordinator? = null
    @Volatile private var connectivityMonitor: AndroidValidatedConnectivityMonitor? = null
    @Volatile private var restrictionCollectorStarted = false
    @Volatile private var speedLimitCollectorStarted = false
    private val restrictionScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var submissionCoordinator: DownloadSubmissionCoordinator? = null
    @Volatile private var saveLocationCoordinator: SaveLocationCoordinator? = null
    @Volatile private var storageCapacityProbe: StorageCapacityProbe? = null
    @Volatile private var saveLocationStorageCapacity: SaveLocationStorageCapacity? = null

    fun downloads(context: Context): DownloadRepository {
        SiteProfiles.init(context)
        BrowserRequestContextRegistry.initialize(context)
        return downloadRepository ?: synchronized(this) {
            downloadRepository ?: SqliteDownloadRepository(context.applicationContext).also { downloadRepository = it }
        }
    }

    fun metadataRetriever(): DownloadMetadataRetriever = metadataRetriever ?: synchronized(this) {
        metadataRetriever ?: HttpDownloadMetadataRetriever().also { metadataRetriever = it }
    }

    fun saveLocation(context: Context): SaveLocationCoordinator = saveLocationCoordinator ?: synchronized(this) {
        saveLocationCoordinator ?: run {
            val appContext = context.applicationContext
            SaveLocationCoordinator(
                store = SaveLocationStore.get(appContext),
                grants = PersistableTreeUriGrants(appContext.contentResolver),
                trees = DocumentsContractTreeAccess(appContext.contentResolver),
            ).also { saveLocationCoordinator = it }
        }
    }

    fun storageCapacityProbe(context: Context): StorageCapacityProbe = storageCapacityProbe ?: synchronized(this) {
        storageCapacityProbe ?: AndroidStorageCapacityProbe(context.applicationContext).also {
            storageCapacityProbe = it
        }
    }

    fun storageCapacity(context: Context): SaveLocationStorageCapacity = saveLocationStorageCapacity ?: synchronized(this) {
        saveLocationStorageCapacity ?: run {
            val appContext = context.applicationContext
            SaveLocationStorageCapacity(
                currentLocation = { saveLocation(appContext).current() },
                appSpecificDirectory = { AppSpecificDownloadsDirectory.from(appContext) },
                probe = storageCapacityProbe(appContext),
            ).also { saveLocationStorageCapacity = it }
        }
    }

    fun transferEngine(context: Context): DownloadTransferEngine {
        transferEngine?.let { return it }
        val limiter = speedLimiter(context)
        synchronized(this) {
            transferEngine?.let { return it }
            val appContext = context.applicationContext
            val individual = com.espitman.sdm.download.IndividualSpeedLimiters(downloads(appContext).downloads, restrictionScope, DownloadGroups.get(appContext))
            return DownloadTransferEngine(
                destinationPublisher = SafDownloadDestinationPublisher(
                    trees = DocumentsContractTreeAccess(appContext.contentResolver) {
                        SettingsRepository.get(appContext).settings.value.verifyCopies
                    },
                    coordinator = saveLocation(appContext),
                    appSpecificDirectory = { AppSpecificDownloadsDirectory.from(appContext) },
                ),
                usbIssue = com.espitman.sdm.storage.UsbDestination.android(appContext)::issue,
                storageCapacity = storageCapacityProbe(appContext),
                speedLimiter = limiter,
                individualSpeedLimiter = individual::forDownload,
                adaptiveConnections = { SettingsRepository.get(appContext).settings.value.adaptiveConnections },
                segmentCount = { SettingsRepository.get(appContext).settings.value.connections },
                requestContext = BrowserRequestContextRegistry::get,
                networkUnavailable = { isNetworkOffline(appContext) },
                // Retain every verified range for manual, policy and link-refresh pauses.
                preserveSegmentsOnPause = { true },
            ).also { transferEngine = it }
        }
    }

    fun speedLimiter(context: Context): AggregateSpeedLimiter {
        speedLimiter?.let { return it }
        synchronized(this) {
            return speedLimiterLocked(context.applicationContext)
        }
    }

    suspend fun recoverInterruptedDownloads(
        context: Context,
        trigger: DownloadInterruptionTrigger,
        gate: DownloadRecoveryOnceGate = DownloadRecoveryOnceGate.shared,
        clock: Clock = Clock.SystemClock,
    ) {
        gate.runOnce {
            DownloadInterruptionRecovery.recover(
                repository = downloads(context),
                clock = clock,
                trigger = trigger,
                autoResume = SettingsRepository.get(context).settings.value.autoResume,
            )
        }
        networkRestriction(context).apply()
    }

    fun transferAllowance(context: Context): MutableTransferAllowance {
        ensureNetworkRestriction(context)
        return transferAllowance!!
    }

    fun isNetworkOffline(context: Context): Boolean {
        ensureNetworkRestriction(context)
        return connectivityMonitor?.current()?.isValidated != true
    }

    fun networkRestriction(context: Context): NetworkRestrictionCoordinator {
        ensureNetworkRestriction(context)
        return networkRestriction!!
    }

    fun queueScheduler(context: Context): DownloadQueueScheduler {
        ensureNetworkRestriction(context)
        return queueScheduler!!
    }

    fun scheduleCoordinator(context: Context): DownloadScheduleCoordinator {
        ensureNetworkRestriction(context)
        return scheduleCoordinator!!
    }

    private fun ensureNetworkRestriction(context: Context) {
        if (networkRestriction != null && queueScheduler != null && restrictionCollectorStarted) return
        synchronized(this) {
            val appContext = context.applicationContext
            val allowance = transferAllowance ?: MutableTransferAllowance(initiallyAllowed = false)
                .also { transferAllowance = it }
            if (queueScheduler == null) {
                queueScheduler = DownloadQueueScheduler(
                    repository = downloads(appContext),
                    groups = DownloadGroups.get(appContext),
                    concurrentLimit = {
                        SettingsRepository.get(appContext).settings.value.simultaneous
                    },
                    starter = { download ->
                        val destination = download.destinationPath
                            ?: throw IllegalStateException("Download ${download.id} is missing a destination")
                        if (DownloadDestinationRef.isContentUri(destination)) {
                            throw IllegalStateException("Download ${download.id} is missing a local destination")
                        }
                        DownloadTransferService.startTransfer(
                            appContext,
                            download.id,
                            DownloadPartFile.forDestination(File(destination)).absolutePath,
                        )
                    },
                    retryPending = { SettingsRepository.get(appContext).settings.value.automaticRetry().dueAt(it) != null },
                    transferAllowance = allowance,
                )
            }
            queueScheduler!!.folderMutationBlocked = com.espitman.sdm.storage.FolderRenameCoordinator.isPending(appContext)
            if (scheduleCoordinator == null) {
                scheduleCoordinator = DownloadScheduleCoordinator(
                    context = appContext,
                    repository = downloads(appContext),
                    scheduler = queueScheduler!!,
                    pauseActive = { id ->
                        DownloadTransferService.pauseTransfer(appContext, id, DownloadPauseCause.SCHEDULE)
                    },
                )
            }
            if (!scheduleCollectorStarted) {
                scheduleCollectorStarted = true
                val coordinator = scheduleCoordinator!!
                restrictionScope.launch {
                    downloads(appContext).downloads
                        .map { records -> records.map { it.id to (it.state to it.schedule) } }
                        .distinctUntilChanged()
                        .collect { coordinator.apply() }
                }
            }
            if (connectivityMonitor == null) {
                connectivityMonitor = AndroidValidatedConnectivityMonitor(appContext)
            }
            speedLimiterLocked(appContext)
            if (restrictionCollectorStarted) return
            val settingsFlow = SettingsRepository.get(appContext).settings
            val battery = com.espitman.sdm.download.BatteryMonitor(appContext, settingsFlow.value.battery)
            if (networkRestriction == null) {
                val monitor = connectivityMonitor!!
                networkRestriction = NetworkRestrictionCoordinator(
                    repository = downloads(appContext),
                    wifiOnly = { settingsFlow.value.wifiOnly },
                    allowRoaming = { settingsFlow.value.allowRoaming },
                    connectivity = { monitor.current() },
                    allowance = allowance,
                    scheduler = queueScheduler!!,
                    pauseActive = { id ->
                        DownloadTransferService.pauseTransfer(
                            appContext,
                            id,
                            DownloadPauseCause.NETWORK_POLICY,
                        )
                    },
                    autoResume = { settingsFlow.value.autoResume },
                    batteryBlocked = { battery.blocked.value },
                    batteryResume = { settingsFlow.value.battery.resume },
                    pauseForBattery = { id ->
                        DownloadTransferService.pauseTransfer(appContext, id, DownloadPauseCause.BATTERY)
                    },
                ).also { it.syncAllowanceFromSnapshot() }
            }
            if (retryCoordinator == null) {
                retryCoordinator = com.espitman.sdm.download.AutomaticRetryCoordinator(
                    repository = downloads(appContext),
                    settings = { SettingsRepository.get(appContext).settings.value.automaticRetry() },
                    scheduler = { queueScheduler!!.schedule() },
                    allowed = { networkRestriction!!.allowsTransfers() },
                    blocked = { com.espitman.sdm.storage.FolderRenameCoordinator.isPending(appContext) },
                    arm = { com.espitman.sdm.download.armRetryTick(appContext, it) },
                )
            }
            if (!retryCollectorStarted) {
                retryCollectorStarted = true
                val coordinator = retryCoordinator!!
                restrictionScope.launch {
                    SiteProfiles.rows.map { rows -> rows.map { Triple(it.domain, it.subdomains, it.slots) } }
                        .distinctUntilChanged().drop(1).collect { queueScheduler!!.schedule() }
                }
                restrictionScope.launch {
                    combine(
                        downloads(appContext).downloads.map { rows -> rows.filter { it.state == com.espitman.sdm.domain.DownloadState.FAILED } }.distinctUntilChanged(),
                        SettingsRepository.get(appContext).settings.map { Triple(it.automaticRetry(), it.wifiOnly, it.allowRoaming) }.distinctUntilChanged(),
                        connectivityMonitor!!.connectivity, SiteProfiles.rows, battery.blocked,
                    ) { _, _, _, _, _ -> Unit }.collectLatest {
                        while (true) {
                            val next = coordinator.apply() ?: break
                            delay((next - System.currentTimeMillis()).coerceAtLeast(100L))
                        }
                    }
                }
            }
            if (!restrictionCollectorStarted) {
                restrictionCollectorStarted = true
                val monitor = connectivityMonitor!!
                val coordinator = networkRestriction!!
                restrictionScope.launch {
                    combine(
                        downloads(appContext).downloads
                            .map { records -> records.map { it.id to it.state } }
                            .distinctUntilChanged(),
                        settingsFlow.map { Triple(it.wifiOnly to it.allowRoaming, it.autoResume, it.battery) }.distinctUntilChanged(),
                        monitor.connectivity,
                        battery.blocked,
                    ) { _, policy, _, _ -> policy.third }
                        .collect { rules ->
                            battery.update(rules)
                            coordinator.apply()
                        }
                }
            }
        }
    }

    private fun effectiveRate(context: Context): Long? {
        val settings = SettingsRepository.get(context).settings.value
        // Called for every buffer. Default-network callbacks also wake the limiter on transport changes.
        return SpeedLimitPolicy.effectiveBytesPerSecond(settings.unlimitedSpeed, settings.speedLimitMbps,
            settings.speedLimitWifiOnly, connectivityMonitor?.connectivity?.value?.transport ?: com.espitman.sdm.download.ValidatedTransport.NONE)
    }

    fun torrentRateLimit(context: Context): Int {
        val cap = effectiveRate(context) ?: return 0
        val active = downloadRepository?.downloads?.value.orEmpty().filter {
            it.state in setOf(com.espitman.sdm.domain.DownloadState.CONNECTING, com.espitman.sdm.domain.DownloadState.DOWNLOADING)
        }
        val torrents = active.count { it.isTorrent }.coerceAtLeast(1)
        return (cap * torrents / active.size.coerceAtLeast(torrents)).coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
    }

    private fun speedLimiterLocked(appContext: Context): AggregateSpeedLimiter {
        speedLimiter?.let { return it }
        if (connectivityMonitor == null) {
            connectivityMonitor = AndroidValidatedConnectivityMonitor(appContext)
        }
        val monitor = connectivityMonitor!!
        val limiter = AggregateSpeedLimiter(
            effectiveBytesPerSecond = {
                val cap = effectiveRate(appContext)
                val active = downloadRepository?.downloads?.value.orEmpty().filter {
                    it.state in setOf(com.espitman.sdm.domain.DownloadState.CONNECTING, com.espitman.sdm.domain.DownloadState.DOWNLOADING)
                }
                val torrents = active.count { it.isTorrent }
                if (cap == null || torrents == 0) cap else
                    (cap * (active.size - torrents).coerceAtLeast(1) / active.size.coerceAtLeast(1)).coerceAtLeast(1)
            },
        )
        speedLimiter = limiter
        if (!speedLimitCollectorStarted) {
            speedLimitCollectorStarted = true
            restrictionScope.launch {
                combine(
                    SettingsRepository.get(appContext).settings
                        .map { settings ->
                            Triple(
                                settings.unlimitedSpeed,
                                settings.speedLimitMbps,
                                settings.speedLimitWifiOnly,
                            )
                        }
                        .distinctUntilChanged(),
                    monitor.connectivity
                        .map { it.transport }
                        .distinctUntilChanged(),
                ) { _, _ -> }
                    .collect { limiter.notifyPolicyChanged() }
            }
        }
        return limiter
    }

    fun archiveCoordinator(context: Context) = LinkArchiveCoordinator(
        downloads(context), destinationAllocator(context), metadataRetriever(), queueScheduler(context),
        com.espitman.sdm.torrent.TorrentStore(context.applicationContext))

    fun destinationAllocator(context: Context): com.espitman.sdm.storage.DestinationAllocator {
        val app = context.applicationContext
        val directory = { AppSpecificDownloadsDirectory.from(app) }
        val trees = DocumentsContractTreeAccess(app.contentResolver)
        val fallback = SaveLocationDestinationAllocator(saveLocation(app), directory, trees)
        val store = com.espitman.sdm.storage.CategoryFolderStore.get(app)
        return com.espitman.sdm.storage.CategoryDestinationAllocator(
            { store.settings.value }, fallback, directory, PersistableTreeUriGrants(app.contentResolver), trees,
            store::markUnavailable, store::markAvailable)
    }

    fun submissionCoordinator(context: Context): DownloadSubmissionCoordinator = submissionCoordinator ?: synchronized(this) {
        submissionCoordinator ?: run {
            val appContext = context.applicationContext
            val repo = downloads(appContext)
            val retriever = metadataRetriever()
            val directoryProvider = { AppSpecificDownloadsDirectory.from(appContext) }
            DownloadSubmissionCoordinator(
                groupFolder = { uri, label, path -> com.espitman.sdm.storage.groupAllocator(appContext, uri, label, path) },
                groups = DownloadGroups.get(appContext),
                metadataRetriever = retriever,
                repository = repo,
                directoryProvider = directoryProvider,
                queueScheduler = queueScheduler(appContext),
                destinationAllocator = destinationAllocator(appContext),
            ).also { submissionCoordinator = it }
        }
    }
}
