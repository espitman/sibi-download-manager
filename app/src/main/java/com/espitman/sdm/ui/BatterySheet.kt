package com.espitman.sdm.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.espitman.sdm.data.settings.BatteryRules
import com.espitman.sdm.ui.theme.*

@Composable
internal fun BatterySheet(initial: BatteryRules, close: () -> Unit, save: (BatteryRules) -> Unit) {
    val host = rememberSdmSheetHost()
    var rules by remember { mutableStateOf(initial) }
    EdgeSheet(host.visible, { host.dismissThen(close) }) {
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SettingIcon(SdmIcons.Battery)
                Text("Battery management", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(16.dp))
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, SdmLine),
                colors = CardDefaults.cardColors(containerColor = SdmSurface, contentColor = SdmText)) {
                ToggleRow(SdmIcons.Battery, "Download only while charging", "Pause when unplugged", rules.chargingOnly) {
                    rules = rules.copy(chargingOnly = it)
                }
                SettingDivider()
                ToggleRow(SdmIcons.Pause, "Pause on low battery", "Applies when unplugged", rules.pauseLow) {
                    rules = rules.copy(pauseLow = it)
                }
                if (rules.pauseLow) {
                    SettingDivider()
                    BatteryThreshold(rules.threshold) { rules = rules.copy(threshold = it) }
                }
                if (rules.pauseLow || rules.chargingOnly) {
                    SettingDivider()
                    ToggleRow(SdmIcons.Refresh, "Resume automatically", "Only downloads paused by these rules", rules.resume) {
                        rules = rules.copy(resume = it)
                    }
                }
            }
        }
        SheetButton("Save settings", true, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 22.dp)) {
            save(rules)
            host.dismissThen(close)
        }
    }
}

private val batteryPresets = listOf(10, 15, 20, 25)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BatteryThreshold(level: Int, change: (Int) -> Unit) {
    var custom by remember { mutableStateOf(level !in batteryPresets) }
    ValueRow(SdmIcons.Gauge, "Battery threshold", "Low battery clears at ${level + 5}%", "$level%")
    Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (batteryPresets + listOf(null)).forEach { preset ->
                val selected = if (preset == null) custom else !custom && level == preset
                val label = when {
                    preset != null -> "$preset%"
                    level !in batteryPresets -> "$level%"
                    else -> "Custom"
                }
                val shape = RoundedCornerShape(11.dp)
                Box(Modifier.weight(if (preset == null) 1.35f else 1f).height(38.dp).clip(shape)
                    .background(if (selected) SdmGold else Color.Transparent)
                    .border(1.dp, if (selected) SdmGold else SdmMuted.copy(alpha = .45f), shape)
                    .selectable(selected, role = Role.RadioButton) {
                        custom = preset == null
                        if (preset != null) change(preset)
                    }, contentAlignment = Alignment.Center) {
                    Text(label, color = if (selected) Color.Black else SdmText, fontSize = 12.sp,
                        fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
        AnimatedVisibility(custom, enter = expandVertically(expandFrom = Alignment.Top),
            exit = shrinkVertically(shrinkTowards = Alignment.Top)) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThresholdStep(false, level > 1) { change((level - 1).coerceAtLeast(1)) }
                Column(Modifier.weight(1f)) {
                    Slider(value = level.toFloat(), onValueChange = { change(it.roundToInt()) },
                        valueRange = 1f..95f, steps = 93,
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Battery level" },
                        thumb = { Box(Modifier.size(18.dp).background(SdmGoldHigh, CircleShape)) },
                        track = {
                            Box(Modifier.fillMaxWidth().height(4.dp).background(SdmMuted.copy(alpha = .55f), CircleShape)) {
                                Box(Modifier.fillMaxWidth((level - 1) / 94f).fillMaxHeight().background(SdmGold, CircleShape))
                            }
                        })
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("1%", fontSize = 11.sp, color = SdmMuted)
                        Text("95%", fontSize = 11.sp, color = SdmMuted)
                    }
                }
                ThresholdStep(true, level < 95) { change((level + 1).coerceAtMost(95)) }
            }
        }
    }
}

@Composable
private fun ThresholdStep(increase: Boolean, enabled: Boolean, click: () -> Unit) {
    Box(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp))
        .semantics { contentDescription = if (increase) "Increase by 1%" else "Decrease by 1%" }
        .clickable(enabled = enabled, role = Role.Button, onClick = click), contentAlignment = Alignment.Center) {
        Box(Modifier.size(36.dp).background(SdmSurfaceAlt, RoundedCornerShape(10.dp))
            .border(1.dp, SdmLine, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
            Text(if (increase) "+" else "−", color = if (enabled) SdmGoldHigh else SdmMuted, fontSize = 21.sp)
        }
    }
}
