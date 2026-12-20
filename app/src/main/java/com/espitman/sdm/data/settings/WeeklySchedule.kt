package com.espitman.sdm.data.settings

import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

data class WeeklySchedule(
    val id: String,
    val name: String,
    val days: Int,
    val start: Int,
    val end: Int,
    val enabled: Boolean = true,
) {
    init {
        require(id.matches(Regex("[a-zA-Z0-9-]{1,64}")))
        require(name.isNotBlank() && name.length <= 80 && name.none { it.isISOControl() })
        require(days in 1..127)
        require(start in 0..1439 && end in 0..1439 && start != end)
    }

    val overnight get() = end < start
    fun includes(day: DayOfWeek) = days and (1 shl (day.value - 1)) != 0
    val dayLabel: String get() {
        if (days == 127) return "Every day"
        val selected = week.filter { includes(it) }
        return if (selected.size > 2 && week.indexOf(selected.last()) - week.indexOf(selected.first()) == selected.size - 1)
            "${label(selected.first())}–${label(selected.last())}"
        else selected.joinToString(", ") { label(it) }
    }

    companion object {
        val week = List(7) { DayOfWeek.SATURDAY.plus(it.toLong()) }
        fun label(day: DayOfWeek) = day.getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH)
        fun time(minute: Int) = String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60)

        fun encode(rows: List<WeeklySchedule>) = JSONArray(rows.map {
            JSONObject().put("id", it.id).put("name", it.name).put("days", it.days)
                .put("start", it.start).put("end", it.end).put("enabled", it.enabled)
        })

        fun decode(array: JSONArray): List<WeeklySchedule> {
            return List(array.length()) { i ->
                val row = array.getJSONObject(i)
                fun number(key: String) = row.get(key).toString().toInt()
                WeeklySchedule(row.getString("id"), row.getString("name"), number("days"),
                    number("start"), number("end"), row.getBoolean("enabled"))
            }.also { rows -> require(rows.distinctBy { it.id }.size == rows.size) }
        }
    }
}

internal data class ScheduleBoundary(val at: Long, val resume: Boolean)

/** A day belongs to the start of its window. Combine overlapping and adjacent windows before arming. */
internal fun nextScheduleBoundary(rows: List<WeeklySchedule>, after: Long, zone: ZoneId): ScheduleBoundary? {
    val today = Instant.ofEpochMilli(after).atZone(zone).toLocalDate()
    val windows = mutableListOf<Pair<Long, Long>>()
    for (row in rows.filter { it.enabled }) {
        for (offset in -1L..8L) {
            val date = today.plusDays(offset)
            if (!row.includes(date.dayOfWeek)) continue
            fun instant(minute: Int, tomorrow: Boolean) = date.plusDays(if (tomorrow) 1L else 0L)
                .atStartOfDay().plusMinutes(minute.toLong()).atZone(zone).toInstant().toEpochMilli()
            val start = instant(row.start, false)
            val end = instant(row.end, row.overnight)
            if (end > after && end > start) windows.add(start to end)
        }
    }
    var until: Long? = null
    for ((start, end) in windows.sortedBy { it.first }) {
        if (until == null && start > after) return ScheduleBoundary(start, true)
        if (until != null && start > until) return ScheduleBoundary(until, false)
        until = maxOf(until ?: end, end)
    }
    // Never use the artificial end of the lookahead as a pause for continuous coverage.
    val horizon = today.plusDays(8).atStartOfDay(zone).toInstant().toEpochMilli()
    return until?.takeIf { it < horizon }?.let { ScheduleBoundary(it, false) }
}
