package com.espitman.sdm.download

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import com.espitman.sdm.data.settings.BatteryRules
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class BatterySample(val percent: Int?, val plugged: Boolean)

internal data class BatteryDecision(val blocked: Boolean, val low: Boolean)

internal fun BatteryRules.evaluate(sample: BatterySample, wasLow: Boolean): BatteryDecision {
    val low = pauseLow && when (val level = sample.percent) {
        null -> wasLow
        else -> level <= threshold || (wasLow && level < threshold + 5)
    }
    return BatteryDecision(!sample.plugged && (chargingOnly || low), low)
}

/** Application lifetime, shared by the queue and service. Keep the low latch while charging. */
internal class BatteryMonitor(context: Context, initial: BatteryRules) {
    private val prefs = context.getSharedPreferences("battery_policy", Context.MODE_PRIVATE)
    private var rules = initial
    private var low = initial.pauseLow && prefs.getInt("low_threshold", -1) == initial.threshold
    private var sample = BatterySample(null, false)
    private val mutableBlocked = MutableStateFlow(false)
    val blocked = mutableBlocked.asStateFlow()

    init {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = read(intent)
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED)?.let(::read)
        update(initial)
    }

    @Synchronized private fun read(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 0)
        sample = BatterySample(if (scale > 0 && level in 0..scale) level * 100 / scale else null,
            intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
        update(rules)
    }

    @Synchronized fun update(next: BatteryRules) {
        val decision = next.evaluate(sample, low && rules.threshold == next.threshold)
        if (decision.low != low || rules.threshold != next.threshold || rules.pauseLow != next.pauseLow) {
            prefs.edit().putInt("low_threshold", if (decision.low) next.threshold else -1).apply()
        }
        rules = next
        low = decision.low
        mutableBlocked.value = decision.blocked
    }
}
