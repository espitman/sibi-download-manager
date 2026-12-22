package com.espitman.sdm.data.settings

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class BatteryRules(
    val chargingOnly: Boolean = false,
    val pauseLow: Boolean = false,
    val threshold: Int = 20,
    val resume: Boolean = true,
) {
    init { require(threshold in 1..95) }
}

/** Persisted preferences shared by Settings, quick preferences, and the transfer engine. */
data class SdmSettings(
    val retryCount: Int = 2,
    val retryDelaySeconds: Int = 2,
    val connections: Int = 16,
    val simultaneous: Int = 3,
    val autoResume: Boolean = true,
    val wifiOnly: Boolean = true,
    val downloadComplete: Boolean = true,
    val speedAlerts: Boolean = false,
    val theme: String = "dark",
    val keepActive: Boolean = false,
    val keepActiveDuration: String = "downloading",
    val unlimitedSpeed: Boolean = false,
    val speedLimitMbps: Float = 10f,
    val speedLimitWifiOnly: Boolean = false,
    val dailyBulkScheduleEnabled: Boolean = false,
    val dailyResumeMinute: Int = 60,
    val dailyPauseMinute: Int = 420,
    val verifyCopies: Boolean = false,
    val battery: BatteryRules = BatteryRules(),
    val adaptiveConnections: Boolean = true,
    val allowRoaming: Boolean = false,
    val weeklySchedules: List<WeeklySchedule>? = null,
) {
    // Older preferences and backups stored a single daily alarm.
    val schedules: List<WeeklySchedule> get() = weeklySchedules ?: if (dailyBulkScheduleEnabled ||
        dailyResumeMinute != 60 || dailyPauseMinute != 420) listOf(
        WeeklySchedule("daily", "Daily", 127, dailyResumeMinute, dailyPauseMinute, dailyBulkScheduleEnabled)
    ) else emptyList()
}

internal fun SdmSettings.validate() {
    require(connections in listOf(8, 16, 24, 32)) { "Connections must be 8, 16, 24, or 32" }
    require(simultaneous in 1..10) { "Simultaneous downloads must be between 1 and 10" }
    require(retryCount in 0..10) { "Retry count must be between 0 and 10" }
    require(retryDelaySeconds in com.espitman.sdm.domain.AutomaticRetrySettings.DELAYS) { "Choose a retry delay up to 3 minutes" }
    require(speedLimitMbps.isFinite() && speedLimitMbps in 1f..30f) { "Speed limit must be between 1 and 30 MB/s" }
    require(theme in listOf("dark", "light")) { "Invalid theme" }
    require(dailyResumeMinute in 0..1439 && dailyPauseMinute in 0..1439 && dailyResumeMinute != dailyPauseMinute) { "Choose different valid resume and pause times" }
    require(keepActiveDuration in listOf("downloading", "queue"))
}

fun SdmSettings.automaticRetry() = com.espitman.sdm.domain.AutomaticRetrySettings(retryCount, retryDelaySeconds)

/** Retains the original preference file and keys, so no destructive migration is needed. */
class SettingsRepository internal constructor(private val preferences: SharedPreferences) {
    private val mutableSettings = MutableStateFlow(read())
    val settings: StateFlow<SdmSettings> = mutableSettings.asStateFlow()
    // Kept strongly referenced for the lifetime of the application singleton.
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        mutableSettings.value = read()
    }

    init { preferences.registerOnSharedPreferenceChangeListener(listener) }

    @Synchronized
    fun update(transform: (SdmSettings) -> SdmSettings) {
        val value = transform(read())
        value.validate()
        preferences.edit()
            .putInt("retry_count", value.retryCount)
            .putInt("retry_delay_seconds", value.retryDelaySeconds)
            .putBoolean("adaptive_connections", value.adaptiveConnections)
            .putInt("connections", value.connections)
            .putInt("simultaneous", value.simultaneous)
            .putBoolean("verify_copies", value.verifyCopies)
            .putBoolean("auto_resume", value.autoResume)
            .putBoolean("wifi_only", value.wifiOnly)
            .putBoolean("allow_roaming", value.allowRoaming)
            .putBoolean("battery_charging_only", value.battery.chargingOnly)
            .putBoolean("battery_pause_low", value.battery.pauseLow)
            .putInt("battery_threshold", value.battery.threshold)
            .putBoolean("battery_resume", value.battery.resume)
            .putBoolean("download_complete", value.downloadComplete)
            .putBoolean("speed_alerts", value.speedAlerts)
            .putString("theme", value.theme)
            // Keep-active was removed from the product. Delete legacy values so an
            // old installation cannot silently reactivate it in the engine.
            .remove("keep_active")
            .remove("keep_active_duration")
            .putBoolean("unlimited_speed", value.unlimitedSpeed)
            .putFloat("speed_limit_mbps", value.speedLimitMbps)
            .putBoolean("speed_limit_wifi_only", value.speedLimitWifiOnly)
            .putString("weekly_schedules", value.weeklySchedules?.let { WeeklySchedule.encode(it).toString() })
            .putBoolean("daily_bulk_schedule_enabled", value.dailyBulkScheduleEnabled)
            .putInt("daily_resume_minute", value.dailyResumeMinute)
            .putInt("daily_pause_minute", value.dailyPauseMinute)
            .apply()
        mutableSettings.value = value
    }

    fun reset() = update { SdmSettings() }

    private fun read() = SdmSettings(
        retryCount = preferences.getInt("retry_count", 2).coerceIn(0,10),
        retryDelaySeconds = com.espitman.sdm.domain.AutomaticRetrySettings.normalizeDelay(preferences.getInt("retry_delay_seconds", 2)),
        adaptiveConnections = preferences.getBoolean("adaptive_connections", true),
        connections = preferences.getInt("connections", 16),
        simultaneous = preferences.getInt("simultaneous", 3),
        verifyCopies = preferences.getBoolean("verify_copies", false),
        autoResume = preferences.getBoolean("auto_resume", true),
        wifiOnly = preferences.getBoolean("wifi_only", true),
        allowRoaming = preferences.getBoolean("allow_roaming", false),
        battery = BatteryRules(
            preferences.getBoolean("battery_charging_only", false),
            preferences.getBoolean("battery_pause_low", false),
            preferences.getInt("battery_threshold", 20).coerceIn(1, 95),
            preferences.getBoolean("battery_resume", true),
        ),
        downloadComplete = preferences.getBoolean("download_complete", true),
        speedAlerts = preferences.getBoolean("speed_alerts", false),
        theme = preferences.getString("theme", "dark") ?: "dark",
        keepActive = false,
        keepActiveDuration = "downloading",
        unlimitedSpeed = preferences.getBoolean("unlimited_speed", false),
        speedLimitMbps = preferences.getFloat("speed_limit_mbps", 10f),
        speedLimitWifiOnly = preferences.getBoolean("speed_limit_wifi_only", false),
        weeklySchedules = preferences.getString("weekly_schedules", null)?.let {
            WeeklySchedule.decode(org.json.JSONArray(it))
        },
        dailyBulkScheduleEnabled = preferences.getBoolean("daily_bulk_schedule_enabled", false),
        dailyResumeMinute = preferences.getInt("daily_resume_minute", 60),
        dailyPauseMinute = preferences.getInt("daily_pause_minute", 420),
    )

    companion object {
        @Volatile private var instance: SettingsRepository? = null
        fun get(context: Context): SettingsRepository = instance ?: synchronized(this) {
            instance ?: SettingsRepository(context.applicationContext.getSharedPreferences("sdm_settings", Context.MODE_PRIVATE))
                .also { instance = it }
        }
    }
}
