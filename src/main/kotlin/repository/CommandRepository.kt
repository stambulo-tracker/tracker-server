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
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update

class CommandRepository {

    fun create(
        deviceId: String,
        type: TrackerCommandType
    ): Long {
        val now = System.currentTimeMillis()

        return transaction {
            TrackerCommands.update({
                (TrackerCommands.deviceId eq deviceId) and
                        (TrackerCommands.status eq "PENDING")
            }) {
                it[status] = "SUPERSEDED"
            }

            val result = TrackerCommands.insert  {
                it[TrackerCommands.deviceId] = deviceId
                it[TrackerCommands.type] = type.name
                it[status] = "PENDING"
                it[createdAt] = now
            }

            result[TrackerCommands.id]
        }
    }

    fun getPendingForDevice(deviceId: String): TrackerCommand? {
        return transaction {
            val command = TrackerCommands
                .selectAll()
                .where {
                    (TrackerCommands.deviceId eq deviceId) and
                            (TrackerCommands.status eq "PENDING")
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
                        executedAt = row[TrackerCommands.executedAt]
                    )
                }
                .singleOrNull()

            command?.id?.let { commandId ->
                val deliveredAt = System.currentTimeMillis()

                TrackerCommands.update({ TrackerCommands.id eq commandId }) {
                    it[status] = "DELIVERED"
                    it[TrackerCommands.deliveredAt] = deliveredAt
                }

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
        val now = System.currentTimeMillis()

        return transaction {
            val command = TrackerCommands
                .selectAll()
                .where { TrackerCommands.id eq commandId }
                .limit(1)
                .singleOrNull()

            if (command == null) {
                return@transaction false
            }

            if (command[TrackerCommands.status] != "DELIVERED") {
                return@transaction false
            }

            val deviceId = command[TrackerCommands.deviceId]
            val type = TrackerCommandType.valueOf(command[TrackerCommands.type])

            TrackerCommands.update({ TrackerCommands.id eq commandId }) {
                it[status] = if (success) "EXECUTED" else "FAILED"
                it[executedAt] = now
            }

            if (success) {
                val newTrackingMode = when (type) {
                    TrackerCommandType.COARSE -> "COARSE"
                    TrackerCommandType.MEDIUM -> "MEDIUM"
                    TrackerCommandType.PRECISE -> "PRECISE"
                    TrackerCommandType.STOP -> "IDLE"
                }

                Trackers.update({ Trackers.deviceId eq deviceId }) {
                    it[trackingMode] = newTrackingMode
                }
            }

            true
        }
    }

    fun hasActiveStop(deviceId: String): Boolean {
        return transaction {
            TrackerCommands
                .selectAll()
                .where {
                    (TrackerCommands.deviceId eq deviceId) and (TrackerCommands.type eq "STOP") and
                            ((TrackerCommands.status eq "PENDING") or (TrackerCommands.status eq "DELIVERED"))
                }
                .limit(1)
                .any()
        }
    }
}
