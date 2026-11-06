package com.stambulo.tracker.repository

import com.stambulo.tracker.model.LocationPoint
import com.stambulo.tracker.table.LocationPoints
import com.stambulo.tracker.table.Trackers
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.slf4j.LoggerFactory

class LocationRepository {

    private val logger = LoggerFactory.getLogger(LocationRepository::class.java)

    fun findAll(): List<LocationPoint> {
        return transaction {
            LocationPoints
                .selectAll()
                .orderBy(LocationPoints.timestamp to SortOrder.ASC)
                .map { row ->
                    LocationPoint(
                        deviceId = row[LocationPoints.deviceId],
                        latitude = row[LocationPoints.latitude],
                        longitude = row[LocationPoints.longitude],
                        accuracy = row[LocationPoints.accuracy],
                        timestamp = row[LocationPoints.timestamp]
                    )
                }
        }
    }

    fun save(point: LocationPoint) {
        transaction {
            lockDeviceForCurrentTransaction(point.deviceId)
            val trackerExists = Trackers
                .selectAll()
                .where { Trackers.deviceId eq point.deviceId }
                .limit(1)
                .any()
            if (!trackerExists) return@transaction
            LocationPoints.insert {
                it[deviceId] = point.deviceId
                it[latitude] = point.latitude
                it[longitude] = point.longitude
                it[accuracy] = point.accuracy
                it[timestamp] = point.timestamp
            }
        }

        logger.info(
            "Location saved: deviceId={} latitude={} longitude={} accuracy={}",
            point.deviceId,
            point.latitude,
            point.longitude,
            point.accuracy,
        )
    }

    fun findByDevice(deviceId: String): List<LocationPoint> {
        return transaction {
            LocationPoints
                .selectAll()
                .where { LocationPoints.deviceId eq deviceId }
                .orderBy(LocationPoints.timestamp to SortOrder.ASC)
                .map { row ->
                    LocationPoint(
                        deviceId = row[LocationPoints.deviceId],
                        latitude = row[LocationPoints.latitude],
                        longitude = row[LocationPoints.longitude],
                        accuracy = row[LocationPoints.accuracy],
                        timestamp = row[LocationPoints.timestamp]
                    )
                }
        }
    }

    fun findRecentByDevice(
        deviceId: String,
        sinceTimestamp: Long
    ): List<LocationPoint> {
        return transaction {
            LocationPoints
                .selectAll()
                .where {
                    (LocationPoints.deviceId eq deviceId) and
                            (LocationPoints.timestamp greaterEq sinceTimestamp)
                }
                .orderBy(LocationPoints.timestamp to SortOrder.ASC)
                .map { row ->
                    LocationPoint(
                        deviceId = row[LocationPoints.deviceId],
                        latitude = row[LocationPoints.latitude],
                        longitude = row[LocationPoints.longitude],
                        accuracy = row[LocationPoints.accuracy],
                        timestamp = row[LocationPoints.timestamp]
                    )
                }
        }
    }
}
