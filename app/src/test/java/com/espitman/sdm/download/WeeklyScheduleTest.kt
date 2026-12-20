package com.espitman.sdm.download

import com.espitman.sdm.data.DownloadBackupCodec
import com.espitman.sdm.data.settings.*
import com.espitman.sdm.web.WebSettingsPatch
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class WeeklyScheduleTest {
    private val zone = ZoneId.of("Asia/Tehran")
    private val night = WeeklySchedule("night", "Overnight", 32, 1380, 360)
    private fun time(value: String, tz: ZoneId = zone) = LocalDateTime.parse(value).atZone(tz).toInstant().toEpochMilli()

    @Test fun saturdayCrossesMidnightAndRearmsNextWeek() {
        val rules = listOf(night)
        val start = time("2026-12-19T23:00")
        val end = time("2026-12-20T06:00")
        assertEquals(ScheduleBoundary(start, true), nextScheduleBoundary(rules, start - 1, zone))
        assertEquals(ScheduleBoundary(end, false), nextScheduleBoundary(rules, start, zone))
        assertEquals(ScheduleBoundary(end, false), nextScheduleBoundary(rules, time("2026-12-20T04:30"), zone))
        assertEquals(ScheduleBoundary(time("2026-12-26T23:00"), true), nextScheduleBoundary(rules, end, zone))
        assertEquals("Sat–Wed", night.copy(days = 103).dayLabel)
    }

    @Test fun mergeOverlappingAndAdjacentSlotsAcrossDays() {
        val rows = listOf(night, WeeklySchedule("sun", "Sun", 64, 300, 480),
            WeeklySchedule("breakfast", "Breakfast", 64, 480, 540),
            WeeklySchedule("off", "Off", 64, 510, 990, false))
        assertEquals(ScheduleBoundary(time("2026-12-20T09:00"), false),
            nextScheduleBoundary(rows, time("2026-12-19T23:05"), zone))
        assertNull(nextScheduleBoundary(listOf(night.copy(enabled = false)), 0, zone))
    }

    @Test fun wallClockAndDst() {
        val ny = ZoneId.of("America/New_York")
        val rows = listOf(night.copy(days = 127, start = 90, end = 240))
        assertEquals(ScheduleBoundary(time("2026-03-08T04:00", ny), false),
            nextScheduleBoundary(rows, time("2026-03-08T01:45", ny), ny))
        assertEquals(ScheduleBoundary(time("2026-03-09T01:30", zone), true),
            nextScheduleBoundary(rows, time("2026-03-08T23:00", zone), zone))
    }

    @Test fun legacyAndBackupRoundTrip() {
        val legacy = SdmSettings(dailyBulkScheduleEnabled = true, dailyResumeMinute = 670, dailyPauseMinute = 675)
        assertEquals(WeeklySchedule("daily", "Daily", 127, 670, 675), legacy.schedules.single())
        val changed = legacy.copy(weeklySchedules = listOf(night, night.copy(id = "off", enabled = false)))
        assertEquals(changed, DownloadBackupCodec.decode(DownloadBackupCodec.encode(null, changed, 1)).settings)
        assertEquals(emptyList<WeeklySchedule>(), legacy.copy(weeklySchedules = emptyList()).schedules)
    }

    @Test fun rejectsEmptyDaysAndEqualTimesAndStaleWebEdits() {
        assertThrows(IllegalArgumentException::class.java) { night.copy(days = 0) }
        assertThrows(IllegalArgumentException::class.java) { night.copy(end = night.start) }
        val s = SdmSettings(weeklySchedules = listOf(night))
        assertThrows(IllegalArgumentException::class.java) {
            WebSettingsPatch.apply(s, JSONObject().put("schedule.deleted.start", 15))
        }
        val patch = JSONObject().put("schedule.night.enabled", false).put("schedule.night.start", 1340)
        assertEquals(night.copy(enabled = false, start = 1340), WebSettingsPatch.apply(s, patch).schedules.single())
    }
}
