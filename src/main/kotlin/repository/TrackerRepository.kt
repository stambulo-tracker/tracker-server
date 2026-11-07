package com.stambulo.tracker.repository

import com.stambulo.tracker.table.Trackers
import com.stambulo.tracker.table.LocationPoints
import com.stambulo.tracker.table.TrackerCommands
import com.stambulo.tracker.tracker.ConnectionStatus
import com.stambulo.tracker.tracker.Tracker
import com.stambulo.tracker.tracker.TrackerHeartbeat
import com.stambulo.tracker.tracker.TrackingMode
import org.jetbrains.exposed.v1.core.*
import org.jetbrains.exposed.v1.core.statements.StatementType
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.slf4j.LoggerFactory

class TrackerRepository {

    private val logger = LoggerFactory.getLogger(TrackerRepository::class.java)

    fun delete(deviceId: String) {
        transaction {
            lockDeviceForCurrentTransaction(deviceId)
            LocationPoints.deleteWhere { LocationPoints.deviceId eq deviceId }
            TrackerCommands.deleteWhere { TrackerCommands.deviceId eq deviceId }
            Trackers.deleteWhere { Trackers.deviceId eq deviceId }
        }
    }

    fun heartbeat(heartbeat: TrackerHeartbeat) {
        val now = System.currentTimeMillis()

        transaction {
            lockDeviceForCurrentTransaction(heartbeat.deviceId)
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
            TransactionManager.current().exec(
                """
                SELECT
                    t.device_id,
                    t.name,
                    t.tracking_mode,
                    t.last_seen_at,
                    t.last_observed_at,
                    t.battery_level,
                    t.app_version,
                    latest.timestamp AS last_location_at
                FROM trackers t
                LEFT JOIN LATERAL (
                    SELECT lp.timestamp
                    FROM location_points lp
                    WHERE lp.device_id = t.device_id
                    ORDER BY lp.timestamp DESC
                    LIMIT 1
                ) latest ON TRUE
                """.trimIndent(),
                emptyList(),
                StatementType.SELECT
            ) { resultSet ->
                buildList {
                    while (resultSet.next()) {
                        val lastSeenAt = resultSet.getLongOrNull("last_seen_at")
                        add(
                    Tracker(
                        deviceId = resultSet.getString("device_id"),
                        name = resultSet.getString("name"),
                        trackingMode = TrackingMode.valueOf(resultSet.getString("tracking_mode")),
                        connectionStatus = resolveConnectionStatus(lastSeenAt),
                        lastSeenAt = lastSeenAt,
                        lastObservedAt = resultSet.getLongOrNull("last_observed_at"),
                        lastLocationAt = resultSet.getLongOrNull("last_location_at"),
                        batteryLevel = resultSet.getIntOrNull("battery_level"),
                        appVersion = resultSet.getString("app_version")
                    )
                        )
                    }
                }
            } ?: emptyList()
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
            lockDeviceForCurrentTransaction(deviceId)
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
                .where { staleActiveTracker(threshold) }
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

private fun java.sql.ResultSet.getLongOrNull(column: String): Long? =
    getLong(column).let { if (wasNull()) null else it }

private fun java.sql.ResultSet.getIntOrNull(column: String): Int? =
    getInt(column).let { if (wasNull()) null else it }

internal fun staleActiveTracker(threshold: Long): Op<Boolean> =
    (Trackers.lastObservedAt.isNull() or (Trackers.lastObservedAt less threshold)) and
        (Trackers.trackingMode neq "IDLE")
