package com.espitman.sdm.web

import android.content.Context
import com.espitman.sdm.ui.*
import android.net.Uri
import com.espitman.sdm.domain.Download
import com.espitman.sdm.storage.DownloadDestinationRef
import java.io.File
import java.io.InputStream
import java.net.URLEncoder
import org.json.JSONObject

internal class WebFiles(context: Context) : com.espitman.sdm.data.CompletedFiles(context) {
    fun stream(download: Download, index: String, preview: Boolean, range: String?, browser: WebAccess.Browser): LanHttpServer.Response {
        val entry = entries(download).firstOrNull { (it.index?.toString() ?: "main") == index }
            ?: return WebRouter.json(404, JSONObject().put("error", "File no longer exists"))
        if (!readable(entry.location)) return WebRouter.json(404, JSONObject().put("error", "File is missing or folder access was removed"))
        if (preview && !canPreview(entry.mime)) return WebRouter.json(400, JSONObject().put("error", "Preview is not supported for this file"))
        val span = WebFileRange.parse(range, entry.size)
            ?: return LanHttpServer.Response(416, headers = mapOf("Content-Range" to "bytes */${entry.size}"))
        val input = if (DownloadDestinationRef.isContentUri(entry.location)) context.contentResolver.openInputStream(Uri.parse(entry.location))
            ?: return WebRouter.json(404, JSONObject().put("error", "File is unavailable")) else File(entry.location).inputStream()
        try {
            var remaining = span.start
            while (remaining > 0) {
                val skipped = input.skip(remaining)
                if (skipped > 0) remaining -= skipped else {
                    check(input.read() >= 0) { "File changed while opening" }; remaining--
                }
            }
        } catch (error: Throwable) { input.close(); throw error }
        val safeName = entry.name.substringAfterLast('/')
        val disposition = "${if (preview) "inline" else "attachment"}; filename*=UTF-8''${URLEncoder.encode(safeName, "UTF-8").replace("+", "%20") }"
        val headers = linkedMapOf("Content-Disposition" to disposition, "Accept-Ranges" to "bytes")
        if (preview) headers["Content-Security-Policy"] = "default-src 'none'; img-src 'self' data:; media-src 'self'; frame-ancestors 'self'; base-uri 'none'; form-action 'none'"
        if (range != null) headers["Content-Range"] = "bytes ${span.start}-${span.end}/${entry.size}"
        return LanHttpServer.Response(if (range == null) 200 else 206, if (preview) entry.mime else "application/octet-stream",
            headers = headers, stream = object : InputStream() {
                private var left = span.length
                private fun authorized() {
                    if (WebPanelRuntime.access.browsers.value.none { it.id == browser.id }) { input.close(); throw AccessDenied() }
                }
                override fun read(): Int { authorized(); if (left == 0L) return -1; return input.read().also { if (it >= 0) left-- } }
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    authorized(); if (length == 0) return 0; if (left == 0L) return -1
                    return input.read(buffer, offset, minOf(length.toLong(), left).toInt()).also { if (it > 0) left -= it }
                }
                override fun close() { input.close() }
            }, length = span.length)
    }
}
