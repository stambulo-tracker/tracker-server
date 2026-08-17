package com.stambulo.tracker.model

import kotlinx.serialization.Serializable

@Serializable
data class LocationPoint(
    val deviceId: String,
    val latitude: Double,
    val longitude: Double,
    val accuracy: Float? = null,
    val timestamp: Long
) {
    fun validate(): String? {
        if (deviceId.isBlank()) {
            return "deviceId must not be blank"
        }

        if (latitude !in -90.0..90.0) {
            return "latitude must be between -90 and 90"
        }

        if (longitude !in -180.0..180.0) {
            return "longitude must be between -180 and 180"
        }

        if (accuracy != null && accuracy < 0f) {
            return "accuracy must be greater than or equal to 0"
        }

        if (timestamp <= 0) {
            return "timestamp must be greater than 0"
        }

        return null
    }
}
