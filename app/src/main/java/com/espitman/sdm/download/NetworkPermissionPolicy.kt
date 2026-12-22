package com.espitman.sdm.download

object NetworkPermissionPolicy {
    const val ACCESS_NETWORK_STATE = "android.permission.ACCESS_NETWORK_STATE"

    val ALLOWED_MANIFEST_PERMISSIONS = setOf(
        "android.permission.INTERNET",
        "android.permission.USE_FINGERPRINT",
        ACCESS_NETWORK_STATE,
        "android.permission.WAKE_LOCK",
        "android.permission.POST_NOTIFICATIONS",
        "android.permission.FOREGROUND_SERVICE",
        "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
        "android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE",
        // Required prerequisite for the LAN panel's connectedDevice foreground service.
        "android.permission.CHANGE_NETWORK_STATE",
        "android.permission.RECEIVE_BOOT_COMPLETED",
        "android.permission.SCHEDULE_EXACT_ALARM",
    )

    val DISALLOWED_BROAD_PERMISSIONS = setOf(
        "android.permission.CHANGE_WIFI_STATE",
        "android.permission.ACCESS_WIFI_STATE",
        "android.permission.NEARBY_WIFI_DEVICES",
        "android.permission.READ_EXTERNAL_STORAGE",
        "android.permission.WRITE_EXTERNAL_STORAGE",
        "android.permission.MANAGE_EXTERNAL_STORAGE",
        "android.permission.MANAGE_DOCUMENTS",
    )
}
