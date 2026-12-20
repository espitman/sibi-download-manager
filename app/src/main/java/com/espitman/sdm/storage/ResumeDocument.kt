package com.espitman.sdm.storage

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.*

/** Return false before writing if the provider cannot seek or any prefix byte differs. */
internal fun resumeDocument(resolver: ContentResolver, uri: String, source: File, report: (Int) -> Unit): Boolean {
    val parsed = Uri.parse(uri)
    val offset = try {
        resolver.openFileDescriptor(parsed, "r")?.use { it.statSize } ?: return false
    } catch (_: FileNotFoundException) { return false }
    if (offset <= 0 || offset >= source.length()) return false
    source.inputStream().use { local ->
        val matches = resolver.openInputStream(parsed)?.use { prefixMatches(local, it, offset) } ?: false
        if (!matches) return false
        val descriptor = try {
            resolver.openFileDescriptor(parsed, "rw")
        } catch (_: IOException) { null } catch (_: UnsupportedOperationException) { null } ?: return false
        ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use { output ->
            val seekable = try {
                output.channel.size() == offset && output.channel.position(offset).position() == offset
            } catch (_: IOException) { false }
            if (!seekable) return false
            copyReportingProgress(local, output, source.length(), report, offset)
        }
    }
    return true
}

internal fun prefixMatches(local: InputStream, remote: InputStream, length: Long): Boolean {
    val a = DataInputStream(local)
    val b = DataInputStream(remote)
    val x = ByteArray(128 * 1024)
    val y = ByteArray(x.size)
    var left = length
    try {
        while (left > 0) {
            val n = minOf(left, x.size.toLong()).toInt()
            a.readFully(x, 0, n)
            b.readFully(y, 0, n)
            for (i in 0 until n) if (x[i] != y[i]) return false
            left -= n
        }
        return b.read() == -1
    } catch (_: EOFException) { return false }
}
