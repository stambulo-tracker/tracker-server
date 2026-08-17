package com.stambulo.tracker.table

import org.jetbrains.exposed.v1.core.Table

object LocationPoints : Table("location_points") {

    val id = integer("id").autoIncrement()

    val deviceId = varchar("device_id", 100)

    val latitude = double("latitude")

    val longitude = double("longitude")

    val accuracy = float("accuracy").nullable()

    val timestamp = long("timestamp")

    override val primaryKey = PrimaryKey(id)
}
