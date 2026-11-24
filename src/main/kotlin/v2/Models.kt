package com.stambulo.tracker.v2

import kotlinx.serialization.Serializable

@Serializable data class Point(val id: String, val latitude: Double, val longitude: Double, val accuracy: Float? = null, val measuredAt: String)
@Serializable data class Sync(val deviceId: String, val defaultName: String, val batteryLevel: Int? = null, val locations: List<Point> = emptyList())
@Serializable data class SyncResult(val acknowledged: List<String>, val rejected: Map<String, String>)
@Serializable data class Rename(val name: String)
@Serializable data class Device(val deviceId: String, val name: String, val batteryLevel: Int?, val lastSeenAt: String, val online: Boolean, val lastLocationAt: String)
@Serializable data class History(val locations: List<Point>, val nextCursor: String? = null)


