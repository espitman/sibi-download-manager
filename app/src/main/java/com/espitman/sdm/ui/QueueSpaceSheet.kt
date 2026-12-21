package com.espitman.sdm.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.espitman.sdm.storage.*
import com.espitman.sdm.ui.theme.*
import kotlinx.coroutines.CancellationException

internal data class SpaceSection(val title: String, val values: List<Pair<String, String>>, val warning: String?)
internal data class QueueSpaceReport(val summary: String, val sections: List<SpaceSection>)

internal fun queueSpaceReport(snapshot: QueueSpaceSnapshot): QueueSpaceReport {
    fun bytes(value: Long?) = value?.let(::formatBytes) ?: "Unknown"
    val sections = snapshot.volumes.map { volume ->
        val title = when {
            volume.volume == PHONE_VOLUME -> "Phone"
            volume.volume.contains("://") -> volume.folders.firstOrNull()?.first ?: "Selected storage"
            else -> "Storage · ${volume.volume.uppercase()}"
        }
        val warning = when {
            volume.additionalPeak == null -> "Full space requirement unknown"
            volume.free == null -> "Free space unavailable"
            volume.free < volume.additionalPeak -> "Short by ${bytes(volume.additionalPeak - volume.free)}"
            else -> null
        }
        SpaceSection(title, buildList {
            if (volume.volume in snapshot.capacities) add("Capacity" to bytes(snapshot.capacities[volume.volume]))
            add("Free now" to bytes(volume.free))
            add("Additional space needed" to bytes(volume.additionalPeak))
            add("Peak temporary files" to bytes(volume.temporaryPeak))
            add("Final files" to bytes(volume.finalSize))
            if (volume.folders.size > 1 || volume.folders.firstOrNull()?.first != title)
                volume.folders.forEach { (name, size) -> add(name to bytes(size)) }
        }, warning)
    }
    val summary = if (snapshot.count == 0) "Queue is empty" else
        "${snapshot.count} in queue · Peak estimate includes merging and copying. Existing parts are already counted."
    return QueueSpaceReport(summary, sections)
}

internal suspend fun loadQueueSpace(context: Context): QueueSpaceReport = try {
    queueSpaceReport(readQueueSpace(context))
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    QueueSpaceReport("Could not check storage. Try again.", emptyList())
}

@Composable
internal fun QueueSpaceSheet(dismiss: () -> Unit) {
    val context = LocalContext.current
    var revision by remember { mutableIntStateOf(0) }
    val report by produceState<QueueSpaceReport?>(null, revision) {
        value = null
        value = loadQueueSpace(context)
    }
    SettingsSheet(SdmIcons.FolderPlain, "DOWNLOADS", "Queue storage", report?.summary ?: "Checking storage…", dismiss, true) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            report?.sections?.forEach { section ->
                Column(Modifier.fillMaxWidth().padding(top = 12.dp).background(SdmSurface, RoundedCornerShape(14.dp)).padding(14.dp)) {
                    Text(section.title, color = SdmGoldHigh, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    section.values.forEach { (label, value) ->
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(label, color = SdmMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                            Text(value, color = SdmText, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    section.warning?.let { Text(it, color = SdmDanger, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp)) }
                }
            }
        }
        Text("Refresh", color = SdmGoldHigh, fontWeight = FontWeight.Bold, fontSize = 13.sp,
            modifier = Modifier.clickable(enabled = report != null) { revision++ }.padding(top = 16.dp, bottom = 6.dp))
    }
}
