package com.stambulo.tracker.repository

import org.jetbrains.exposed.v1.core.LongColumnType
import org.jetbrains.exposed.v1.core.statements.StatementType
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager

/**
 * Serializes writes for one device across server instances for the duration of the
 * current PostgreSQL transaction. A hash collision is harmless: it only serializes
 * two otherwise unrelated devices.
 */
internal fun lockDeviceForCurrentTransaction(deviceId: String) {
    TransactionManager.current().exec(
        "SELECT pg_advisory_xact_lock(?)",
        listOf(LongColumnType() to deviceLockKey(deviceId)),
        StatementType.SELECT
    ) { }
}

internal fun deviceLockKey(deviceId: String): Long = deviceId.hashCode().toLong()
