package com.espitman.sdm.storage

import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal object CopyProgress {
    private val active = MutableStateFlow<Map<String, Int>>(emptyMap())
    val percentages = active.asStateFlow()

    fun track(id: String, write: ((Int) -> Unit) -> Unit) {
        active.update { it + (id to 0) }
        try {
            write { percent -> active.update { it + (id to percent) } }
        } finally {
            active.update { it - id }
        }
    }
}

internal fun copyReportingProgress(input: InputStream, output: OutputStream, size: Long, report: (Int) -> Unit) =
    copyReportingProgress(input, output, size, report, 0L)

internal fun copyReportingProgress(input: InputStream, output: OutputStream, size: Long, report: (Int) -> Unit, offset: Long) {
    val buffer = ByteArray(256 * 1024)
    var written = offset
    var last = 0
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        output.write(buffer, 0, count)
        written += count
        if (size <= 0) continue
        val percent = (written * 100 / size).coerceAtMost(100).toInt()
        if (percent != last) {
            report(percent)
            last = percent
        }
    }
}
