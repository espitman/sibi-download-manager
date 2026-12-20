package com.espitman.sdm.storage

import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal data class CopySample(val written: Long, val total: Long, val rate: Long, val at: Long)

internal class CopyMeter(private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private var start = 0L
    private var origin = 0L
    fun begin(offset: Long) {
        start = now()
        origin = offset
    }
    fun sample(written: Long, total: Long): CopySample? {
        val time = now()
        val elapsed = time - start
        if (elapsed < 500 || written <= origin || written >= total) return null
        val rate = ((written - origin).toDouble() * 1000 / elapsed).toLong()
        begin(written)
        return CopySample(written, total, rate, time)
    }
}

private class CopyReporter(val id: String, val percent: (Int) -> Unit) : (Int) -> Unit by percent {
    val meter = CopyMeter()
}

internal object CopyProgress {
    private val samples = MutableStateFlow<Map<String, CopySample>>(emptyMap())
    val measurements = samples.asStateFlow()
    fun record(id: String, sample: CopySample) { samples.update { it + (id to sample) } }

    private val active = MutableStateFlow<Map<String, Int>>(emptyMap())
    val percentages = active.asStateFlow()

    fun track(id: String, write: ((Int) -> Unit) -> Unit) {
        active.update { it + (id to 0) }
        try {
            write(CopyReporter(id) { percent -> active.update { it + (id to percent) } })
        } finally {
            samples.update { it - id }
            active.update { it - id }
        }
    }
}

internal fun copyReportingProgress(input: InputStream, output: OutputStream, size: Long, report: (Int) -> Unit) =
    copyReportingProgress(input, output, size, report, 0L)

internal fun copyReportingProgress(input: InputStream, output: OutputStream, size: Long, report: (Int) -> Unit, offset: Long) {
    val buffer = ByteArray(256 * 1024)
    val reporter = report as? CopyReporter
    reporter?.meter?.begin(offset)
    var written = offset
    var last = 0
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        output.write(buffer, 0, count)
        written += count
        reporter?.meter?.sample(written, size)?.let { CopyProgress.record(reporter.id, it) }
        if (size <= 0) continue
        val percent = (written * 100 / size).coerceAtMost(100).toInt()
        if (percent != last) {
            report(percent)
            last = percent
        }
    }
}
