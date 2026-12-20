package com.espitman.sdm.ui

import android.app.AlarmManager
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.espitman.sdm.data.settings.WeeklySchedule
import com.espitman.sdm.ui.theme.SdmSurfaceAlt
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.espitman.sdm.data.settings.SdmSettings
import com.espitman.sdm.ui.theme.SdmDanger
import com.espitman.sdm.ui.theme.SdmGold
import com.espitman.sdm.ui.theme.SdmGoldHigh
import com.espitman.sdm.ui.theme.SdmLine
import com.espitman.sdm.ui.theme.SdmMuted
import com.espitman.sdm.ui.theme.SdmSurface
import com.espitman.sdm.ui.theme.SdmText
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
internal fun DailyBulkScheduleSheet(
    settings: SdmSettings,
    visible: Boolean,
    onDismiss: () -> Unit,
    onSave: (List<WeeklySchedule>) -> Unit,
) {
    val rows = settings.schedules
    var editing by remember { mutableStateOf<WeeklySchedule?>(null) }
    EdgeSheet(visible, onDismiss) {
        val current = editing
        if (current != null) {
            ScheduleEditor(current, rows.any { it.id == current.id }, { editing = null }) { updated ->
                val next = when {
                    updated == null -> rows.filterNot { it.id == current.id }
                    rows.any { it.id == current.id } -> rows.map { if (it.id == current.id) updated else it }
                    else -> rows + updated
                }
                onSave(next)
                editing = null
            }
            return@EdgeSheet
        }
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)) {
            Text("Scheduled downloads", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("${rows.size} ${if (rows.size == 1) "schedule" else "schedules"} · ${rows.count { it.enabled }} enabled",
                color = SdmMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp, bottom = 16.dp))
            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = SdmSurface,
                contentColor = SdmText, border = BorderStroke(1.dp, SdmLine)) {
                Column {
                    if (rows.isEmpty()) ValueRow(SdmIcons.Schedule, "No schedules", "Choose when to resume and pause all downloads.")
                    rows.forEachIndexed { index, rule ->
                        if (index > 0) SettingDivider()
                        Row(Modifier.fillMaxWidth().clickable { editing = rule }.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            SettingIcon(SdmIcons.Schedule)
                            Column(Modifier.weight(1f)) {
                                Text(rule.name, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Text(buildAnnotatedString {
                                    withStyle(SpanStyle(color = SdmGoldHigh, fontWeight = FontWeight.Bold)) {
                                        append("${WeeklySchedule.time(rule.start)} – ${WeeklySchedule.time(rule.end)}")
                                    }
                                    append(" · ${rule.dayLabel}")
                                }, color = SdmMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp))
                            }
                            SdmSwitch(rule.name, rule.enabled) { checked ->
                                onSave(rows.map { if (it.id == rule.id) rule.copy(enabled = checked) else it })
                            }
                        }
                    }
                }
            }
            if (rows.any { it.enabled }) ScheduleAlarmNotice()
        }
        SheetButton("New schedule", true, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 22.dp)) {
            editing = WeeklySchedule(java.util.UUID.randomUUID().toString(), "New schedule", 127, 60, 420)
        }
    }
}

@Composable
private fun ScheduleAlarmNotice() {
    val context = LocalContext.current
    val alarm = context.getSystemService(AlarmManager::class.java)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && alarm?.canScheduleExactAlarms() == false) {
        Text("Android may run this schedule late until precise alarms are allowed.",
            color = SdmMuted, fontSize = 11.sp, modifier = Modifier.padding(top = 12.dp))
        Text("Allow precise timing", color = SdmGoldHigh, fontSize = 12.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 6.dp).clickable {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                        data = Uri.parse("package:${context.packageName}")
                    })
                }
            })
    }
}

