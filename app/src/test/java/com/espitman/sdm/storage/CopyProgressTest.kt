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
