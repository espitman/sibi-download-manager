package com.espitman.sdm.web

import com.espitman.sdm.data.settings.SdmSettings
import com.espitman.sdm.data.settings.validate
import org.json.JSONObject

/** Validate the whole patch before writing any phone preference. */
internal object WebSettingsPatch {
    fun apply(current: SdmSettings, body: JSONObject): SdmSettings {
        val allowed = setOf("connections", "simultaneous", "retryCount", "retryDelaySeconds", "wifiOnly",
            "autoResume", "verifyCopies", "downloadComplete", "speedAlerts", "unlimitedSpeed", "speedLimitMbps", "speedLimitWifiOnly", "theme",
            "dailyBulkScheduleEnabled", "dailyResumeMinute", "dailyPauseMinute")
        val scheduleKeys = current.weeklySchedules.orEmpty().flatMap {
            listOf("enabled", "start", "end").map { field -> "schedule.${it.id}.$field" }
        }.toSet()
        require(current.weeklySchedules == null || body.keys().asSequence().none { it.startsWith("daily") }) {
            "Schedules changed. Refresh settings."
        }
        require(body.keys().asSequence().all { it in allowed || it in scheduleKeys }) { "Unknown setting" }
        fun integer(key: String, fallback: Int): Int {
            if (!body.has(key)) return fallback
            val value = body.get(key)
            require(value is Number && value.toDouble().isFinite() && value.toDouble() == value.toInt().toDouble()) { "Invalid $key" }
            return value.toInt()
        }
        fun bool(key: String, fallback: Boolean): Boolean {
            if (!body.has(key)) return fallback
            val value = body.get(key)
            require(value is Boolean) { "Invalid $key" }
            return value
        }
        val limit = if (body.has("speedLimitMbps")) {
            val value = body.get("speedLimitMbps")
            require(value is Number) { "Invalid speed limit" }
            value.toFloat()
        } else current.speedLimitMbps
        val theme = if (body.has("theme")) {
            val value = body.get("theme")
            require(value is String) { "Invalid theme" }
            value
        } else current.theme
        val result = current.copy(
            weeklySchedules = current.weeklySchedules?.map { rule ->
                val key = "schedule.${rule.id}."
                rule.copy(enabled = bool(key + "enabled", rule.enabled),
                    start = integer(key + "start", rule.start), end = integer(key + "end", rule.end))
            },
            connections = integer("connections", current.connections),
            simultaneous = integer("simultaneous", current.simultaneous),
            retryCount = integer("retryCount", current.retryCount),
            retryDelaySeconds = integer("retryDelaySeconds", current.retryDelaySeconds),
            verifyCopies = bool("verifyCopies", current.verifyCopies),
            wifiOnly = bool("wifiOnly", current.wifiOnly), autoResume = bool("autoResume", current.autoResume),
            downloadComplete = bool("downloadComplete", current.downloadComplete), speedAlerts = bool("speedAlerts", current.speedAlerts),
            unlimitedSpeed = bool("unlimitedSpeed", current.unlimitedSpeed), speedLimitMbps = limit,
            speedLimitWifiOnly = bool("speedLimitWifiOnly", current.speedLimitWifiOnly), theme = theme,
            dailyBulkScheduleEnabled = bool("dailyBulkScheduleEnabled", current.dailyBulkScheduleEnabled),
            dailyResumeMinute = integer("dailyResumeMinute", current.dailyResumeMinute),
            dailyPauseMinute = integer("dailyPauseMinute", current.dailyPauseMinute),
        )
        result.validate()
        return result
    }
}
