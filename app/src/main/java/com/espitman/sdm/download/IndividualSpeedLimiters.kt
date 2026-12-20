package com.espitman.sdm.download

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
    init {
        scope.launch {
            val policy = downloads.map { values -> values.associate { it.id to Triple(it.speedLimitBytesPerSecond, it.state, it.publication != null) } }
                .distinctUntilChanged()
            val changes = if (groups == null) policy else policy.combine(groups.groups) { limits, _ -> limits }
            changes.collect { limits ->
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
            groups?.limit(id, records.value) ?: records.value.firstOrNull { it.id == id }?.speedLimitBytesPerSecond
        })
    }
}
