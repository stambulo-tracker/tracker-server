package com.stambulo.tracker.tracker

import kotlinx.serialization.Serializable

@Serializable
data class TrackerCommand(
    val id: Long? = null,
    val deviceId: String,
    val type: TrackerCommandType,
    val status: TrackerCommandStatus = TrackerCommandStatus.PENDING,
    val createdAt: Long,
    val deliveredAt: Long? = null,
    val executedAt: Long? = null,
    val completedAt: Long? = null
)

@Serializable
enum class TrackerCommandType {
    COARSE,
    MEDIUM,
    PRECISE,
    STOP
}

@Serializable
enum class TrackerCommandStatus {
    PENDING,
    DELIVERED,
    EXECUTED,
    FAILED,
    SUPERSEDED
}
