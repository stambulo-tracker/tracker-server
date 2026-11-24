package com.stambulo.tracker.v2

import com.stambulo.tracker.config.dataSource
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

internal fun synchronize(body: Sync, now: Instant): SyncResult {
            lateinit var result: SyncResult

            dataSource.connection.use { c ->
                c.autoCommit = false
                try {
                    c.prepareStatement(UPSERT_DEVICE_SQL).use { s ->
                        s.setString(1, body.deviceId); s.setString(2, body.defaultName); s.setTimestamp(3, Timestamp.from(now)); s.setObject(4, body.batteryLevel); s.executeUpdate()
                    }
                    val retentionCutoff = retentionCutoff(now)
                    result = processPoints(body.locations) { p ->
                        val id = canonicalId(p.id)?.let(UUID::fromString)
                        val measured = runCatching { Instant.parse(p.measuredAt) }.getOrNull()

                        // Lock an existing row so retention cannot delete it before this transaction commits.
                        fun existingResult(): String? {
                            c.prepareStatement("SELECT device_id, latitude, longitude, accuracy, measured_at FROM locations WHERE id=? FOR UPDATE").use { s ->
                                s.setObject(1, id)
                                s.executeQuery().use { rs ->
                                    if (!rs.next()) return null
                                    val matches = rs.getString("device_id") == body.deviceId &&
                                        rs.getDouble("latitude") == p.latitude && rs.getDouble("longitude") == p.longitude &&
                                        (rs.getObject("accuracy") as? Float) == p.accuracy &&
                                        rs.getTimestamp("measured_at").toInstant() == measured
                                    return if (matches) "acknowledged" else "id_conflict"
                                }
                            }
                        }
                        processPoint(p, now, retentionCutoff, ::existingResult) {
                            c.prepareStatement("INSERT INTO locations(id,device_id,latitude,longitude,accuracy,measured_at) VALUES (?,?,?,?,?,?) ON CONFLICT (id) DO NOTHING").use { s ->
                                s.setObject(1,id); s.setString(2,body.deviceId); s.setDouble(3,p.latitude); s.setDouble(4,p.longitude); s.setObject(5,p.accuracy); s.setTimestamp(6,Timestamp.from(measured!!)); s.executeUpdate()
                            }
                        }
                    }
                    c.commit()
                } catch (e: Exception) { c.rollback(); throw e }
            }

    return result
}
