package com.stambulo.tracker.tracker

import kotlinx.serialization.Serializable

@Serializable
data class TrackerHeartbeat(
    val deviceId: String,
    val name: String,
    val batteryLevel: Int? = null,
    val appVersion: String? = null
) {
    fun validate(): String? {
        if (deviceId.isBlank()) {
            return "deviceId must not be blank"
        }

        if (name.isBlank()) {
            return "name must not be blank"
        }

        if (batteryLevel != null && batteryLevel !in 0..100) {
            return "batteryLevel must be between 0 and 100"
        }

        if (appVersion != null && appVersion.isBlank()) {
            return "appVersion must not be blank"
        }

        return null
    }
}
