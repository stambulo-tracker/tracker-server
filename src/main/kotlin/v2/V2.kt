package com.stambulo.tracker.v2

import com.stambulo.tracker.config.dataSource
import com.stambulo.tracker.config.isDatabaseHealthy
import com.stambulo.tracker.config.receiveBoundedJson
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

internal fun retentionCutoff(now: Instant) = now.atZone(ZoneOffset.UTC).minusMonths(6).toInstant()
private fun validId(s: String) = s.isNotBlank() && s.length <= 200

fun Route.v2Routes(clock: Clock = Clock.systemUTC()) {
    get("/health") {
        val healthy = isDatabaseHealthy()
        call.respond(if (healthy) HttpStatusCode.OK else HttpStatusCode.ServiceUnavailable, mapOf("status" to if (healthy) "UP" else "DOWN"))
    }
    route("/api/v2") {
        post("/sync") {
            val body = call.receiveBoundedJson<Sync>()
            if (!validId(body.deviceId) || body.defaultName.isBlank() || body.defaultName.length > 200 || body.batteryLevel?.let { it !in 0..100 } == true || body.locations.size > 500) {
                call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid device state or batch exceeds 500 points")); return@post
            }
            val result = synchronize(body, clock.instant())
            call.respond(result)
        }
        get("/trackers") {
            val devices = mutableListOf<Device>(); val now = clock.instant()
            dataSource.connection.use { c -> c.prepareStatement("""SELECT d.*, max(l.measured_at) last_location FROM devices d JOIN locations l ON l.device_id=d.device_id WHERE l.measured_at >= ? GROUP BY d.device_id""").use { s ->
                s.setTimestamp(1,Timestamp.from(retentionCutoff(clock.instant()))); s.executeQuery().use { r -> while(r.next()) {
                    val seen=r.getTimestamp("last_seen_at").toInstant()
                    devices.add(Device(r.getString("device_id"),r.getString("custom_name") ?: r.getString("default_name"),r.getObject("battery_level") as? Int,seen.toString(), !seen.isBefore(now.minusSeconds(1500)),r.getTimestamp("last_location").toInstant().toString()))
                } }
            } }
            call.respond(sortDevices(devices))
        }
        get("/trackers/{deviceId}/locations") {
            val device = call.parameters["deviceId"]!!
            val limit = call.request.queryParameters["limit"]?.toIntOrNull() ?: 100
            val cursor = call.request.queryParameters["cursor"]
            val parts = cursor?.split("|")
            val cursorTime = parts?.getOrNull(0)?.let { runCatching { Instant.parse(it) }.getOrNull() }
            val cursorId = parts?.getOrNull(1)?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            if (limit !in 1..500 || (cursor != null && (parts?.size != 2 || cursorTime == null || cursorId == null))) { call.respond(HttpStatusCode.BadRequest,mapOf("error" to "Invalid pagination")); return@get }
            val points = mutableListOf<Point>()
            dataSource.connection.use { c -> c.prepareStatement("SELECT * FROM locations WHERE device_id=? AND measured_at>=? AND (?::timestamptz IS NULL OR (measured_at,id) < (?::timestamptz,?::uuid)) ORDER BY measured_at DESC,id DESC LIMIT ?").use { s ->
                s.setString(1,device); s.setTimestamp(2,Timestamp.from(retentionCutoff(clock.instant()))); s.setTimestamp(3,cursorTime?.let(Timestamp::from)); s.setTimestamp(4,cursorTime?.let(Timestamp::from)); s.setObject(5,cursorId); s.setInt(6,limit+1)
                s.executeQuery().use { r -> while(r.next()) points.add(Point(r.getObject("id").toString(),r.getDouble("latitude"),r.getDouble("longitude"),r.getObject("accuracy") as? Float,r.getTimestamp("measured_at").toInstant().toString())) }
            } }
            val hasMore=points.size>limit; val page=points.take(limit); val next=if(hasMore) page.last().let { "${it.measuredAt}|${it.id}" } else null
            call.respond(History(page,next))
        }
        patch("/trackers/{deviceId}") {
            val name=call.receiveBoundedJson<Rename>().name.trim()
            if(name.isEmpty() || name.length>200) { call.respond(HttpStatusCode.BadRequest,mapOf("error" to "Invalid name")); return@patch }
            val count=dataSource.connection.use { c -> c.prepareStatement("UPDATE devices SET custom_name=? WHERE device_id=?").use { s -> s.setString(1,name); s.setString(2,call.parameters["deviceId"]); s.executeUpdate() } }
            if(count==0) call.respond(HttpStatusCode.NotFound,mapOf("error" to "Device not found")) else call.respond(mapOf("status" to "updated"))
        }
        delete("/trackers/{deviceId}") {
            val count=dataSource.connection.use { c -> c.prepareStatement("DELETE FROM devices WHERE device_id=?").use { s -> s.setString(1,call.parameters["deviceId"]); s.executeUpdate() } }
            if(count==0) call.respond(HttpStatusCode.NotFound,mapOf("error" to "Device not found")) else call.respond(HttpStatusCode.NoContent)
        }
    }
}




