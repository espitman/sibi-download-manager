package com.espitman.sdm.domain

import org.json.JSONObject

internal enum class SubmissionStart(val startNow: Boolean, val hold: Boolean) {
    NOW(true, false), QUEUE(false, false), HOLD(false, true);

    companion object {
        fun fromChoice(startNow: Boolean) = if (startNow) NOW else QUEUE

        fun decode(input: JSONObject, defaultNow: Boolean? = null): SubmissionStart {
            if (input.has("startMode")) {
                require(!input.has("startNow")) { "Conflicting start options" }
                return when (input.getString("startMode")) {
                    "now" -> NOW
                    "queue" -> QUEUE
                    else -> throw IllegalArgumentException("Invalid start option")
                }
            }
            // Legacy clients used false for a deliberate pause, even with a schedule.
            val start = if (input.has("startNow")) input.getBoolean("startNow") else requireNotNull(defaultNow)
            return if (start) NOW else HOLD
        }
    }
}
