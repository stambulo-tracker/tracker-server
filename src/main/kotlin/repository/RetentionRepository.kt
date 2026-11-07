package com.stambulo.tracker.repository

import java.sql.Connection
import javax.sql.DataSource

data class RetentionCounts(
    val locationPoints: Long = 0,
    val commands: Long = 0,
    val trackers: Long = 0,
) {
    operator fun plus(other: RetentionCounts) = RetentionCounts(
        locationPoints = locationPoints + other.locationPoints,
        commands = commands + other.commands,
        trackers = trackers + other.trackers,
    )
}

class RetentionRepository(
    private val dataSource: DataSource,
) {
    fun countCandidates(cutoffMillis: Long): RetentionCounts = dataSource.connection.use { connection ->
        RetentionCounts(
            locationPoints = connection.count("SELECT COUNT(*) FROM location_points WHERE timestamp < ?", cutoffMillis),
            commands = connection.count(
                """
                SELECT COUNT(*) FROM tracker_commands
                WHERE status IN ('EXECUTED', 'FAILED', 'SUPERSEDED')
                  AND completed_at IS NOT NULL
                  AND completed_at < ?
                """.trimIndent(),
                cutoffMillis,
            ),
            trackers = connection.count(
                "SELECT COUNT(*) FROM trackers WHERE last_seen_at IS NOT NULL AND last_seen_at < ?",
                cutoffMillis,
            ),
        )
    }

    fun deleteLocationPointsBatch(cutoffMillis: Long, batchSize: Int): Int =
        dataSource.connection.use { connection ->
            connection.prepareStatement(
                """
                DELETE FROM location_points
                WHERE id IN (
                    SELECT id FROM location_points
                    WHERE timestamp < ?
                    ORDER BY id
                    LIMIT ?
                    FOR UPDATE SKIP LOCKED
                )
                """.trimIndent(),
            ).use { statement ->
                statement.setLong(1, cutoffMillis)
                statement.setInt(2, batchSize)
                statement.executeUpdate()
            }
        }

    fun deleteCompletedCommandsBatch(cutoffMillis: Long, batchSize: Int): Int =
        dataSource.connection.use { connection ->
            connection.prepareStatement(
                """
                DELETE FROM tracker_commands
                WHERE id IN (
                    SELECT id FROM tracker_commands
                    WHERE status IN ('EXECUTED', 'FAILED', 'SUPERSEDED')
                      AND completed_at IS NOT NULL
                      AND completed_at < ?
                    ORDER BY id
                    LIMIT ?
                    FOR UPDATE SKIP LOCKED
                )
                """.trimIndent(),
            ).use { statement ->
                statement.setLong(1, cutoffMillis)
                statement.setInt(2, batchSize)
                statement.executeUpdate()
            }
        }

    /** Deletes one bounded group of stale trackers and all dependencies atomically. */
    fun deleteTrackersBatch(cutoffMillis: Long, batchSize: Int): RetentionCounts =
        dataSource.connection.use { connection ->
            connection.autoCommit = false
            try {
                val candidates = connection.prepareStatement(
                    """
                    SELECT device_id
                    FROM trackers
                    WHERE last_seen_at IS NOT NULL AND last_seen_at < ?
                    ORDER BY id
                    LIMIT ?
                    """.trimIndent(),
                ).use { statement ->
                    statement.setLong(1, cutoffMillis)
                    statement.setInt(2, batchSize)
                    statement.executeQuery().use { resultSet ->
                        buildList {
                            while (resultSet.next()) add(resultSet.getString(1))
                        }
                    }
                }

                if (candidates.isEmpty()) {
                    connection.commit()
                    return@use RetentionCounts()
                }

                // All writers use advisory lock first and then touch Tracker rows.
                // Keep this exact order to avoid deadlocks with heartbeat/commands/locations.
                candidates.map(::deviceLockKey).distinct().sorted().forEach { connection.lockDevice(it) }
                val candidatePlaceholders = candidates.joinToString(",") { "?" }
                val deviceIds = connection.prepareStatement(
                    """
                    SELECT device_id
                    FROM trackers
                    WHERE device_id IN ($candidatePlaceholders)
                      AND last_seen_at IS NOT NULL AND last_seen_at < ?
                    FOR UPDATE
                    """.trimIndent(),
                ).use { statement ->
                    candidates.forEachIndexed { index, deviceId -> statement.setString(index + 1, deviceId) }
                    statement.setLong(candidates.size + 1, cutoffMillis)
                    statement.executeQuery().use { resultSet ->
                        buildList {
                            while (resultSet.next()) add(resultSet.getString(1))
                        }
                    }
                }
                if (deviceIds.isEmpty()) {
                    connection.commit()
                    return@use RetentionCounts()
                }
                val placeholders = deviceIds.joinToString(",") { "?" }
                val locations = connection.deleteForDevices("DELETE FROM location_points WHERE device_id IN ($placeholders)", deviceIds)
                val commands = connection.deleteForDevices("DELETE FROM tracker_commands WHERE device_id IN ($placeholders)", deviceIds)
                val trackers = connection.deleteForDevices("DELETE FROM trackers WHERE device_id IN ($placeholders)", deviceIds)
                connection.commit()
                RetentionCounts(locations.toLong(), commands.toLong(), trackers.toLong())
            } catch (error: Exception) {
                connection.rollback()
                throw error
            }
        }

    private fun Connection.count(sql: String, cutoffMillis: Long): Long =
        prepareStatement(sql).use { statement ->
            statement.setLong(1, cutoffMillis)
            statement.executeQuery().use { resultSet ->
                resultSet.next()
                resultSet.getLong(1)
            }
        }

    private fun Connection.lockDevice(key: Long) {
        prepareStatement("SELECT pg_advisory_xact_lock(?)").use { statement ->
            statement.setLong(1, key)
            statement.execute()
        }
    }

    private fun Connection.deleteForDevices(sql: String, deviceIds: List<String>): Int =
        prepareStatement(sql).use { statement ->
            deviceIds.forEachIndexed { index, deviceId -> statement.setString(index + 1, deviceId) }
            statement.executeUpdate()
        }
}
