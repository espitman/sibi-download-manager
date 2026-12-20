package com.espitman.sdm.domain

import org.json.JSONObject

/** COMPLETED is represented by DownloadState.COMPLETED, committed with the final destination. */
enum class PublicationPhase(val usbWait: Boolean = false) {
    RECEIVED, WAITING, COPYING, VERIFYING,
    WAITING_USB(true), USB_ACCESS(true), USB_READ_ONLY(true), USB_SPACE(true), USB_FOLDER(true), USB_READY(true)
}

data class Publication(
    val phase: PublicationPhase,
    val bytes: Long,
    val restart: Boolean,
    val fileKey: String?,
    val document: String? = null,
    val displayName: String? = null,
) {
    init {
        require(bytes >= 0)
        require((document == null) == (displayName == null))
        require(phase != PublicationPhase.COPYING || document != null)
    }

    internal fun encode(): String = JSONObject().put("phase", phase.name).put("bytes", bytes)
        .put("restart", restart).put("key", fileKey).put("document", document).put("name", displayName).toString()

    internal companion object {
        fun decode(text: String): Publication {
            val row = JSONObject(text)
            return Publication(PublicationPhase.valueOf(row.getString("phase")), row.getLong("bytes"),
                row.getBoolean("restart"), row.optString("key").ifEmpty { null },
                row.optString("document").ifEmpty { null }, row.optString("name").ifEmpty { null })
        }
    }
}

internal fun Download.finishPublication(now: Long): Download {
    val step = requireNotNull(publication)
    require(step.phase == PublicationPhase.VERIFYING)
    require((destinationTreeUri == null) == (step.document == null))
    val target = copy(publication = null, downloadedBytes = step.bytes,
        destinationPath = step.document ?: destinationPath, fileName = step.displayName ?: fileName)
    return DownloadStateMachine.transition(target, DownloadState.COMPLETED, maxOf(now, updatedAtEpochMillis))
}
