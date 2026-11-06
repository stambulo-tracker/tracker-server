package com.stambulo.tracker.tracker

import kotlinx.serialization.Serializable

@Serializable
data class Tracker(
    val deviceId: String,
    val name: String,
    val trackingMode: TrackingMode = TrackingMode.IDLE,
    val connectionStatus: ConnectionStatus = ConnectionStatus.OFFLINE,
    val lastSeenAt: Long? = null,
    val lastObservedAt: Long? = null,
    val lastLocationAt: Long? = null,
    val batteryLevel: Int? = null,
    val appVersion: String? = null
)

@Serializable
enum class TrackingMode {
    IDLE,
    COARSE,
    MEDIUM,
    PRECISE
}

@Serializable
enum class ConnectionStatus {
    ONLINE,
    CONNECTION_LOST,
    OFFLINE
}
