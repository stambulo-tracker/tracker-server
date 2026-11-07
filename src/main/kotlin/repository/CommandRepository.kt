package com.stambulo.tracker.repository

import com.stambulo.tracker.table.TrackerCommands
import com.stambulo.tracker.table.Trackers
import com.stambulo.tracker.tracker.TrackerCommand
import com.stambulo.tracker.tracker.TrackerCommandStatus
import com.stambulo.tracker.tracker.TrackerCommandType
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.slf4j.LoggerFactory

class CommandRepository {

    private val logger = LoggerFactory.getLogger(CommandRepository::class.java)

    fun create(deviceId: String, type: TrackerCommandType): Long {
        val commandId = transaction {
            lockDeviceForCurrentTransaction(deviceId)
            if (!Trackers.selectAll().where { Trackers.deviceId eq deviceId }.any()) {
                throw CommandTrackerNotFoundException(deviceId)
            }
            insertCommand(deviceId, type)
        }

        logger.info(
            "Command created: commandId={} deviceId={} type={}",
            commandId,
            deviceId,
            type
        )

        return commandId
    }

    internal fun createSafetyStopIfStale(deviceId: String, olderThanMillis: Long): Boolean {
        return transaction {
            lockDeviceForCurrentTransaction(deviceId)
            val threshold = System.currentTimeMillis() - olderThanMillis
            val stillStale = Trackers.selectAll().where {
                (Trackers.deviceId eq deviceId) and staleActiveTracker(threshold)
            }.any()
            if (!stillStale || hasActiveStopInTransaction(deviceId)) return@transaction false

            insertCommand(deviceId, TrackerCommandType.STOP)
            true
        }
    }

    private fun insertCommand(deviceId: String, type: TrackerCommandType): Long {
        val now = System.currentTimeMillis()
        TrackerCommands.update(where = {
            (TrackerCommands.deviceId eq deviceId) and
                    ((TrackerCommands.status eq "PENDING") or (TrackerCommands.status eq "DELIVERED"))
        }) {
            it[status] = "SUPERSEDED"
            it[completedAt] = now
        }

        val result = TrackerCommands.insert {
            it[TrackerCommands.deviceId] = deviceId
            it[TrackerCommands.type] = type.name
            it[status] = "PENDING"
            it[createdAt] = now
        }

        return result[TrackerCommands.id]
    }

    fun getPendingForDevice(deviceId: String): TrackerCommand? {
        return transaction {
            lockDeviceForCurrentTransaction(deviceId)
            val command = TrackerCommands
                .selectAll()
                .where {
                    (TrackerCommands.deviceId eq deviceId) and
                            ((TrackerCommands.status eq "PENDING") or (TrackerCommands.status eq "DELIVERED"))
                }
                .orderBy(TrackerCommands.createdAt to SortOrder.DESC)
                .limit(1)
                .map { row ->
                    TrackerCommand(
                        id = row[TrackerCommands.id],
                        deviceId = row[TrackerCommands.deviceId],
                        type = TrackerCommandType.valueOf(row[TrackerCommands.type]),
                        status = TrackerCommandStatus.valueOf(row[TrackerCommands.status]),
                        createdAt = row[TrackerCommands.createdAt],
                        deliveredAt = row[TrackerCommands.deliveredAt],
                        executedAt = row[TrackerCommands.executedAt],
                        completedAt = row[TrackerCommands.completedAt]
                    )
                }
                .singleOrNull()

            command?.id?.let { commandId ->
                val deliveredAt = System.currentTimeMillis()

                TrackerCommands.update({ TrackerCommands.id eq commandId }) {
                    it[status] = "DELIVERED"
                    it[TrackerCommands.deliveredAt] = deliveredAt
                }

                logger.info(
                    "Command delivered: commandId={} deviceId={} type={}",
                    commandId,
                    command.deviceId,
                    command.type,
                )

                command.copy(
                    status = TrackerCommandStatus.DELIVERED,
                    deliveredAt = deliveredAt
                )
            }
        }
    }

    fun acknowledge(
        commandId: Long,
        success: Boolean
    ): Boolean {
        var deviceId: String? = null
        var type: TrackerCommandType? = null
        var newTrackingMode: String? = null

        val acknowledged = transaction {
            // Identify the device without locking the row, then read state under its lock.
            val commandDeviceId = TrackerCommands.select(TrackerCommands.deviceId)
                .where { TrackerCommands.id eq commandId }
                .singleOrNull()
                ?.get(TrackerCommands.deviceId)
            val command = commandDeviceId?.let {
                lockDeviceForCurrentTransaction(it)
                TrackerCommands.selectAll()
                    .where { TrackerCommands.id eq commandId }
                    .singleOrNull()
            }

            if (command == null) {
                logger.warn(
                    "Command ACK ignored: commandId={} reason=command_not_found",
                    commandId
                )
                return@transaction false
            }

            if (command[TrackerCommands.status] != "DELIVERED") {
                logger.warn(
                    "Command ACK ignored: commandId={} reason=invalid_status status={}",
                    commandId,
                    command[TrackerCommands.status]
                )
                return@transaction false
            }

            val acknowledgedDeviceId = command[TrackerCommands.deviceId]
            deviceId = acknowledgedDeviceId
            type = TrackerCommandType.valueOf(command[TrackerCommands.type])
            val now = System.currentTimeMillis()

            TrackerCommands.update({ TrackerCommands.id eq commandId }) {
                it[status] = if (success) "EXECUTED" else "FAILED"
                it[executedAt] = now
                it[completedAt] = now
            }

            if (success) {
                newTrackingMode = when (type) {
                    TrackerCommandType.COARSE -> "COARSE"
                    TrackerCommandType.MEDIUM -> "MEDIUM"
                    TrackerCommandType.PRECISE -> "PRECISE"
                    TrackerCommandType.STOP -> "IDLE"
                }

                Trackers.update({ Trackers.deviceId eq acknowledgedDeviceId }) {
                    it[trackingMode] = newTrackingMode
                }
            }

            true
        }

        if (acknowledged) {
            if (success) {
                logger.info(
                    "Command executed: commandId={} deviceId={} type={}",
                    commandId,
                    deviceId,
                    type,
                )

                logger.info(
                    "Tracking mode changed: deviceId={} mode={}",
                    deviceId,
                    newTrackingMode,
                )
            } else {
                logger.warn(
                    "Command failed: commandId={} deviceId={} type={}",
                    commandId,
                    deviceId,
                    type,
                )
            }
        }

        return acknowledged
    }

    fun hasActiveStop(deviceId: String): Boolean =
        transaction { hasActiveStopInTransaction(deviceId) }

    private fun hasActiveStopInTransaction(deviceId: String): Boolean =
        TrackerCommands.selectAll()
            .where {
                (TrackerCommands.deviceId eq deviceId) and (TrackerCommands.type eq "STOP") and
                    ((TrackerCommands.status eq "PENDING") or (TrackerCommands.status eq "DELIVERED"))
            }
            .limit(1)
            .any()
}

internal class CommandTrackerNotFoundException(deviceId: String) :
    NoSuchElementException("Tracker not found: $deviceId")
