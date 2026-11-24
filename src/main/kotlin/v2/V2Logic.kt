package com.stambulo.tracker.v2

import java.time.Instant
import java.util.UUID

internal fun canonicalId(value: String): String? = runCatching {
    UUID.fromString(value).toString().takeIf { it == value.lowercase() }
}.getOrNull()

/** Each canonical UUID has exactly one result. Conflicting input is never persisted. */
internal fun processPoints(points: List<Point>, process: (Point) -> String?): SyncResult {
    val acknowledged = mutableListOf<String>()
    val rejected = linkedMapOf<String, String>()
    val groups = points.groupBy { canonicalId(it.id) ?: it.id }
    for ((id, group) in groups) {
        val normalized = group.map { it.copy(id = id) }
        val reason = if (normalized.distinct().size != 1) "batch_id_conflict" else process(normalized.first())
        if (reason == null) acknowledged.add(id) else rejected[id] = reason
    }
    return SyncResult(acknowledged, rejected)
}

internal fun pointValidation(point: Point, now: Instant): String? = when {
    canonicalId(point.id) == null -> "invalid_id"
    runCatching { Instant.parse(point.measuredAt) }.getOrNull() == null -> "invalid_measured_at"
    Instant.parse(point.measuredAt) > now.plusSeconds(300) -> "future_timestamp"
    Instant.parse(point.measuredAt).nano % 1000 != 0 -> "invalid_timestamp_precision"
    !point.latitude.isFinite() || point.latitude !in -90.0..90.0 || !point.longitude.isFinite() || point.longitude !in -180.0..180.0 -> "invalid_coordinates"
    point.accuracy != null && (!point.accuracy.isFinite() || point.accuracy < 0) -> "invalid_accuracy"
    else -> null
}

internal fun sortDevices(devices: List<Device>): List<Device> = devices.sortedWith { a, b ->
    when {
        a.online != b.online -> if (a.online) -1 else 1
        a.online -> compareValues(a.name.lowercase(), b.name.lowercase()).takeIf { it != 0 } ?: a.deviceId.compareTo(b.deviceId)
        else -> Instant.parse(b.lastLocationAt).compareTo(Instant.parse(a.lastLocationAt)).takeIf { it != 0 } ?: a.deviceId.compareTo(b.deviceId)
    }
}

/** Null means acknowledged; an unknown expired point is never inserted again. */
internal fun processPoint(point: Point, now: Instant, retentionCutoff: Instant, lookup: () -> String?, insert: () -> Unit): String? {
    pointValidation(point, now)?.let { return it }
    val existing = lookup()
    if (existing != null) return if (existing == "acknowledged") null else existing
    if (Instant.parse(point.measuredAt) < retentionCutoff) return "expired"
    insert()
    return when (val saved = lookup()) {
        "acknowledged" -> null
        null -> throw IllegalStateException("Location disappeared during synchronization")
        else -> saved
    }
}

internal const val UPSERT_DEVICE_SQL = """INSERT INTO devices(device_id, default_name, last_seen_at, battery_level) VALUES (?, ?, ?, ?) ON CONFLICT (device_id) DO UPDATE SET default_name=EXCLUDED.default_name, last_seen_at=GREATEST(devices.last_seen_at, EXCLUDED.last_seen_at), battery_level=COALESCE(EXCLUDED.battery_level,devices.battery_level)"""

