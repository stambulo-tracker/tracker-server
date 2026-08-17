package com.stambulo.tracker.table

import org.jetbrains.exposed.v1.core.Table

object Trackers : Table("trackers") {
    val id = integer("id").autoIncrement()
    val deviceId = varchar("device_id", 150).uniqueIndex()
    val name = varchar("name", 100)

    val trackingMode = varchar("tracking_mode", 20)
        .default("IDLE")

    val connectionStatus = varchar("connection_status", 20)
        .default("OFFLINE")

    val lastSeenAt = long("last_seen_at").nullable()
    val lastObservedAt = long("last_observed_at").nullable()

    val batteryLevel = integer("battery_level").nullable()
    val appVersion = varchar("app_version", 50).nullable()

    override val primaryKey = PrimaryKey(id)
}
