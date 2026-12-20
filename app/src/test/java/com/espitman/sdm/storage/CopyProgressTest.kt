package com.espitman.sdm.storage

import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class CopyProgressTest {
    @Test fun reportsWrittenBytesAndClearsOnClose() {
        val data = ByteArray(1024 * 1024) { it.toByte() }
        val output = ByteArrayOutputStream()
        val seen = mutableListOf<Int>()
        CopyProgress.track("usb") { report ->
            copyReportingProgress(data.inputStream(), output, data.size.toLong()) {
                assertEquals(output.size() * 100 / data.size, it)
                report(it)
                seen.add(CopyProgress.percentages.value.getValue("usb"))
            }
        }
        assertArrayEquals(data, output.toByteArray())
        assertEquals(listOf(25, 50, 75, 100), seen)
        assertNull(CopyProgress.percentages.value["usb"])
    }

    @Test fun measuredSpeedExcludesResumedPrefixAndExpiresWhenStalled() {
        var time = 0L
        val meter = CopyMeter { time }
        meter.begin(1000)
        time = 200
        assertNull(meter.sample(1100, 5000))
        time = 1000
        val sample = meter.sample(2000, 5000)!!
        assertEquals(1000L, sample.rate)
        assertEquals("00:03", com.espitman.sdm.ui.copyDetails(sample,40,time).remaining)
        assertEquals("—", com.espitman.sdm.ui.copyDetails(sample,40,5000).speed)
        assertEquals("—", com.espitman.sdm.ui.copyDetails(null,0,time).remaining)
        assertEquals("—", com.espitman.sdm.ui.copyDetails(sample,100,time).remaining)
    }

    @Test fun failedCopyDoesNotClearAnotherDownload() {
        CopyProgress.track("other") { report ->
            report(47)
            assertThrows(IOException::class.java) {
                CopyProgress.track("failed") { throw IOException("Disconnected") }
            }
            assertEquals(47, CopyProgress.percentages.value["other"])
            assertNull(CopyProgress.percentages.value["failed"])
        }
    }
}
