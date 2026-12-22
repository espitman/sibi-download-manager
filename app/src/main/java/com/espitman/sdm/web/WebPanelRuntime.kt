package com.espitman.sdm.web

import android.content.Context
import com.espitman.sdm.domain.PanelControl
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class WebPanelStatus(val running: Boolean = false, val address: String? = null, val port: Int = 8080, val error: String? = null)

object WebPanelRuntime {
    internal fun prepareChange(body: org.json.JSONObject): PanelControl.Change {
        val before = status.value
        return PanelControl.prepare(body, before.running, before.port, before.address) { host, port ->
            try { java.net.ServerSocket().use { it.bind(java.net.InetSocketAddress(host, port)) } }
            catch (_: java.io.IOException) { throw IllegalArgumentException("This port is already in use. Choose another port") }
        }
    }

    internal fun applyChange(context: Context, change: PanelControl.Change) {
        if (status.value.address != change.previousAddress || !enabled(context)) return
        if (change.action == "stop") stop(context) else setPort(context, change.port)
    }

    val access = WebAccess()
    internal val folderAccess = WebFolderAccess()
    internal val backupApproval = com.espitman.sdm.data.BackupApproval()
    internal val fileHandoff = WebFileHandoff()
    internal val commands = WebCommandCache()
    internal val mutableStatus = MutableStateFlow(WebPanelStatus())
    val status = mutableStatus.asStateFlow()
    fun initialize(context: Context) {
        com.espitman.sdm.data.AppLock.init(context)
        access.canApprove = com.espitman.sdm.data.AppLock::canApprove
        access.initialize(AndroidWebSessionStore(context.applicationContext))
    }
    fun port(context: Context): Int = preferences(context).getInt("port", 8080)
    fun enabled(context: Context): Boolean = preferences(context).getBoolean("enabled", false)
    internal fun restorePort(context: Context, port: Int) {
        preferences(context).edit().putInt("port", port).commit().also { check(it) }
    }
    fun setPort(context: Context, port: Int) {
        require(PanelControl.port(port.toString()) != null) { PanelControl.PORT_ERROR }
        if (enabled(context)) start(context, port)
        else {
            preferences(context).edit().putInt("port", port).apply()
            mutableStatus.value = mutableStatus.value.copy(port = port)
        }
    }
    fun start(context: Context, port: Int = port(context)) {
        require(PanelControl.port(port.toString()) != null) { PanelControl.PORT_ERROR }
        val oldPort = port(context)
        val wasEnabled = enabled(context)
        preferences(context).edit().putInt("port", port).putBoolean("enabled", true).apply()
        try { ContextCompat.startForegroundService(context.applicationContext, Intent(context, WebPanelService::class.java)) }
        catch (error: RuntimeException) {
            preferences(context).edit().putInt("port", oldPort).putBoolean("enabled", wasEnabled).apply()
            throw error
        }
    }
    fun stop(context: Context) {
        preferences(context).edit().putBoolean("enabled", false).apply()
        context.stopService(Intent(context, WebPanelService::class.java))
        access.cancelPairing()
        folderAccess.cancelAll(); fileHandoff.cancelAll(); backupApproval.expire(emptySet())
        mutableStatus.value = WebPanelStatus(port = port(context))
    }
    private fun preferences(context: Context) = context.applicationContext.getSharedPreferences("sdm_web_panel", Context.MODE_PRIVATE)
}
