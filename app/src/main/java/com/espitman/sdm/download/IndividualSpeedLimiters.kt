package com.espitman.sdm.download

import com.espitman.sdm.data.SiteProfiles
import com.espitman.sdm.data.matchSite
import com.espitman.sdm.domain.DownloadState
import com.espitman.sdm.domain.Download
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import com.espitman.sdm.data.DownloadGroups
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/** One shared bucket per file, across every connection. Live policy changes wake waiting transfers. */
class IndividualSpeedLimiters(downloads: StateFlow<List<Download>>, scope: CoroutineScope, private val groups: DownloadGroups? = null) {
    private val buckets = ConcurrentHashMap<String, AggregateSpeedLimiter>()
    private val records = downloads
    @Volatile private var siteLimits = emptyMap<String, Long>()
    init {
        scope.launch {
            val policy = downloads.map { values -> values.associate { it.id to listOf(it.speedLimitBytesPerSecond, it.state, it.publication != null, it.url) } }
                .distinctUntilChanged()
            val changes = if (groups == null) policy else policy.combine(groups.groups) { limits, _ -> limits }
            changes.combine(SiteProfiles.rows) { limits, rules -> limits to rules }.collect { (limits, rules) ->
                siteLimits = if (rules.none { it.speedKiB != null }) emptyMap() else {
                    val active = downloads.value.filter { it.publication == null &&
                        (it.state == DownloadState.DOWNLOADING || it.state == DownloadState.CONNECTING) }
                    buildMap {
                        active.groupBy { rules.matchSite(it.url) }.forEach { (site, files) ->
                            site?.speedKiB?.let { cap ->
                                val share = (cap * 1024L / files.size).coerceAtLeast(1)
                                files.forEach { put(it.id, share) }
                            }
                        }
                    }
                }
                val ids = limits.keys
                buckets.entries.forEach { (id, bucket) ->
                    bucket.notifyPolicyChanged()
                    if (id !in ids) buckets.remove(id, bucket)
                }
            }
        }
    }
    fun forDownload(id: String): SpeedLimiter = buckets.computeIfAbsent(id) {
        AggregateSpeedLimiter(effectiveBytesPerSecond = {
            val rows = records.value
            val row = rows.firstOrNull { it.id == id }
            val base = groups?.limit(id, rows) ?: row?.speedLimitBytesPerSecond
            siteLimits[id]?.let { minOf(it, base ?: Long.MAX_VALUE) } ?: base
        })
    }
}
