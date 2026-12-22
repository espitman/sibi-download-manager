package com.espitman.sdm.download

import java.util.concurrent.TimeUnit

/** Compare aggregate goodput over complete batches without changing checkpoint boundaries. */
internal class AdaptiveConnections(limit: Int) {
    private var ceiling = limit.coerceIn(1, SegmentedTransferPolicy.MAX_SEGMENT_COUNT)
    var parallelism = minOf(ceiling, 2)
        private set
    private var previousRate = 0.0
    private var previousWidth = 0

    fun sample(bytes: Long, elapsedNanos: Long) {
        if (bytes <= 0 || elapsedNanos <= 0) return
        val rate = bytes.toDouble() / elapsedNanos
        val width = parallelism
        if (previousWidth in 1 until width && rate < previousRate * 1.05) {
            // No meaningful gain from the probe. Avoid oscillation on a capped link.
            ceiling = previousWidth
            parallelism = ceiling
        } else if (previousWidth == width && rate < previousRate * .8) {
            parallelism = maxOf(1, width / 2)
        } else {
            parallelism = minOf(ceiling, width * 2)
        }
        previousWidth = width
        previousRate = rate
    }
}

/** Per-engine penalties survive a retry but never keep URLs or change retry eligibility. */
internal class ServerLimits {
    private data class Limit(val width: Int, val expires: Long)
    private val hosts = linkedMapOf<String, Limit>()

    @Synchronized fun ceiling(host: String, requested: Int, now: Long): Int {
        val limit = hosts[host]?.takeIf { it.expires > now }?.width ?: requested
        return minOf(requested, limit).coerceAtLeast(1)
    }

    @Synchronized fun throttle(host: String, width: Int, now: Long) {
        if (hosts.size >= 128 && host !in hosts) hosts.remove(hosts.keys.first())
        hosts[host] = Limit(ceiling(host, maxOf(1, width / 2), now), now + TimeUnit.MINUTES.toNanos(5))
    }
}
