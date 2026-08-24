package com.stambulo.tracker.repository

import com.stambulo.tracker.table.Trackers
import com.stambulo.tracker.tracker.ConnectionStatus
import com.stambulo.tracker.tracker.Tracker
import com.stambulo.tracker.tracker.TrackerHeartbeat
import com.stambulo.tracker.tracker.TrackingMode
import org.jetbrains.exposed.v1.core.*
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.slf4j.LoggerFactory

class TrackerRepository {

    private val logger = LoggerFactory.getLogger(TrackerRepository::class.java)

    fun heartbeat(heartbeat: TrackerHeartbeat) {
        val now = System.currentTimeMillis()

        transaction {
            val exists = Trackers
                .selectAll()
                .where { Trackers.deviceId eq heartbeat.deviceId }
                .limit(1)
                .any()

            if (exists) {
                Trackers.update({ Trackers.deviceId eq heartbeat.deviceId }) {
                    it[name] = heartbeat.name
                    it[lastSeenAt] = now
                    it[connectionStatus] = "ONLINE"
                    it[batteryLevel] = heartbeat.batteryLevel
                    it[appVersion] = heartbeat.appVersion
                }
            } else {
                Trackers.insert {
                    it[deviceId] = heartbeat.deviceId
                    it[name] = heartbeat.name
                    it[trackingMode] = "IDLE"
                    it[connectionStatus] = "ONLINE"
                    it[lastSeenAt] = now
                    it[batteryLevel] = heartbeat.batteryLevel
                    it[appVersion] = heartbeat.appVersion
                }
            }
        }

        logger.info(
            "Tracker heartbeat: deviceId={} batteryLevel={} appVersion={}",
            heartbeat.deviceId,
            heartbeat.batteryLevel,
            heartbeat.appVersion,
        )
    }

    fun findAll(): List<Tracker> {
        return transaction {
            Trackers
                .selectAll()
                .map { row ->
                    Tracker(
                        deviceId = row[Trackers.deviceId],
                        name = row[Trackers.name],
                        trackingMode = TrackingMode.valueOf(row[Trackers.trackingMode]),
                        connectionStatus = resolveConnectionStatus(row[Trackers.lastSeenAt]),
                        lastSeenAt = row[Trackers.lastSeenAt],
                        lastObservedAt = row[Trackers.lastObservedAt],
                        batteryLevel = row[Trackers.batteryLevel],
                        appVersion = row[Trackers.appVersion]
                    )
                }
        }
    }

    private fun resolveConnectionStatus(lastSeenAt: Long?): ConnectionStatus {
        if (lastSeenAt == null) {
            return ConnectionStatus.OFFLINE
        }

        val age = System.currentTimeMillis() - lastSeenAt

        return when {
            age <= 5 * 60 * 1000 -> ConnectionStatus.ONLINE
            age <= 15 * 60 * 1000 -> ConnectionStatus.CONNECTION_LOST
            else -> ConnectionStatus.OFFLINE
        }
    }

    fun markObserved(deviceId: String): Boolean {
        val now = System.currentTimeMillis()

        val observed = transaction {
            val updated = Trackers.update({ Trackers.deviceId eq deviceId }) {
                it[lastObservedAt] = now
            }

            updated > 0
        }

        if (observed) {
            logger.info(
                "Tracker observed: deviceId={}",
                deviceId
            )
        }

        return observed
    }

    fun findStaleActiveTrackers(
        olderThanMillis: Long
    ): List<Tracker> {
        val threshold = System.currentTimeMillis() - olderThanMillis

        return transaction {
            Trackers
                .selectAll()
                .where {
                    (Trackers.lastObservedAt.isNull() or (Trackers.lastObservedAt less threshold)) and
                            (Trackers.trackingMode neq "IDLE")
                }
                .map { row ->
                    Tracker(
                        deviceId = row[Trackers.deviceId],
                        name = row[Trackers.name],
                        trackingMode = TrackingMode.valueOf(row[Trackers.trackingMode]),
                        connectionStatus = resolveConnectionStatus(row[Trackers.lastSeenAt]),
                        lastSeenAt = row[Trackers.lastSeenAt],
                        lastObservedAt = row[Trackers.lastObservedAt],
                        batteryLevel = row[Trackers.batteryLevel],
                        appVersion = row[Trackers.appVersion]
                    )
                }
        }
    }
}
