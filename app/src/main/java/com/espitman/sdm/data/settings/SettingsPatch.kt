package com.espitman.sdm.data.settings

import org.json.JSONObject

/** Validate the whole patch before writing any phone preference. */
internal object SettingsPatch {
    suspend fun save(context: android.content.Context, body: JSONObject, reset: Boolean) {
        val repository = SettingsRepository.get(context)
        if (reset) {
            require(body.optBoolean("confirmed")) { "Confirm resetting settings first" }
            SettingsReset.apply(repository, com.espitman.sdm.storage.CategoryFolderStore.get(context), preserveNotifications = true)
        } else repository.update { apply(it, body) }
        com.espitman.sdm.download.DailyBulkSchedule.arm(context)
        com.espitman.sdm.data.AppRepositories.networkRestriction(context).apply()
        com.espitman.sdm.data.AppRepositories.queueScheduler(context).schedule()
        com.espitman.sdm.data.AppRepositories.scheduleCoordinator(context).apply()
    }

    fun apply(current: SdmSettings, body: JSONObject): SdmSettings {
        if (body.has("scheduleEdit")) {
            require(body.length() == 1)
            val edit = body.getJSONObject("scheduleEdit")
            val id = edit.optString("id")
            val rows = current.schedules.toMutableList()
            val index = rows.indexOfFirst { it.id == id }
            require(id.isBlank() || index >= 0) { "Schedule changed. Reload settings." }
            if (edit.optBoolean("delete")) {
                require(index >= 0)
                rows.removeAt(index)
            } else {
                val days = edit.getJSONArray("days")
                val mask = (0 until days.length()).fold(0) { bits, i ->
                    bits or (1 shl (java.time.DayOfWeek.valueOf(days.getString(i)).value - 1))
                }
                require(mask != 0) { "Choose repeat days" }
                fun minute(key: String): Int {
                    val value = edit.getString(key)
                    require(value.matches(Regex("([01][0-9]|2[0-3]):[0-5][0-9]"))) { "Enter a valid time" }
                    return java.time.LocalTime.parse(value).toSecondOfDay() / 60
                }
                val row = WeeklySchedule(id.ifBlank { java.util.UUID.randomUUID().toString() },
                    edit.getString("name").trim(), mask, minute("start"), minute("end"), edit.getBoolean("enabled"))
                if (index < 0) rows.add(row) else rows[index] = row
            }
            return current.copy(weeklySchedules = rows, dailyBulkScheduleEnabled = false).also { it.validate() }
        }
        val allowed = setOf("adaptiveConnections", "connections", "simultaneous", "retryCount", "retryDelaySeconds", "wifiOnly",
            "autoResume", "verifyCopies", "chargingOnly", "pauseLow", "threshold", "batteryResume", "allowRoaming", "unlimitedSpeed", "speedLimitMbps", "speedLimitWifiOnly", "theme",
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
            adaptiveConnections = bool("adaptiveConnections", current.adaptiveConnections),
            connections = integer("connections", current.connections),
            simultaneous = integer("simultaneous", current.simultaneous),
            retryCount = integer("retryCount", current.retryCount),
            retryDelaySeconds = integer("retryDelaySeconds", current.retryDelaySeconds),
            verifyCopies = bool("verifyCopies", current.verifyCopies),
            wifiOnly = bool("wifiOnly", current.wifiOnly), autoResume = bool("autoResume", current.autoResume),
            allowRoaming = bool("allowRoaming", current.allowRoaming),
            battery = BatteryRules(bool("chargingOnly", current.battery.chargingOnly),
                bool("pauseLow", current.battery.pauseLow), integer("threshold", current.battery.threshold),
                bool("batteryResume", current.battery.resume)),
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

internal fun searchSections(body: JSONObject): JSONObject {
    val items = body.getJSONArray("items")
    val query = body.getString("query").trim()
    val matches = (0 until items.length()).filter {
        com.espitman.sdm.ui.settingsSearchHaystackContains(items.getString(it), query)
    }
    return JSONObject().put("matches", org.json.JSONArray(matches))
}
