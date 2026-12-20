package com.espitman.sdm.download

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.espitman.sdm.data.settings.SettingsRepository
import com.espitman.sdm.data.settings.nextScheduleBoundary
import java.time.Instant
import java.time.ZoneId

/** Global resume/pause windows are independent of per-file alarms. */
object DailyBulkSchedule {
    const val ACTION_RESUME = "com.espitman.sdm.DAILY_RESUME_ALL"
    const val ACTION_PAUSE = "com.espitman.sdm.DAILY_PAUSE_ALL"

    fun nextOccurrence(minuteOfDay: Int, afterEpochMillis: Long, zone: ZoneId): Long {
        val localDate = Instant.ofEpochMilli(afterEpochMillis).atZone(zone).toLocalDate()
        val today = localDate.atStartOfDay().plusMinutes(minuteOfDay.toLong())
            .atZone(zone).toInstant().toEpochMilli()
        return if (today > afterEpochMillis) today else localDate.plusDays(1)
            .atStartOfDay().plusMinutes(minuteOfDay.toLong()).atZone(zone).toInstant().toEpochMilli()
    }

    @Synchronized fun arm(context: Context) {
        val alarm = context.getSystemService(AlarmManager::class.java) ?: return
        val rows = SettingsRepository.get(context).settings.value.schedules
        val edge = nextScheduleBoundary(rows, System.currentTimeMillis(), ZoneId.systemDefault())
        // Cancel both legacy alarms on migration and when a schedule changes direction.
        listOf(ACTION_RESUME, ACTION_PAUSE).forEachIndexed { index, action ->
            val pending = PendingIntent.getBroadcast(
                context, 400 + index,
                Intent(context, DailyBulkScheduleReceiver::class.java).setAction(action)
                    .putExtra("boundary", edge?.at ?: 0L),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            alarm.cancel(pending)
            if (edge == null || edge.resume != (action == ACTION_RESUME)) return@forEachIndexed
            try {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarm.canScheduleExactAlarms()) {
                    alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, edge.at, pending)
                } else {
                    alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, edge.at, pending)
                }
            } catch (_: SecurityException) {
                alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, edge.at, pending)
            }
        }
    }
}

class DailyBulkScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in setOf(DailyBulkSchedule.ACTION_RESUME, DailyBulkSchedule.ACTION_PAUSE)) return
        val rows = SettingsRepository.get(context).settings.value.schedules
        val at = intent.getLongExtra("boundary", 0L)
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        try {
            // Check the original edge again; ignore an edited rule or a delivery after its window closed.
            if (at <= 0 || at > now) return
            val edge = nextScheduleBoundary(rows, at - 1, zone) ?: return
            if (edge.at != at || edge.resume != (intent.action == DailyBulkSchedule.ACTION_RESUME)) return
            if (nextScheduleBoundary(rows, at, zone)?.at?.let { it <= now } == true) return
            if (edge.resume) DownloadTransferService.resumeAll(context)
            else DownloadTransferService.pauseAll(context)
        } finally {
            DailyBulkSchedule.arm(context)
        }
    }
}
