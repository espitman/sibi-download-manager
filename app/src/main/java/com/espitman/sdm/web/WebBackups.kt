package com.espitman.sdm.web

import android.content.Context
import com.espitman.sdm.data.AppRepositories
import com.espitman.sdm.data.BackupCommands
import com.espitman.sdm.data.LinkArchiveCoordinator
import org.json.JSONObject

internal class WebBackups(
    context: Context,
    now: () -> Long = System::currentTimeMillis,
    archives: (Context) -> LinkArchiveCoordinator = AppRepositories::archiveCoordinator,
) : BackupCommands(context, now, archives,
    { WebPanelRuntime.access.browsers.value.map { it.id }.toSet() }, { throw AccessDenied() }) {
    suspend fun beginExport(browser: WebAccess.Browser, downloads: Boolean, settings: Boolean, encrypt: Boolean): JSONObject {
        if (!encrypt) return export(browser.id, downloads, settings)
        return WebPanelRuntime.backupApproval.begin(com.espitman.sdm.data.BackupApproval.Request(
            browser.id, "${browser.browser} · ${browser.address}", true
        ) { password -> export(browser.id,downloads,settings,password) })
    }

    suspend fun beginReview(browser: WebAccess.Browser, bytes: ByteArray): JSONObject {
        val text = bytes.decodeToString()
        if (!com.espitman.sdm.data.ProtectedBackup.encrypted(text)) return review(browser.id,bytes)
        return WebPanelRuntime.backupApproval.begin(com.espitman.sdm.data.BackupApproval.Request(
            browser.id, "${browser.browser} · ${browser.address}", false
        ) { password -> review(browser.id,com.espitman.sdm.data.ProtectedBackup.open(text,password).toByteArray()) })
    }

    suspend fun export(owner: String, downloads: Boolean, settings: Boolean, password: String? = null): JSONObject {
        val (token, size) = exportData(owner, downloads, settings, password)
        return JSONObject().put("download", "/api/backup/export/$token").put("size", size)
    }

    @Synchronized fun download(owner: String, token: String): LanHttpServer.Response {
        val bytes = exportBytes(owner, token)
        val input = bytes.inputStream()
        val guarded = object : java.io.FilterInputStream(input) {
            private fun approved() { if (WebPanelRuntime.access.browsers.value.none { it.id == owner }) { close(); throw AccessDenied() } }
            override fun read(): Int { approved(); return super.read() }
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int { approved(); return super.read(buffer, offset, length) }
        }
        return LanHttpServer.Response(contentType = "application/json", headers = mapOf(
            "Content-Disposition" to "attachment; filename=\"sdm-backup-${java.time.LocalDate.now()}.json\"",
            "Cache-Control" to "no-store", "X-Content-Type-Options" to "nosniff"), stream = guarded, length = bytes.size.toLong())
    }
}
