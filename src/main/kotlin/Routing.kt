package com.stambulo.tracker

import com.stambulo.tracker.config.isDatabaseHealthy
import com.stambulo.tracker.model.LocationPoint
import com.stambulo.tracker.repository.CommandRepository
import com.stambulo.tracker.repository.CommandTrackerNotFoundException
import com.stambulo.tracker.repository.LocationRepository
import com.stambulo.tracker.repository.TrackerRepository
import com.stambulo.tracker.tracker.CommandAck
import com.stambulo.tracker.tracker.TrackerCommandType
import com.stambulo.tracker.tracker.TrackerHeartbeat
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import java.time.Instant

fun Application.configureRouting() {

    val repository = LocationRepository()
    val trackerRepository = TrackerRepository()
    val commandRepository = CommandRepository()

    routing {
        get("/") {
            call.respondText("Hello, World!")
        }

        get("/json/kotlinx-serialization") {
            call.respond(mapOf("hello" to "world"))
        }

        get("/health") {
            val databaseHealthy = isDatabaseHealthy()
            call.respond(
                mapOf(
                    "status" to if (databaseHealthy) "UP" else "DOWN",
                    "service" to "tracker-server",
                    "database" to if (databaseHealthy) "UP" else "DOWN",
                    "time" to Instant.now().toString()
                )
            )
        }

        post("/location") {
            val point = call.receive<LocationPoint>()
            val validationError = point.validate()
            if (validationError != null) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    mapOf("error" to validationError)
                )
                return@post
            }
            repository.save(point)
            call.respond(HttpStatusCode.Created, mapOf("status" to "saved"))
        }

        get("/locations") {
            val points = repository.findAll()
            call.respond(points)
        }

        get("/locations/{deviceId}") {
            val deviceId = call.parameters["deviceId"]
            if (deviceId == null) {
                call.respond(HttpStatusCode.BadRequest, mapOf("error" to "deviceId is required"))
                return@get
            }
            val points = repository.findByDevice(deviceId)
            call.respond(points)
        }

        get("/locations/{deviceId}/recent") {
            val deviceId = call.parameters["deviceId"]
            if (deviceId == null) {
                call.respond(HttpStatusCode.BadRequest, mapOf("error" to "deviceId is required"))
                return@get
            }
            val threeHoursAgo = System.currentTimeMillis() - 3 * 60 * 60 * 1000
            val points = repository.findRecentByDevice(deviceId = deviceId, sinceTimestamp = threeHoursAgo)
            call.respond(points)
        }

        post("/tracker/heartbeat") {
            val heartbeat = call.receive<TrackerHeartbeat>()
            val validationError = heartbeat.validate()
            if (validationError != null) {
                call.respond(HttpStatusCode.BadRequest, mapOf("error" to validationError))
                return@post
            }
            trackerRepository.heartbeat(heartbeat)
            call.respond(HttpStatusCode.OK, mapOf("status" to "ok"))
        }

        get("/trackers") {
            val trackers = trackerRepository.findAll()
            call.respond(trackers)
        }

        delete("/trackers/{deviceId}") {
            val deviceId = call.parameters["deviceId"]
                ?: return@delete call.respond(HttpStatusCode.BadRequest)
            trackerRepository.delete(deviceId)
            call.respond(HttpStatusCode.NoContent)
        }

        post("/trackers/{deviceId}/command/{type}") {
            val deviceId = call.parameters["deviceId"]
            val typeValue = call.parameters["type"]

            if (deviceId == null || typeValue == null) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    mapOf("error" to "deviceId and type are required")
                )
                return@post
            }

            val type = try {
                TrackerCommandType.valueOf(typeValue.uppercase())
            } catch (_: IllegalArgumentException) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    mapOf("error" to "Unknown command type")
                )
                return@post
            }

            val commandId = try {
                commandRepository.create(deviceId = deviceId, type = type)
            } catch (_: CommandTrackerNotFoundException) {
                call.respond(HttpStatusCode.NotFound, mapOf("error" to "Tracker not found"))
                return@post
            }

            call.respond(
                HttpStatusCode.Created,
                mapOf(
                    "status" to "created",
                    "commandId" to commandId.toString()
                )
            )
        }

        get("/tracker/{deviceId}/command") {
            val deviceId = call.parameters["deviceId"]

            if (deviceId == null) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    mapOf("error" to "deviceId is required")
                )
                return@get
            }

            val command = commandRepository.getPendingForDevice(deviceId)

            if (command == null) {
                call.respond(HttpStatusCode.NoContent)
            } else {
                call.respond(command)
            }
        }

        post("/tracker/command/ack") {
            val ack = call.receive<CommandAck>()
            val validationError = ack.validate()
            if (validationError != null) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    mapOf("error" to validationError)
                )
                return@post
            }

            val acknowledged = commandRepository.acknowledge(
                commandId = ack.commandId,
                success = ack.success
            )

            if (acknowledged) {
                call.respond(
                    HttpStatusCode.OK,
                    mapOf("status" to "acknowledged")
                )
            } else {
                call.respond(
                    HttpStatusCode.Conflict,
                    mapOf("status" to "ignored")
                )
            }
        }

        post("/trackers/{deviceId}/observed") {
            val deviceId = call.parameters["deviceId"]

            if (deviceId == null) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    mapOf("error" to "deviceId is required")
                )
                return@post
            }

            val updated = trackerRepository.markObserved(deviceId)

            if (updated) {
                call.respond(HttpStatusCode.OK, mapOf("status" to "observed"))
            } else {
                call.respond(HttpStatusCode.NotFound, mapOf("error" to "tracker not found"))
            }
        }
    }
}
