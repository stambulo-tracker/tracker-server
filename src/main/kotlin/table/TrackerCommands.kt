package com.stambulo.tracker.table

import org.jetbrains.exposed.v1.core.Table

object TrackerCommands : Table("tracker_commands") {

    val id = long("id").autoIncrement()

    val deviceId = varchar("device_id", 150)

    val type = varchar("type", 20)

    val status = varchar("status", 20)
        .default("PENDING")

    val createdAt = long("created_at")

    val deliveredAt = long("delivered_at").nullable()

    val executedAt = long("executed_at").nullable()

    val completedAt = long("completed_at").nullable()

    override val primaryKey = PrimaryKey(id)
}