@Composable
private fun ColumnScope.ScheduleEditor(
    rule: WeeklySchedule, existing: Boolean, back: () -> Unit, save: (WeeklySchedule?) -> Unit,
) {
    var name by remember { mutableStateOf(if (existing) rule.name else "") }
    var days by remember { mutableIntStateOf(rule.days) }
    var start by remember { mutableIntStateOf(rule.start) }
    var end by remember { mutableIntStateOf(rule.end) }
    var wheel by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf(false) }
    var attempted by remember { mutableStateOf(false) }
    val error = when {
        name.isBlank() -> "Enter a schedule name"
        days == 0 -> "Select at least one day"
        start == end -> "Choose two different times"
        else -> null
    }
    Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(SdmIcons.Back, "Back", Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(SdmSurfaceAlt)
                .clickable(onClick = back).padding(8.dp), tint = SdmGoldHigh)
            Text(if (existing) "Edit schedule" else "New schedule", Modifier.weight(1f).padding(start = 12.dp),
                fontSize = 18.sp, fontWeight = FontWeight.Bold)
            if (existing) IconButton(onClick = { deleting = !deleting }) {
                Icon(SdmIcons.Delete, "Delete schedule", Modifier.size(19.dp), tint = SdmDanger)
            }
        }
        if (deleting) {
            Text("Delete “${rule.name}”?", Modifier.padding(vertical = 14.dp), fontSize = 14.sp)
            SheetButton("Cancel", false, Modifier.fillMaxWidth()) { deleting = false }
        } else {
            Text("Schedule name", color = SdmMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
            BasicTextField(name, { if (it.length <= 80 && it.none { c -> c.isISOControl() }) name = it },
                Modifier.fillMaxWidth().background(SdmSurface, RoundedCornerShape(12.dp))
                    .border(1.dp, SdmLine, RoundedCornerShape(12.dp)).padding(14.dp),
                singleLine = true, cursorBrush = SolidColor(SdmGold),
                textStyle = TextStyle(color = SdmText, fontSize = 14.sp, fontWeight = FontWeight.Bold),
                decorationBox = { input -> Box { if (name.isEmpty()) Text("e.g. Overnight", color = SdmMuted, fontSize = 13.sp); input() } })
            Text("REPEAT ON", color = SdmMuted, fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 1.4.sp,
                modifier = Modifier.padding(top = 16.dp, bottom = 10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                WeeklySchedule.week.forEach { day ->
                    val bit = 1 shl (day.value - 1)
                    ScheduleOption(WeeklySchedule.label(day), days and bit != 0, Modifier.weight(1f)) { days = days xor bit }
                }
            }
            DailyTimeRow("Resume all", start, wheel == "start", Modifier.padding(top = 14.dp)) {
                wheel = if (wheel == "start") null else "start"
            }
            if (wheel == "start") TimeChoice(start, circular = true) { start = it }
            DailyTimeRow("Pause all", end, wheel == "end", Modifier.padding(top = 10.dp), end < start) {
                wheel = if (wheel == "end") null else "end"
            }
            if (wheel == "end") TimeChoice(end, circular = true) { end = it }
        }
    }
    if (!deleting && attempted && error != null) Text(error, Modifier.padding(start = 16.dp, top = 8.dp), color = SdmDanger, fontSize = 12.sp)
    SheetButton(if (deleting) "Delete schedule" else "Save schedule", !deleting,
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 22.dp), danger = deleting) {
        if (deleting) save(null)
        else if (error == null) save(rule.copy(name = name.trim(), days = days, start = start, end = end))
        else attempted = true
    }
}

@Composable
private fun DailyTimeRow(label: String, minute: Int, selected: Boolean, modifier: Modifier = Modifier, nextDay: Boolean = false, onClick: () -> Unit) {
    Row(
        modifier.fillMaxWidth().height(50.dp).background(SdmSurface, RoundedCornerShape(12.dp))
            .border(1.dp, if (selected) SdmGold else SdmLine, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = SdmText, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (nextDay) Text("Next day", Modifier.padding(end = 10.dp), fontSize = 11.sp, color = SdmMuted)
        Text(WeeklySchedule.time(minute), color = SdmGoldHigh, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun TimeChoice(minute: Int, circular: Boolean = false, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        TimeWheel("Hour", 24, minute / 60, Modifier.weight(1f), circular = circular) { onChange(it * 60 + minute % 60) }
        TimeWheel("Minute", 60, minute % 60, Modifier.weight(1f), circular = circular) { onChange(minute / 60 * 60 + it) }
    }
}

@Composable
internal fun TimeWheel(label: String, count: Int, selected: Int, modifier: Modifier, valueOffset: Int = 0, circular: Boolean = false, valueLabel: (Int) -> String = { "%02d".format(it + valueOffset) }, onSelect: (Int) -> Unit) {
    val state = rememberLazyListState(initialFirstVisibleItemIndex = selected + if (circular) count * 500 else 0)
    val latestOnSelect by androidx.compose.runtime.rememberUpdatedState(onSelect)
    val fling = rememberSnapFlingBehavior(lazyListState = state)
    LaunchedEffect(state, count) {
        snapshotFlow { state.firstVisibleItemIndex % count }
            .distinctUntilChanged()
            .collect { latestOnSelect(it) }
    }
    Column(modifier) {
        Text(label, color = SdmMuted, fontSize = 11.sp, modifier = Modifier.padding(bottom = 6.dp))
        Box(Modifier.fillMaxWidth().height(120.dp).background(SdmSurface, RoundedCornerShape(12.dp))
            .border(1.dp, SdmLine, RoundedCornerShape(12.dp))) {
            Box(Modifier.fillMaxWidth().height(40.dp).align(Alignment.Center)
                .background(SdmGold.copy(alpha = .15f)))
            LazyColumn(
                state = state,
                flingBehavior = fling,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 40.dp),
                modifier = Modifier.fillMaxWidth().height(120.dp),
            ) {
                items(if (circular) count * 1001 else count) { index ->
                    val value = index % count
                    Box(Modifier.fillMaxWidth().height(40.dp), contentAlignment = Alignment.Center) {
                        Text(valueLabel(value), color = if (value == selected) SdmGoldHigh else SdmMuted,
                            fontSize = if (value == selected) 19.sp else 14.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun ScheduleOption(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        modifier = modifier.height(38.dp).clickable(onClick = onClick),
        color = if (selected) SdmGold else SdmSurface,
        contentColor = if (selected) Color.Black else SdmText,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, if (selected) SdmGold else SdmLine),
    ) { Box(contentAlignment = Alignment.Center) { Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold) } }
}
